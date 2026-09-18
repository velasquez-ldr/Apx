package com.example.apx

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.CrossProfileApps
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.DocumentsContract
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.concurrent.Executors

/** Pantalla principal, en el perfil personal. */
class MainActivity : AppCompatActivity() {


    private val launcherApps by lazy { getSystemService(LauncherApps::class.java) }
    private val userManager by lazy { getSystemService(UserManager::class.java) }
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var setupView: View
    private lateinit var waitingView: View
    private lateinit var homeView: View
    private lateinit var controls: View
    private lateinit var list: RecyclerView
    private lateinit var emptyView: View
    private lateinit var toggle: MaterialButtonToggleGroup
    private lateinit var tabIsolated: MaterialButton
    private lateinit var tabInstall: MaterialButton
    private lateinit var statusTitle: TextView
    private lateinit var statusBody: TextView
    private lateinit var statusIcon: ImageView
    private lateinit var pauseButton: MaterialButton
    private lateinit var fastStatus: TextView
    private lateinit var apkFab: View

    private val gridAdapter = AppAdapter(AppAdapter.Style.GRID, ::openIsolated, onLongClick = ::confirmRemove)
    private val installAdapter = AppAdapter(AppAdapter.Style.INSTALL, ::confirmInstall)

    private var containerUser: UserHandle? = null
    private var waitingForSetup = false
    private var paused = false
    private var isolated: List<AppItem> = emptyList()
    private var installable: List<AppItem> = emptyList()
    private var query = ""
    private var progress: androidx.appcompat.app.AlertDialog? = null

    /** El permiso de instalación del contenedor solo hace falta concederlo una vez. */
    private var unknownSourcesAllowed = false

    private val showingIsolated get() = toggle.checkedButtonId == R.id.tab_isolated

    private val provisioning =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                waitingForSetup = true
            } else {
                Toast.makeText(this, R.string.setup_cancelled, Toast.LENGTH_SHORT).show()
            }
            refresh()
        }

    private val installer =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    /**
     * Selector de APK del perfil personal.
     *
     * El selector del sistema recuerda la última pestaña de perfil usada y puede abrirse en
     * «Trabajo», donde el contenedor —del que Apx es administrador— prohíbe leer desde una app
     * personal («No se pueden seleccionar archivos trabajo»). Apuntarlo a las Descargas
     * personales ayuda, pero algunos fabricantes conservan la pestaña igualmente: por eso, si
     * el usuario vuelve sin elegir nada, se le explica; y por eso Apx acepta además el APK
     * directamente desde el gestor de archivos (ver [apksFrom]).
     */
    private val apkPicker =
        registerForActivityResult(object : ActivityResultContracts.OpenMultipleDocuments() {
            override fun createIntent(context: Context, input: Array<String>): Intent =
                super.createIntent(context, input).putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri(STORAGE_PROVIDER, "primary:Download"),
                )
        }) { uris ->
            if (uris.isEmpty()) {
                Toast.makeText(this, R.string.apk_pick_empty, Toast.LENGTH_LONG).show()
            } else {
                installApks(uris, fromOtherApp = false)
            }
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startPairing()
            else Toast.makeText(this, R.string.notifications_needed, Toast.LENGTH_LONG).show()
        }

    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = refresh()
        override fun onPackageAdded(packageName: String, user: UserHandle) = refresh()
        override fun onPackageChanged(packageName: String, user: UserHandle) = refresh()
        override fun onPackagesAvailable(p: Array<String>, user: UserHandle, r: Boolean) = refresh()
        override fun onPackagesUnavailable(p: Array<String>, user: UserHandle, r: Boolean) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).applySystemBarPadding()

        setupView = findViewById(R.id.setup)
        waitingView = findViewById(R.id.waiting)
        homeView = findViewById(R.id.home)
        controls = findViewById(R.id.controls)
        list = findViewById(R.id.list)
        emptyView = findViewById(R.id.empty)
        toggle = findViewById(R.id.toggle)
        tabIsolated = findViewById(R.id.tab_isolated)
        tabInstall = findViewById(R.id.tab_install)
        statusTitle = findViewById(R.id.status_title)
        statusBody = findViewById(R.id.status_body)
        statusIcon = findViewById(R.id.status_icon)
        pauseButton = findViewById(R.id.pause_button)
        fastStatus = findViewById(R.id.fast_status)
        apkFab = findViewById(R.id.install_apk_fab)

        toggle.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) render() }
        findViewById<View>(R.id.search).onTextChanged { query = it; render() }
        findViewById<View>(R.id.setup_button).setOnClickListener { createContainer() }
        findViewById<View>(R.id.manage_button).setOnClickListener { openManager() }
        pauseButton.setOnClickListener { togglePause() }
        fastStatus.setOnClickListener { withFastMode(required = true) { showFastOptions() } }
        apkFab.setOnClickListener { pickApk() }

        launcherApps.registerCallback(packageCallback, mainHandler)
    }

    override fun onDestroy() {
        progress?.dismiss()
        launcherApps.unregisterCallback(packageCallback)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // refresh() resuelve containerUser de forma síncrona, así que ya está listo debajo.
        refresh()
        renderFastMode()
        handleIncomingApk(intent)
    }

    // ---------- Estado ----------

    /** Decide qué pantalla mostrar y recarga las apps en segundo plano. */
    private fun refresh() {
        val user = Container.user(this)
        containerUser = user
        if (user != null) waitingForSetup = false
        paused = user != null && userManager.isQuietModeEnabled(user)

        setupView.visibility = if (user == null && !waitingForSetup) View.VISIBLE else View.GONE
        waitingView.visibility = if (user == null && waitingForSetup) View.VISIBLE else View.GONE
        homeView.visibility = if (user != null) View.VISIBLE else View.GONE

        if (user == null) {
            // El perfil tarda unos segundos en quedar listo tras el asistente.
            if (waitingForSetup) mainHandler.postDelayed(::refresh, 1500)
            return
        }

        executor.execute {
            val iso = if (paused) isolated else isolatedApps(user)
            val inst = installableApps(iso.map { it.packageName }.toSet())
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.loading).visibility = View.GONE
                isolated = iso
                installable = inst
                render()
            }
        }
    }

    private fun render() {
        statusTitle.setText(if (paused) R.string.status_paused else R.string.status_active)
        statusBody.text = if (paused) getString(R.string.status_paused_body)
        else resources.getQuantityString(R.plurals.status_count, isolated.size, isolated.size)
        statusIcon.setImageResource(if (paused) R.drawable.ic_pause else R.drawable.ic_shield)
        pauseButton.setText(if (paused) R.string.button_resume else R.string.button_pause)
        pauseButton.setIconResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)

        tabIsolated.text = getString(R.string.tab_isolated_count, isolated.size)
        tabInstall.text = getString(R.string.tab_install_count, installable.size)

        apkFab.visibility = if (paused) View.GONE else View.VISIBLE
        if (paused) {
            controls.visibility = View.GONE
            list.visibility = View.GONE
            emptyView.showEmpty(true, R.drawable.ic_pause, R.string.paused_title, R.string.paused_body)
            return
        }
        controls.visibility = View.VISIBLE
        list.visibility = View.VISIBLE

        val items: List<AppItem>
        if (showingIsolated) {
            items = isolated.matching(query)
            if (list.adapter !== gridAdapter) {
                list.layoutManager = GridLayoutManager(this, 4)
                list.adapter = gridAdapter
            }
            gridAdapter.submit(items)
        } else {
            items = installable.matching(query)
            if (list.adapter !== installAdapter) {
                list.layoutManager = LinearLayoutManager(this)
                list.adapter = installAdapter
            }
            installAdapter.submit(items)
        }

        when {
            items.isNotEmpty() -> emptyView.showEmpty(false)
            query.isNotBlank() -> emptyView.showEmpty(true, R.drawable.ic_search, R.string.empty_search)
            showingIsolated -> emptyView.showEmpty(
                true, R.drawable.ic_box, R.string.empty_isolated_title, R.string.empty_isolated
            )
            else -> emptyView.showEmpty(
                true, R.drawable.ic_shield, R.string.empty_install_title, R.string.empty_install
            )
        }
    }

    private fun isolatedApps(user: UserHandle): List<AppItem> =
        launcherApps.getActivityList(null, user)
            .filter { it.applicationInfo.packageName != packageName }
            .map {
                AppItem(
                    packageName = it.applicationInfo.packageName,
                    label = it.label,
                    icon = it.getBadgedIcon(0),
                    launchComponent = it.componentName,
                )
            }
            .sortedBy { it.label.toString().lowercase() }

    private fun installableApps(inContainer: Set<String>): List<AppItem> =
        launcherApps.getActivityList(null, Process.myUserHandle())
            .filter { it.applicationInfo.packageName != packageName }
            .filter { it.applicationInfo.packageName !in inContainer }
            .distinctBy { it.applicationInfo.packageName }
            .map {
                AppItem(
                    packageName = it.applicationInfo.packageName,
                    label = it.label,
                    icon = it.getIcon(0),
                )
            }
            .sortedBy { it.label.toString().lowercase() }

    // ---------- Acciones ----------

    private fun createContainer() {
        if (!Container.canCreate(this)) {
            MaterialAlertDialogBuilder(this)
                .setIcon(R.drawable.ic_shield)
                .setMessage(R.string.setup_not_allowed)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        try {
            provisioning.launch(Container.provisioningIntent(this))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.setup_not_allowed, Toast.LENGTH_LONG).show()
        }
    }

    private fun openManager() {
        val user = containerUser ?: return
        if (paused) userManager.requestQuietModeEnabled(false, user)
        runCatching {
            getSystemService(CrossProfileApps::class.java)
                .startMainActivity(ComponentName(this, ManagerActivity::class.java), user)
        }.onFailure { Toast.makeText(this, R.string.container_unreachable, Toast.LENGTH_SHORT).show() }
    }

    private fun togglePause() {
        val user = containerUser ?: return
        userManager.requestQuietModeEnabled(!paused, user)
        mainHandler.postDelayed(::refresh, 600)
    }

    private fun openIsolated(item: AppItem) {
        val user = containerUser ?: return
        val component = item.launchComponent ?: return
        runCatching { launcherApps.startMainActivity(component, user, null, null) }
            .onFailure { Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show() }
    }

    private fun confirmInstall(item: AppItem) {
        MaterialAlertDialogBuilder(this)
            .setIcon(item.icon)
            .setTitle(getString(R.string.install_confirm_title, item.label))
            .setMessage(R.string.install_confirm_body)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.install_button) { _, _ -> isolate(item) }
            .show()
    }

    /** Aísla en modo rápido si está disponible; si no, con el método normal. */
    private fun isolate(item: AppItem) {
        withFastMode(required = false, fallback = { installInContainer(item) }) {
            val user = containerUser ?: return@withFastMode
            runInBackground(getString(R.string.isolating, item.label), {
                LocalAdb.installExisting(this, item.packageName, user)
            }) { result ->
                val msg = if (result.ok) R.string.installed_ok else R.string.installed_fail
                Toast.makeText(this, getString(msg, item.label), Toast.LENGTH_SHORT).show()
                if (result.ok) tabIsolated.performClick()
            }
        }
    }

    private fun confirmRemove(item: AppItem) {
        MaterialAlertDialogBuilder(this)
            .setIcon(item.icon)
            .setTitle(getString(R.string.remove_title, item.label))
            .setMessage(R.string.remove_body)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.remove_button) { _, _ -> remove(item) }
            .show()
    }

    /** Quita la copia aislada: en modo rápido al instante, si no desde el gestor del contenedor. */
    private fun remove(item: AppItem) {
        withFastMode(required = false, fallback = ::openManager) {
            val user = containerUser ?: return@withFastMode
            runInBackground(null, { LocalAdb.uninstall(this, item.packageName, user) }) { result ->
                val msg = if (result.ok) R.string.removed_ok else R.string.removed_fail
                Toast.makeText(this, getString(msg, item.label), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pickApk() {
        withFastMode(required = true) {
            apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
        }
    }

    /**
     * Instala APK en el contenedor con el modo rápido. Primero se copian (hace falta para `pm`
     * y para leerlos); si vienen de otra app ([fromOtherApp]) se enseña qué son y se pide
     * confirmación, porque cualquier app del teléfono puede mandarle un APK a Apx.
     */
    private fun installApks(uris: List<Uri>, fromOtherApp: Boolean) {
        val user = containerUser ?: return
        runInBackground(getString(R.string.apk_reading), { LocalAdb.stageApks(this, uris) }) { staged ->
            when {
                staged == null -> Toast.makeText(this, R.string.apk_unreadable, Toast.LENGTH_LONG).show()
                fromOtherApp -> confirmIncoming(staged, user)
                else -> withVerificationChoice { skip -> installStaged(staged, user, skip) }
            }
        }
    }

    /** Pide confirmación con los datos del propio APK, no los del nombre del archivo. */
    private fun confirmIncoming(staged: List<File>, user: UserHandle) {
        val apk = staged.firstNotNullOfOrNull { file ->
            packageManager.getPackageArchiveInfo(file.path, 0)?.also { info ->
                // Sin esto el sistema no sabe de dónde sacar el nombre y el icono.
                info.applicationInfo?.sourceDir = file.path
                info.applicationInfo?.publicSourceDir = file.path
            }
        }
        val app = apk?.applicationInfo
        if (apk == null || app == null) {
            staged.first().parentFile?.deleteRecursively()
            Toast.makeText(this, R.string.apk_invalid, Toast.LENGTH_LONG).show()
            return
        }
        val label = app.loadLabel(packageManager)
        MaterialAlertDialogBuilder(this)
            .setIcon(app.loadIcon(packageManager))
            .setTitle(getString(R.string.incoming_title, label))
            .setMessage(getString(R.string.incoming_body, apk.packageName, apk.versionName ?: "?"))
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ -> staged.first().parentFile?.deleteRecursively() }
            .setPositiveButton(R.string.incoming_install) { _, _ ->
                withVerificationChoice { skip -> installStaged(staged, user, skip) }
            }
            .show()
    }

    /**
     * Saltarse Play Protect acelera mucho los APK grandes (con él, la instalación puede quedarse
     * colgada), pero es una protección menos: lo decide el usuario, una vez, y lo puede cambiar
     * tocando «Modo rápido activo».
     */
    private fun withVerificationChoice(action: (skip: Boolean) -> Unit) {
        LocalAdb.skipVerification(this)?.let { return action(it) }
        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_shield)
            .setTitle(R.string.verify_title)
            .setMessage(R.string.verify_body)
            .setCancelable(false)
            .setNegativeButton(R.string.verify_keep) { _, _ ->
                LocalAdb.setSkipVerification(this, false)
                action(false)
            }
            .setPositiveButton(R.string.verify_skip) { _, _ ->
                LocalAdb.setSkipVerification(this, true)
                action(true)
            }
            .show()
    }

    private fun installStaged(staged: List<File>, user: UserHandle, skipVerification: Boolean) {
        runInBackground(getString(R.string.installing_apk), {
            LocalAdb.installStaged(this, staged, user, skipVerification)
        }) { result ->
            val msg = if (result.ok) getString(R.string.apk_installed)
            else getString(R.string.apk_failed, result.output)
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    /** Opciones del modo rápido, al tocar «Modo rápido activo». */
    private fun showFastOptions() {
        val checked = booleanArrayOf(LocalAdb.skipVerification(this) == true)
        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_shield)
            .setTitle(R.string.fast_options_title)
            .setMultiChoiceItems(arrayOf(getString(R.string.verify_option)), checked) { _, _, on -> checked[0] = on }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ -> LocalAdb.setSkipVerification(this, checked[0]) }
            .show()
    }

    /**
     * APK que llegan desde fuera: «Abrir con → Apx» o «Compartir → Apx» en el gestor de
     * archivos. Es la vía que no depende del selector del sistema ni de sus pestañas de perfil.
     */
    private fun apksFrom(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_VIEW -> listOfNotNull(intent.data)
        Intent.ACTION_SEND ->
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }

    /** Atiende un APK recibido de otra app, si el contenedor ya existe. */
    private fun handleIncomingApk(intent: Intent) {
        val uris = apksFrom(intent)
        if (uris.isEmpty()) return
        // Se consume: al girar la pantalla no debe reinstalarse.
        setIntent(Intent(this, MainActivity::class.java))
        withFastMode(required = true) { installApks(uris, fromOtherApp = true) }
    }

    // ---------- Modo rápido ----------

    private fun renderFastMode() {
        if (!::fastStatus.isInitialized) return
        if (!LocalAdb.isPaired(this)) return showFastStatus(false)
        fastStatus.setText(R.string.fast_checking)
        executor.execute {
            val ready = LocalAdb.state(this) == LocalAdb.State.READY
            if (ready) {
                // Si una instalación anterior murió a medias, dejó tocado un ajuste del sistema.
                LocalAdb.restorePendingSettings(this)
                // Una vez por sesión: deja al Apx del contenedor instalar APKs por su cuenta,
                // para que el gestor de dentro no tropiece con «fuentes desconocidas».
                if (!unknownSourcesAllowed) {
                    containerUser?.let { LocalAdb.allowUnknownSources(this, it) }
                    unknownSourcesAllowed = true
                }
            }
            runOnUiThread { if (!isDestroyed) showFastStatus(ready) }
        }
    }

    private fun showFastStatus(ready: Boolean) {
        fastStatus.setText(if (ready) R.string.fast_ready else R.string.fast_off)
        fastStatus.alpha = if (ready) 1f else 0.75f
    }

    /**
     * Ejecuta [action] con el modo rápido conectado. Si falta algo, guía al usuario
     * (emparejar o activar la depuración inalámbrica). Si no es [required], ofrece
     * seguir con [fallback]; en teléfonos donde el método normal funciona, lo usa directamente.
     */
    private fun withFastMode(required: Boolean, fallback: (() -> Unit)? = null, action: () -> Unit) {
        if (!required && fallback != null && !isXiaomi() && !LocalAdb.isPaired(this)) return fallback()
        executor.execute {
            val state = LocalAdb.state(this)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                showFastStatus(state == LocalAdb.State.READY)
                if (state == LocalAdb.State.READY) action()
                else showFastModeDialog(state, if (required) null else fallback)
            }
        }
    }

    private fun showFastModeDialog(state: LocalAdb.State, fallback: (() -> Unit)?) {
        val paired = state == LocalAdb.State.NOT_CONNECTED
        val intro = getString(if (isXiaomi()) R.string.fast_body_xiaomi else R.string.fast_body)
        val body = if (paired) getString(R.string.fast_reconnect) else intro + "\n\n" + getString(R.string.fast_steps)
        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_shield)
            .setTitle(R.string.fast_title)
            .setMessage(body)
            .setPositiveButton(if (paired) R.string.fast_open_settings else R.string.fast_pair) { _, _ ->
                if (paired) LocalAdb.openWirelessDebugging(this) else requestPairing()
            }
            .apply {
                if (paired) setNeutralButton(R.string.fast_repair) { _, _ -> requestPairing() }
                if (fallback != null) setNegativeButton(R.string.continue_anyway) { _, _ -> fallback() }
                else setNegativeButton(R.string.cancel, null)
            }
            .show()
    }

    private fun requestPairing() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startPairing()
        }
    }

    /** Arranca el emparejamiento (notificación con el código) y abre la depuración inalámbrica. */
    private fun startPairing() {
        PairingService.start(this)
        LocalAdb.openWirelessDebugging(this)
    }

    private fun isXiaomi() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    /**
     * Ejecuta [work] en segundo plano mostrando un diálogo de progreso si hay [message].
     *
     * El diálogo se puede descartar: si un comando tarda más de la cuenta, la app no se queda
     * bloqueada. El trabajo sigue en marcha y su resultado llega igualmente por Toast.
     */
    private fun <T> runInBackground(message: String?, work: () -> T, done: (T) -> Unit) {
        if (message != null) {
            progress = MaterialAlertDialogBuilder(this)
                .setView(R.layout.dialog_progress)
                .setCancelable(true)
                .show()
                .also { it.findViewById<TextView>(R.id.progress_text)?.text = message }
        }
        executor.execute {
            val result = work()
            runOnUiThread {
                progress?.dismiss()
                progress = null
                if (isDestroyed) return@runOnUiThread
                done(result)
                refresh()
            }
        }
    }

    /**
     * Envía la orden al contenedor; [CommandActivity] la ejecuta al otro lado.
     * Algunos fabricantes (p. ej. Xiaomi) bloquean este puente entre perfiles: en ese caso
     * se abre el gestor del contenedor, que puede aislar la app por sí mismo.
     */
    private fun installInContainer(item: AppItem) {
        val app = runCatching { packageManager.getApplicationInfo(item.packageName, 0) }.getOrNull() ?: return
        try {
            installer.launch(
                Container.sendInstallIntent(this, app, item.label)
                    ?: Container.installIntent(app, item.label)
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.go_to_manager, item.label), Toast.LENGTH_LONG).show()
            openManager()
        }
    }

    private companion object {
        /** Proveedor del almacenamiento del propio teléfono en el selector de archivos. */
        const val STORAGE_PROVIDER = "com.android.externalstorage.documents"
    }
}
