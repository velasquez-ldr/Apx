package com.example.apx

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

    /** Grupo de permisos que el usuario bloquea o permite de una vez. */
    data class PermissionGroup(@StringRes val label: Int, val permissions: List<String>)

    val PERMISSION_GROUPS = listOf(
        PermissionGroup(R.string.perm_camera, listOf(Manifest.permission.CAMERA)),
        PermissionGroup(R.string.perm_mic, listOf(Manifest.permission.RECORD_AUDIO)),
        PermissionGroup(
            R.string.perm_location,
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ),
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
        ),
    )

    // ---------- Permisos por app ----------

    /** Grupos que la app pide, con su estado actual (true = bloqueado por Apx). */
    fun permissionState(context: Context, pkg: String): List<Pair<PermissionGroup, Boolean>> {
        val requested = runCatching {
            context.packageManager.getPackageInfo(
                pkg, PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES,
            ).requestedPermissions?.toSet()
        }.getOrNull().orEmpty()
        val dpm = Container.dpm(context)
        val admin = Container.admin(context)
        return PERMISSION_GROUPS.mapNotNull { group ->
            val asked = group.permissions.filter { it in requested }
            if (asked.isEmpty()) return@mapNotNull null
            val blocked = asked.all {
                dpm.getPermissionGrantState(admin, pkg, it) == DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED
            }
            group to blocked
        }
    }

    /**
     * Bloquea (denegado y sin poder volver a pedirlo) o devuelve el control al usuario.
     * Android no deja a Apx *conceder* cámara, micrófono o ubicación: solo bloquearlos.
     */
    fun setBlocked(context: Context, pkg: String, group: PermissionGroup, blocked: Boolean) {
        val dpm = Container.dpm(context)
        val admin = Container.admin(context)
        val state = if (blocked) DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED
        else DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
        for (permission in group.permissions) {
            runCatching { dpm.setPermissionGrantState(admin, pkg, permission, state) }
                .onFailure { Log.w(TAG, "setPermissionGrantState($pkg, $permission)", it) }
        }
    }

    // ---------- Reglas del contenedor ----------

    enum class Rule { HIDE_CONTACTS, BLOCK_CLIPBOARD, BLOCK_SHARING, BLOCK_SCREENSHOTS }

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
            }
        }.onFailure { Log.w(TAG, "setEnabled($rule, $enabled)", it) }
    }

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
