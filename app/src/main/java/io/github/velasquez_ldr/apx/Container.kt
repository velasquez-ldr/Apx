package io.github.velasquez_ldr.apx

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.CrossProfileApps
import android.content.pm.PackageManager
import android.os.UserHandle
import android.os.UserManager
import android.util.Log

/**
 * El "contenedor" de Apx es un perfil de trabajo de Android (managed profile) del que Apx
 * es el propietario. Las apps instaladas dentro tienen datos, almacenamiento y cuentas
 * separados del perfil personal.
 *
 * Apx se ejecuta en los dos lados:
 *  - Perfil personal: [MainActivity] muestra las apps y envía órdenes al contenedor.
 *  - Contenedor: [ManagerActivity] y [CommandActivity] aplican las órdenes como propietario del perfil.
 */
object Container {
    const val ACTION_INSTALL = "io.github.velasquez_ldr.apx.action.INSTALL"
    private const val TAG = "ApxContainer"
    const val SCHEME = "apx"
    const val EXTRA_PACKAGE = "io.github.velasquez_ldr.apx.extra.PACKAGE"
    const val EXTRA_LABEL = "io.github.velasquez_ldr.apx.extra.LABEL"
    const val EXTRA_APKS = "io.github.velasquez_ldr.apx.extra.APKS"

    /** Orden para instalar [app] en el contenedor: lleva las rutas de sus APK. */
    fun installIntent(app: ApplicationInfo, label: CharSequence): Intent =
        Intent(ACTION_INSTALL, android.net.Uri.fromParts(SCHEME, app.packageName, null))
            .addCategory(Intent.CATEGORY_DEFAULT)
            .putInstallExtras(app, label)

    private fun Intent.putInstallExtras(app: ApplicationInfo, label: CharSequence): Intent =
        putExtra(EXTRA_PACKAGE, app.packageName)
            .putExtra(EXTRA_LABEL, label.toString())
            .putExtra(EXTRA_APKS, arrayOf(app.sourceDir) + app.splitSourceDirs.orEmpty())

    const val MIME_INSTALL = "application/vnd.apx.install"

    /**
     * Orden de instalación por el canal «compartir». Muchos fabricantes (p. ej. Xiaomi)
     * ignoran los filtros entre perfiles que añade la app, pero Android siempre deja pasar
     * ACTION_SEND del perfil personal al de trabajo. Se dirige directamente al reenviador
     * del sistema para que no aparezca el selector de apps del perfil personal.
     */
    fun sendInstallIntent(context: Context, app: ApplicationInfo, label: CharSequence): Intent? {
        // Antes de Android 11 no se puede saber cuál es el reenviador: se usa la orden normal.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return null
        val intent = Intent(Intent.ACTION_SEND)
            .setType(MIME_INSTALL)
            .putExtra(Intent.EXTRA_TEXT, app.packageName)
            .putInstallExtras(app, label)
        val forwarder = context.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .firstOrNull { it.isCrossProfileIntentForwarderActivity }
            ?: return null
        return intent.setClassName(forwarder.activityInfo.packageName, forwarder.activityInfo.name)
    }

    fun admin(context: Context) = ComponentName(context, ApxAdminReceiver::class.java)

    fun dpm(context: Context): DevicePolicyManager =
        context.getSystemService(DevicePolicyManager::class.java)

    /** true si este proceso se está ejecutando dentro del contenedor. */
    fun isInside(context: Context) = dpm(context).isProfileOwnerApp(context.packageName)

    /** Usuario del contenedor visto desde el perfil personal, o null si no existe. */
    fun user(context: Context): UserHandle? =
        context.getSystemService(CrossProfileApps::class.java).targetUserProfiles.firstOrNull()

    fun provisioningIntent(context: Context) =
        Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)
            .putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME, admin(context))

    fun canCreate(context: Context) =
        dpm(context).isProvisioningAllowed(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)

    /** Configura el perfil recién creado. Se ejecuta dentro del contenedor y es idempotente. */
    fun setup(context: Context) {
        val dpm = dpm(context)
        val admin = admin(context)
        if (!dpm.isProfileOwnerApp(context.packageName)) return
        Log.i(TAG, "setup in ${android.os.Process.myUserHandle()}")

        // Dentro del contenedor solo se ve el gestor, y se aceptan órdenes del perfil personal.
        setComponentEnabled(context, MainActivity::class.java, false)
        setComponentEnabled(context, ManagerActivity::class.java, true)
        setComponentEnabled(context, CommandActivity::class.java, true)
        runCatching {
            dpm.addCrossProfileIntentFilter(
                admin,
                IntentFilter(ACTION_INSTALL).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataScheme(SCHEME)
                },
                DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED,
            )
        }.onSuccess { Log.i(TAG, "cross-profile filter added") }
            .onFailure { Log.e(TAG, "cross-profile filter failed", it) }

        // Android crea el perfil prohibiendo instalar APKs; Apx los necesita para aislar apps.
        // «Fuentes desconocidas» no se quita aquí: ver [allowSideloading].
        for (restriction in listOf(
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
            UserManager.DISALLOW_INSTALL_APPS,
            // Permite que adb (modo rápido) instale apps en el contenedor sin el instalador del fabricante.
            UserManager.DISALLOW_DEBUGGING_FEATURES,
        )) {
            runCatching { dpm.clearUserRestriction(admin, restriction) }
                .onFailure { Log.w(TAG, "clearUserRestriction($restriction)", it) }
        }

        // Si una instalación anterior se quedó a medias con la puerta abierta (proceso muerto),
        // se cierra aquí. Pero no si hay una en marcha ahora mismo en este proceso: abrir el
        // gestor durante una instalación la haría fallar.
        if (!sideloadingOpen) allowSideloading(context, false)
        enableFilePicker(context)

        dpm.setProfileName(admin, context.getString(R.string.container_name))
        dpm.setProfileEnabled(admin)
    }

    /**
     * Abre o cierra la instalación de APKs dentro del contenedor.
     *
     * Cerrada, ninguna app del contenedor puede instalar otras, ni aunque el usuario le dé el
     * permiso «Instalar apps desconocidas» (Android lo muestra bloqueado por el administrador).
     * Es lo que impide que una app dudosa instale después a sus «hermanos». Apx la abre solo
     * mientras instala ella ([CommandActivity]) y la vuelve a cerrar al terminar; [setup] la
     * cierra siempre, así que si algo se queda a medias, se arregla solo la próxima vez.
     *
     * La Play Store del contenedor no se ve afectada: es una app del sistema, no una fuente
     * desconocida. Se ejecuta dentro del contenedor.
     */
    fun allowSideloading(context: Context, allowed: Boolean) {
        val dpm = dpm(context)
        val admin = admin(context)
        sideloadingOpen = allowed
        runCatching {
            if (allowed) dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
            else dpm.addUserRestriction(admin, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
        }.onFailure { Log.w(TAG, "allowSideloading($allowed)", it) }
    }

    /**
     * Activa dentro del contenedor el selector de archivos del sistema (DocumentsUI).
     *
     * Android no siempre lo copia al crear el perfil (en HyperOS no lo hace). Sin él, «Instalar
     * APK» del gestor no tiene quién abra el selector: Android reenvía la petición al perfil
     * personal («Estás usando esta aplicación fuera del perfil de trabajo») y ese selector no
     * puede ver el almacenamiento del contenedor. Se busca quién abre documentos en el perfil
     * personal y se activa esa app del sistema; no se instala nada nuevo. Es idempotente.
     */
    private fun enableFilePicker(context: Context) {
        val dpm = dpm(context)
        val admin = admin(context)
        val pickers = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        runCatching { dpm.enableSystemApp(admin, pickers) }
            .onSuccess { Log.i(TAG, "selector de archivos activado: $it app(s)") }
            .onFailure { Log.w(TAG, "enableSystemApp(OPEN_DOCUMENT)", it) }
        for (pkg in FILE_PICKERS) {
            runCatching { dpm.enableSystemApp(admin, pkg) }
        }
    }

    /**
     * true mientras Apx tiene abierta la instalación en este proceso (una instalación en curso,
     * o el usuario concediendo «Instalar apps desconocidas»). Si el proceso muere, vuelve a
     * false y [setup] cierra lo que quedara abierto.
     */
    @Volatile
    private var sideloadingOpen = false

    /** DocumentsUI de AOSP y de Google; el que no exista en el teléfono se ignora. */
    private val FILE_PICKERS = listOf("com.google.android.documentsui", "com.android.documentsui")

    private fun setComponentEnabled(context: Context, cls: Class<*>, enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, cls),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }
}
