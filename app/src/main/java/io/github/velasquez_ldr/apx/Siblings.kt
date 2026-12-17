package io.github.velasquez_ldr.apx

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log

/**
 * Vigila que ninguna app del contenedor instale a sus «hermanos».
 *
 * Es un truco típico de las apps maliciosas: parecer inofensivas y, una vez dentro, instalar
 * otras. [Container.allowSideloading] ya lo impide; esto es la red de seguridad por si algo se
 * cuela (un fabricante que no respete la restricción, por ejemplo).
 *
 * Lo legítimo lo instalan las apps del sistema (Play Store, el instalador), Apx o el modo
 * rápido (el shell, que no es una app). Si el instalador de una app es otra app normal del
 * contenedor, se congela y se pregunta al usuario.
 *
 * Solo se comprueba al abrir el gestor: Android ya no despierta a las apps cuando se instala
 * algo. Se ejecuta dentro del contenedor.
 */
object Siblings {
    private const val TAG = "ApxSiblings"
    private const val PREFS = "siblings"
    private const val KEY_APPROVED = "approved"

    /** App congelada porque la instaló [installerLabel]. */
    data class Caught(val packageName: String, val label: CharSequence, val installerLabel: CharSequence)

    /** Congela las apps instaladas por otra app del contenedor y devuelve las recién congeladas. Bloquea. */
    fun freezeNew(context: Context): List<Caught> {
        val pm = context.packageManager
        val dpm = Container.dpm(context)
        val admin = Container.admin(context)
        val apps = pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .filter { it.flags and ApplicationInfo.FLAG_INSTALLED != 0 }
        val approved = pruneApproved(context, apps.map { it.packageName }.toSet())
        val ordinary = apps.filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
            .map { it.packageName }
            .toSet() - context.packageName
        return apps.mapNotNull { app ->
            val pkg = app.packageName
            // Ya congelada (por esto o por el usuario): no se vuelve a avisar.
            if (pkg !in ordinary || pkg in approved || dpm.isApplicationHidden(admin, pkg)) return@mapNotNull null
            // Una app que se actualiza a sí misma figura como su propio instalador: eso es normal.
            val installer = installersOf(pm, pkg).firstOrNull { it in ordinary && it != pkg }
                ?: return@mapNotNull null
            if (!runCatching { dpm.setApplicationHidden(admin, pkg, true) }.getOrDefault(false)) {
                Log.w(TAG, "no se pudo congelar $pkg (instalada por $installer)")
                return@mapNotNull null
            }
            Log.w(TAG, "congelada $pkg: la instaló $installer")
            Caught(pkg, pm.getApplicationLabel(app), labelOf(pm, installer))
        }
    }

    /** El usuario confía en [pkg]: se descongela y no se vuelve a vigilar. */
    fun approve(context: Context, pkg: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_APPROVED, approved(context) + pkg).apply()
        runCatching { Container.dpm(context).setApplicationHidden(Container.admin(context), pkg, false) }
    }

    /**
     * Olvida las aprobaciones de apps que ya no están. La confianza era para esa app concreta:
     * otra que se instale después con el mismo nombre de paquete no debe heredarla.
     */
    private fun pruneApproved(context: Context, installed: Set<String>): Set<String> {
        val approved = approved(context)
        val kept = approved intersect installed
        if (kept.size != approved.size) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY_APPROVED, kept).apply()
        }
        return kept
    }

    private fun approved(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_APPROVED, null).orEmpty()

    /** Quién pidió la instalación, quién la hizo y de dónde venía; cualquiera puede ser el culpable. */
    private fun installersOf(pm: PackageManager, pkg: String): List<String> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val info = pm.getInstallSourceInfo(pkg)
            listOfNotNull(info.initiatingPackageName, info.installingPackageName, info.originatingPackageName)
        } else {
            @Suppress("DEPRECATION")
            listOfNotNull(pm.getInstallerPackageName(pkg))
        }
    }.getOrDefault(emptyList())

    private fun labelOf(pm: PackageManager, pkg: String): CharSequence =
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)) }.getOrDefault(pkg)
}
