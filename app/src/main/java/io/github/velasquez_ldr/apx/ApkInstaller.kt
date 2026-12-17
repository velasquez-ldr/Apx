package io.github.velasquez_ldr.apx

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import java.io.InputStream

/**
 * Instala APKs dentro del contenedor con PackageInstaller. Se ejecuta en el propio
 * contenedor, así que la app queda instalada solo ahí.
 * Varios APK se instalan como una sola app (APK base + splits).
 */
object ApkInstaller {

    /** Copia los APK en una sesión y la confirma. Bloquea: llamar fuera del hilo principal. */
    fun install(
        context: Context,
        sources: List<() -> InputStream>,
        status: (sessionId: Int) -> IntentSender,
    ) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            try {
                sources.forEachIndexed { i, open ->
                    open().use { src ->
                        session.openWrite("apk_$i.apk", 0, -1).use { dst ->
                            src.copyTo(dst)
                            session.fsync(dst)
                        }
                    }
                }
                session.commit(status(sessionId))
            } catch (e: Exception) {
                session.abandon()
                throw e
            }
        }
    }
}

/**
 * Recibe el resultado de PackageInstaller y se lo pasa a la pantalla abierta.
 * Se usa un broadcast (y no una actividad) porque Android 15+ bloquea que el sistema
 * abra actividades de la app en nombre de un PendingIntent.
 */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        listener?.invoke(intent)
    }

    companion object {
        /** Pantalla que espera el resultado ([CommandActivity]). */
        @Volatile
        var listener: ((Intent) -> Unit)? = null
    }
}
