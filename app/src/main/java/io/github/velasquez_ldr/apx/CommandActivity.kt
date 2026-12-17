package io.github.velasquez_ldr.apx

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Se ejecuta dentro del contenedor e instala apps en él:
 *  - Órdenes de [MainActivity] (perfil personal) con las rutas de los APK de una app ya
 *    instalada. Los APK de /data/app son legibles por cualquier app, así que se copian.
 *  - Archivos APK elegidos en [ManagerActivity].
 * PackageInstaller devuelve el resultado a través de [InstallStatusReceiver].
 */
class CommandActivity : AppCompatActivity() {

    private val executor = Executors.newSingleThreadExecutor()
    private var progress: AlertDialog? = null

    /**
     * Instalación ya validada (y confirmada) a la espera de que el usuario conceda «Instalar
     * apps desconocidas». Vive en memoria: una orden de fuera no puede hacerse pasar por ella.
     */
    private var pendingInstall: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        InstallStatusReceiver.listener = { status -> runOnUiThread { onStatus(status) } }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        // Se vuelve de los ajustes de «Instalar apps desconocidas»: se retoma donde se dejó.
        val retry = pendingInstall ?: return
        // Se abrió solo para que el usuario pudiera tocar el interruptor; se cierra al volver,
        // se haya concedido o no. Si se concedió, startInstall lo abre otra vez justo al instalar.
        Container.allowSideloading(this, false)
        if (!packageManager.canRequestPackageInstalls()) return
        pendingInstall = null
        retry()
    }

    override fun onDestroy() {
        // Pase lo que pase con la instalación, el contenedor vuelve a quedar cerrado. Salvo si
        // solo se está recreando la pantalla (p. ej. al girarla): la sesión de PackageInstaller
        // sigue en marcha y cerrarlo ahora la haría fallar.
        if (!isChangingConfigurations) Container.allowSideloading(this, false)
        InstallStatusReceiver.listener = null
        progress?.dismiss()
        executor.shutdown()
        super.onDestroy()
    }

    private fun handle(intent: Intent) {
        if (!Container.isInside(this)) return finish()
        Container.setup(this)
        when (intent.action) {
            ACTION_INSTALL_FILES -> {
                // Esta actividad es pública (tiene que recibir órdenes del perfil personal), así
                // que cualquier app del contenedor podría pedir instalar un APK suyo. Solo el
                // gestor conoce el token, que vive en la memoria de este proceso.
                if (intent.getStringExtra(EXTRA_TOKEN) != token) return reject(intent)
                val uris = IntentCompat.getParcelableArrayListExtra(intent, EXTRA_URIS, Uri::class.java)
                if (uris.isNullOrEmpty()) return finish()
                startInstall(getString(R.string.apk_installing), uris.map { uri ->
                    { contentResolver.openInputStream(uri) ?: error(getString(R.string.apk_unreadable)) }
                })
            }
            Container.ACTION_INSTALL, Intent.ACTION_SEND -> {
                val pkg = intent.getStringExtra(Container.EXTRA_PACKAGE)
                val apks = intent.getStringArrayExtra(Container.EXTRA_APKS)
                Log.i(TAG, "install $pkg from ${apks?.size} apk(s)")
                if (pkg == null || apks.isNullOrEmpty()) return finish()
                val files = installedApks(pkg, apks) ?: return reject(intent)
                val label = intent.getStringExtra(Container.EXTRA_LABEL) ?: pkg
                val install = {
                    startInstall(getString(R.string.clone_preparing, label), files.map { file -> { file.inputStream() } })
                }
                // Enviada por Apx (y ya confirmada en el perfil personal): adelante. Si no se puede
                // saber quién la envió, podría ser otra app del contenedor: se pregunta.
                if (callingPackage == packageName) install() else confirmClone(intent, files, install)
            }
            else -> finish()
        }
    }

    /**
     * Pide confirmación de una orden de «aislar» cuyo remitente no se puede comprobar. Nombre,
     * paquete y versión salen del propio APK, no de la orden, que podría mentir.
     */
    private fun confirmClone(intent: Intent, files: List<File>, install: () -> Unit) {
        val apk = files.firstNotNullOfOrNull { file ->
            packageManager.getPackageArchiveInfo(file.path, 0)?.also { info ->
                // Sin esto el sistema no sabe de dónde sacar el nombre y el icono.
                info.applicationInfo?.sourceDir = file.path
                info.applicationInfo?.publicSourceDir = file.path
            }
        } ?: return reject(intent)
        val app = apk.applicationInfo
        val label = app?.loadLabel(packageManager) ?: apk.packageName
        MaterialAlertDialogBuilder(this)
            .apply { app?.let { setIcon(it.loadIcon(packageManager)) } }
            .setTitle(getString(R.string.incoming_title, label))
            .setMessage(getString(R.string.incoming_body, apk.packageName, apk.versionName ?: "?"))
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ -> finish() }
            .setPositiveButton(R.string.incoming_install) { _, _ -> install() }
            .show()
    }

    /**
     * Las órdenes de «aislar» solo traen rutas de archivo, y cualquier app del contenedor podría
     * enviar una igual apuntando a un APK suyo. Se aceptan solo si cada ruta, ya resuelta (sin
     * `..` ni enlaces), está en /data/app —donde solo escribe el sistema—, el APK base es de
     * verdad de [pkg] y el resto de piezas (*splits*) están en su misma carpeta, que es única
     * de esa app. Así lo único que se puede instalar es una app que ya está en el teléfono, que
     * es justo lo que envía el perfil personal.
     *
     * No se puede preguntar a Android por la ruta auténtica: desde el contenedor no se ven las
     * apps instaladas solo en el perfil personal. Y de un *split* suelto Android no sabe leer
     * el paquete, por eso se comprueban por su carpeta.
     */
    private fun installedApks(pkg: String, paths: Array<String>): List<File>? {
        val files = paths.map { runCatching { File(it).canonicalFile }.getOrNull() ?: return null }
        if (files.any { !it.path.startsWith(SYSTEM_APPS_DIR) }) return null
        val base = files.firstOrNull { packageManager.getPackageArchiveInfo(it.path, 0)?.packageName == pkg }
            ?: return null
        return files.takeIf { all -> all.all { it.parentFile == base.parentFile } }
    }

    /** Instala una orden ya validada. */
    private fun startInstall(message: String, sources: List<() -> java.io.InputStream>) {
        // Android exige permiso por app para instalar APKs y el propietario del perfil no puede
        // concedérselo a sí mismo. Sin él, PackageInstaller responde «tu administrador no
        // permite instalar apps de fuentes desconocidas», que suena a política del contenedor
        // y en realidad es este permiso. El modo rápido lo concede solo por adb; si no está
        // disponible, se pide aquí.
        if (!packageManager.canRequestPackageInstalls()) {
            return askUnknownSources { startInstall(message, sources) }
        }
        // El contenedor no deja instalar APKs a nadie (ver Container.allowSideloading): se abre
        // solo para esta instalación, ya validada, y se cierra al acabar o al cerrarse esta
        // pantalla. Se abre justo ahora, y no antes de pedir el permiso: mientras el usuario
        // está en Ajustes, cualquier otra app del contenedor podría aprovechar el hueco.
        Container.allowSideloading(this, true)
        install(message, sources)
    }

    private fun reject(intent: Intent) {
        Log.w(TAG, "orden rechazada: ${intent.action} ${intent.extras?.keySet()}")
        fail(getString(R.string.install_rejected))
    }

    /** Lleva al usuario a conceder «Instalar apps desconocidas» y reanuda al volver. */
    private fun askUnknownSources(retry: () -> Unit) {
        pendingInstall = retry
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.unknown_sources_title)
            .setMessage(R.string.unknown_sources_body)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ -> pendingInstall = null; finish() }
            .setPositiveButton(R.string.unknown_sources_open) { _, _ ->
                val settings = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    "package:$packageName".toUri(),
                )
                // Con la restricción «fuentes desconocidas» puesta, Android muestra el interruptor
                // bloqueado «por el administrador» y el usuario no puede concederle el permiso a
                // Apx. Se abre solo mientras está en esa pantalla (onResume la vuelve a cerrar).
                Container.allowSideloading(this, true)
                runCatching { startActivity(settings) }.onFailure {
                    Container.allowSideloading(this, false)
                    Log.w(TAG, "no hay ajustes de fuentes desconocidas", it)
                    pendingInstall = null
                    fail(getString(R.string.unknown_sources_title))
                }
            }
            .show()
    }

    private fun install(message: String, sources: List<() -> java.io.InputStream>) {
        progress = MaterialAlertDialogBuilder(this)
            .setView(R.layout.dialog_progress)
            .setCancelable(false)
            .show()
            .also { it.findViewById<android.widget.TextView>(R.id.progress_text)?.text = message }
        executor.execute {
            runCatching {
                ApkInstaller.install(applicationContext, sources) { sessionId ->
                    PendingIntent.getBroadcast(
                        this,
                        sessionId,
                        Intent(this, InstallStatusReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    ).intentSender
                }
            }.onFailure { e ->
                Log.e(TAG, "install failed", e)
                runOnUiThread { fail(e.message) }
            }
        }
    }

    private fun onStatus(intent: Intent) {
        progress?.dismiss()
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i(TAG, "status $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm == null) fail(null) else startActivity(confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Container.allowSideloading(this, false)
                val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
                val label = pkg?.let {
                    runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)) }
                        .getOrNull()
                } ?: pkg
                Toast.makeText(this, getString(R.string.installed_ok, label), Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                finish()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Container.allowSideloading(this, false)
                finish()
            }
            else -> fail(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }

    private fun fail(message: String?) {
        Container.allowSideloading(this, false)
        progress?.dismiss()
        Toast.makeText(this, getString(R.string.apk_failed, message ?: "?"), Toast.LENGTH_LONG).show()
        setResult(RESULT_CANCELED)
        finish()
    }

    companion object {
        private const val TAG = "ApxCommand"
        const val ACTION_INSTALL_FILES = "io.github.velasquez_ldr.apx.action.INSTALL_FILES"
        const val EXTRA_URIS = "io.github.velasquez_ldr.apx.extra.URIS"
        const val EXTRA_TOKEN = "io.github.velasquez_ldr.apx.extra.TOKEN"
        private const val SYSTEM_APPS_DIR = "/data/app/"

        /** Secreto de este proceso: prueba que una orden de [ACTION_INSTALL_FILES] viene del gestor. */
        val token: String by lazy { UUID.randomUUID().toString() }
    }
}
