package com.example.apx

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        InstallStatusReceiver.listener = { status -> runOnUiThread { onStatus(status) } }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onDestroy() {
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
                val uris = IntentCompat.getParcelableArrayListExtra(intent, EXTRA_URIS, Uri::class.java)
                if (uris.isNullOrEmpty()) return finish()
                install(getString(R.string.apk_installing), uris.map { uri ->
                    { contentResolver.openInputStream(uri) ?: error(getString(R.string.apk_unreadable)) }
                })
            }
            Container.ACTION_INSTALL, Intent.ACTION_SEND -> {
                val pkg = intent.getStringExtra(Container.EXTRA_PACKAGE)
                val apks = intent.getStringArrayExtra(Container.EXTRA_APKS)
                Log.i(TAG, "install $pkg from ${apks?.size} apk(s)")
                if (pkg == null || apks.isNullOrEmpty()) return finish()
                val label = intent.getStringExtra(Container.EXTRA_LABEL) ?: pkg
                install(getString(R.string.clone_preparing, label), apks.map { path -> { File(path).inputStream() } })
            }
            else -> finish()
        }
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
                val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
                val label = pkg?.let {
                    runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)) }
                        .getOrNull()
                } ?: pkg
                Toast.makeText(this, getString(R.string.installed_ok, label), Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                finish()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> finish()
            else -> fail(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }

    private fun fail(message: String?) {
        progress?.dismiss()
        Toast.makeText(this, getString(R.string.apk_failed, message ?: "?"), Toast.LENGTH_LONG).show()
        setResult(RESULT_CANCELED)
        finish()
    }

    companion object {
        private const val TAG = "ApxCommand"
        const val ACTION_INSTALL_FILES = "com.example.apx.action.INSTALL_FILES"
        const val EXTRA_URIS = "com.example.apx.extra.URIS"
    }
}
