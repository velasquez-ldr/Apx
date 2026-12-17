package io.github.velasquez_ldr.apx

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.UserManager
import android.util.Log
import androidx.annotation.StringRes

/**
 * Reglas de privacidad del contenedor. Apx las aplica como propietario del perfil, así que
 * las apps aisladas no pueden saltárselas. Todo se ejecuta dentro del contenedor.
 */
object Privacy {
    private const val TAG = "ApxPrivacy"

    /**
     * Grupo de permisos que el usuario bloquea o permite de una vez.
     * [sensor]: Android no deja que el propietario de un perfil de trabajo *conceda* estos
     * (cámara, micrófono, ubicación, sensores); solo bloquearlos o dejar que la app pregunte.
     */
    data class PermissionGroup(
        @StringRes val label: Int,
        val permissions: List<String>,
        val sensor: Boolean = false,
    )

    /** Estado que Apx impone a un grupo en una app. */
    enum class Grant { ASK, ALLOWED, BLOCKED }

    val PERMISSION_GROUPS = listOf(
        PermissionGroup(R.string.perm_notifications, listOf(Manifest.permission.POST_NOTIFICATIONS)),
        PermissionGroup(R.string.perm_camera, listOf(Manifest.permission.CAMERA), sensor = true),
        PermissionGroup(R.string.perm_mic, listOf(Manifest.permission.RECORD_AUDIO), sensor = true),
        PermissionGroup(
            R.string.perm_location,
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ),
            sensor = true,
        ),
        PermissionGroup(
            R.string.perm_contacts,
            listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS, Manifest.permission.GET_ACCOUNTS),
        ),
        PermissionGroup(
            R.string.perm_files,
            listOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            ),
        ),
        PermissionGroup(
            R.string.perm_phone,
            listOf(
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_PHONE_NUMBERS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.WRITE_CALL_LOG,
            ),
        ),
        PermissionGroup(
            R.string.perm_sms,
            listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS),
        ),
        PermissionGroup(
            R.string.perm_calendar,
            listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
        ),
        PermissionGroup(
            R.string.perm_nearby,
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.NEARBY_WIFI_DEVICES,
            ),
        ),
        PermissionGroup(
            R.string.perm_sensors,
            listOf(Manifest.permission.BODY_SENSORS, Manifest.permission.ACTIVITY_RECOGNITION),
            sensor = true,
        ),
    )

    // ---------- Permisos por app ----------

    /** Grupos que la app pide, con el estado que Apx les impone. */
    fun permissionState(context: Context, pkg: String): List<Pair<PermissionGroup, Grant>> {
        val requested = requestedPermissions(context, pkg)
        val dpm = Container.dpm(context)
        val admin = Container.admin(context)
        return PERMISSION_GROUPS.mapNotNull { group ->
            val asked = group.permissions.filter { it in requested }
            if (asked.isEmpty()) return@mapNotNull null
            val states = asked.map { dpm.getPermissionGrantState(admin, pkg, it) }
            val grant = when {
                states.all { it == DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED } -> Grant.BLOCKED
                states.all { it == DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED } -> Grant.ALLOWED
                else -> Grant.ASK
            }
            group to grant
        }
    }

    private fun requestedPermissions(context: Context, pkg: String): Set<String> = runCatching {
        context.packageManager.getPackageInfo(
            pkg, PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES,
        ).requestedPermissions?.toSet()
    }.getOrNull().orEmpty()

    /**
     * Impone [grant] a los permisos del grupo que la app pide.
     * BLOCKED: denegado y la app no puede volver a pedirlo. ALLOWED: concedido y la app no
     * puede quitárselo (solo grupos que no son [PermissionGroup.sensor]). ASK: vuelve a
     * decidir la app/el usuario. Devuelve false si Android rechazó algún cambio.
     */
    fun setGrant(context: Context, pkg: String, group: PermissionGroup, grant: Grant): Boolean {
        if (grant == Grant.ALLOWED && group.sensor) return false
        val dpm = Container.dpm(context)
        val admin = Container.admin(context)
        val state = when (grant) {
            Grant.BLOCKED -> DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED
            Grant.ALLOWED -> DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
            Grant.ASK -> DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
        }
        val requested = requestedPermissions(context, pkg)
        var ok = true
        for (permission in group.permissions.filter { it in requested }) {
            runCatching { dpm.setPermissionGrantState(admin, pkg, permission, state) }
                .onSuccess { if (!it) ok = false }
                .onFailure { ok = false; Log.w(TAG, "setPermissionGrantState($pkg, $permission)", it) }
        }
        return ok
    }

    // ---------- Cuarentena ----------

    private const val PREFS = "privacy"
    private const val KEY_KNOWN = "known_apps"

    /**
     * Cuarentena: a cada app nueva del contenedor se le bloquean todos los grupos sensibles
     * que pide (menos las notificaciones) antes de que pueda usarlos. El usuario desbloquea
     * después solo lo que necesite. Se comprueba al abrir el gestor, igual que los «hermanos».
     * Devuelve las apps recién puestas en cuarentena. Bloquea.
     */
    fun quarantineNew(context: Context, installed: Collection<String>): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val known = prefs.getStringSet(KEY_KNOWN, null)
        val fresh = if (known == null || !isEnabled(context, Rule.QUARANTINE)) emptyList()
        else installed.filter { it !in known && it != context.packageName }
        for (pkg in fresh) {
            for ((group, _) in permissionState(context, pkg)) {
                if (group.label != R.string.perm_notifications) setGrant(context, pkg, group, Grant.BLOCKED)
            }
            Log.i(TAG, "cuarentena: $pkg")
        }
        prefs.edit().putStringSet(KEY_KNOWN, installed.toSet()).apply()
        return fresh
    }

    // ---------- Reglas del contenedor ----------

    enum class Rule {
        // Con tu perfil personal
        HIDE_CONTACTS, BLOCK_CLIPBOARD, BLOCK_SHARING, BLOCK_SCREENSHOTS, HIDE_NOTIFICATIONS,

        // Protección dentro del contenedor
        QUARANTINE, SYSTEM_ACCESSIBILITY_ONLY, SYSTEM_KEYBOARDS_ONLY, BLOCK_VPN, BLOCK_OVERLAYS,
    }

    fun isEnabled(context: Context, rule: Rule): Boolean {
        val dpm = Container.dpm(context)
        val admin = Container.admin(context)
        val um = context.getSystemService(UserManager::class.java)
        @Suppress("DEPRECATION")
        return when (rule) {
            Rule.HIDE_CONTACTS -> dpm.getCrossProfileContactsSearchDisabled(admin) &&
                dpm.getCrossProfileCallerIdDisabled(admin)
            Rule.BLOCK_CLIPBOARD -> um.hasUserRestriction(UserManager.DISALLOW_CROSS_PROFILE_COPY_PASTE)
            Rule.BLOCK_SHARING -> um.hasUserRestriction(UserManager.DISALLOW_SHARE_INTO_MANAGED_PROFILE)
            Rule.BLOCK_SCREENSHOTS -> dpm.getScreenCaptureDisabled(admin)
            Rule.HIDE_NOTIFICATIONS -> dpm.getPermittedCrossProfileNotificationListeners(admin)?.isEmpty() == true
            Rule.QUARANTINE -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(Rule.QUARANTINE.name, false)
            // Lista vacía = solo los del sistema; null = todos.
            Rule.SYSTEM_ACCESSIBILITY_ONLY -> dpm.getPermittedAccessibilityServices(admin)?.isEmpty() == true
            Rule.SYSTEM_KEYBOARDS_ONLY -> dpm.getPermittedInputMethods(admin)?.isEmpty() == true
            Rule.BLOCK_VPN -> um.hasUserRestriction(UserManager.DISALLOW_CONFIG_VPN)
            Rule.BLOCK_OVERLAYS -> um.hasUserRestriction(UserManager.DISALLOW_CREATE_WINDOWS)
        }
    }

    fun setEnabled(context: Context, rule: Rule, enabled: Boolean) {
        val dpm = Container.dpm(context)
        val admin = Container.admin(context)
        runCatching {
            @Suppress("DEPRECATION")
            when (rule) {
                Rule.HIDE_CONTACTS -> {
                    dpm.setCrossProfileContactsSearchDisabled(admin, enabled)
                    dpm.setCrossProfileCallerIdDisabled(admin, enabled)
                }
                Rule.BLOCK_CLIPBOARD -> setRestriction(dpm, admin, UserManager.DISALLOW_CROSS_PROFILE_COPY_PASTE, enabled)
                Rule.BLOCK_SHARING -> setRestriction(dpm, admin, UserManager.DISALLOW_SHARE_INTO_MANAGED_PROFILE, enabled)
                Rule.BLOCK_SCREENSHOTS -> dpm.setScreenCaptureDisabled(admin, enabled)
                Rule.HIDE_NOTIFICATIONS ->
                    dpm.setPermittedCrossProfileNotificationListeners(admin, if (enabled) emptyList() else null)
                Rule.QUARANTINE -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(Rule.QUARANTINE.name, enabled)
                    // Al activarla, lo ya instalado cuenta como conocido: solo afecta a lo nuevo.
                    .putStringSet(KEY_KNOWN, if (enabled) installedApps(context) else null)
                    .apply()
                Rule.SYSTEM_ACCESSIBILITY_ONLY ->
                    dpm.setPermittedAccessibilityServices(admin, if (enabled) emptyList() else null)
                Rule.SYSTEM_KEYBOARDS_ONLY ->
                    dpm.setPermittedInputMethods(admin, if (enabled) emptyList() else null)
                Rule.BLOCK_VPN -> setRestriction(dpm, admin, UserManager.DISALLOW_CONFIG_VPN, enabled)
                Rule.BLOCK_OVERLAYS -> setRestriction(dpm, admin, UserManager.DISALLOW_CREATE_WINDOWS, enabled)
            }
        }.onFailure { Log.w(TAG, "setEnabled($rule, $enabled)", it) }
    }

    /**
     * Apps normales (no del sistema) instaladas en el contenedor, también las congeladas: si no,
     * al descongelar una parecería nueva y la cuarentena le volvería a bloquear los permisos.
     */
    fun installedApps(context: Context): Set<String> =
        context.packageManager.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .filter { it.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED != 0 }
            .filter { it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
            .map { it.packageName }
            .toSet() - context.packageName

    private fun setRestriction(
        dpm: DevicePolicyManager,
        admin: android.content.ComponentName,
        restriction: String,
        enabled: Boolean,
    ) {
        if (enabled) dpm.addUserRestriction(admin, restriction) else dpm.clearUserRestriction(admin, restriction)
    }

    // ---------- Bloqueo del contenedor ----------

    /** true si el contenedor tiene un PIN/patrón/huella propio (distinto del del teléfono). */
    fun hasOwnLock(context: Context): Boolean =
        context.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure &&
            runCatching { Container.dpm(context).isUsingUnifiedPassword(Container.admin(context)) }
                .map { !it }.getOrDefault(false)
}
