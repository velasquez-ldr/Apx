package io.github.velasquez_ldr.apx

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.CrossProfileApps
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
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
import androidx.core.view.doOnLayout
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

    /**
     * Comprobaciones del modo rápido, aparte: conectar con adb puede tardar segundos y no debe
     * retrasar la carga de las listas, que va por [executor].
     */
    private val adbExecutor = Executors.newSingleThreadExecutor()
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
    private lateinit var helpButton: View

    /** Ya se ofreció el navegador en esta sesión: no se insiste en cada vuelta a la pantalla. */
    private var browserOffered = false

    /** Tutorial abierto ahora mismo, para no abrir dos a la vez. */
    private var tour: Tour? = null

    private val gridAdapter = AppAdapter(AppAdapter.Style.GRID, ::openIsolated, onLongClick = ::confirmRemove)
    private val installAdapter = AppAdapter(AppAdapter.Style.INSTALL, ::confirmInstall)

    private var containerUser: UserHandle? = null
    private var waitingForSetup = false
    private var paused = false
    private var isolated: List<AppItem> = emptyList()
    private var installable: List<AppItem> = emptyList()
    private var isolatedLoaded = false
    private var installableLoaded = false
    private var query = ""
    private var progress: androidx.appcompat.app.AlertDialog? = null

    /** Permisos que el modo rápido concede (una vez por sesión, ver [afterConnected]). */
    private var sessionGrantsDone = false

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

    private val pairingPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            when {
                result[Manifest.permission.POST_NOTIFICATIONS] == false ->
                    Toast.makeText(this, R.string.notifications_needed, Toast.LENGTH_LONG).show()
                result[LOCAL_NETWORK] == false ->
                    Toast.makeText(this, R.string.local_network_needed, Toast.LENGTH_LONG).show()
                else -> startPairing()
            }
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
        helpButton = findViewById(R.id.help_button)

        toggle.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) render() }
        findViewById<View>(R.id.search).onTextChanged { query = it; render() }
        findViewById<View>(R.id.setup_button).setOnClickListener { createContainer() }
        findViewById<View>(R.id.manage_button).setOnClickListener { openManager() }
        pauseButton.setOnClickListener { togglePause() }
        fastStatus.setOnClickListener { withFastMode(required = true) { showFastOptions() } }
        apkFab.setOnClickListener { pickApk() }
        helpButton.setOnClickListener { showTour(force = true) }

        launcherApps.registerCallback(packageCallback, mainHandler)
    }

    override fun onDestroy() {
        progress?.dismiss()
        // Recargas y tutoriales pendientes (p. ej. la espera tras crear el contenedor): si
        // llegaran ya cerrada la pantalla, usarían el executor apagado y la app se cerraría.
        mainHandler.removeCallbacksAndMessages(null)
        launcherApps.unregisterCallback(packageCallback)
        executor.shutdownNow()
        adbExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        LocalAdb.cancelRelease()
    }

    override fun onStop() {
        // Lo que Apx encendió (la depuración inalámbrica) se apaga si no vuelves en un rato.
        LocalAdb.releaseLater(this)
        super.onStop()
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
        if (isDestroyed || executor.isShutdown) return
        val user = Container.user(this)
        containerUser = user
        if (user != null) waitingForSetup = false
        paused = user != null && userManager.isQuietModeEnabled(user)

        setupView.visibility = if (user == null && !waitingForSetup) View.VISIBLE else View.GONE
        waitingView.visibility = if (user == null && waitingForSetup) View.VISIBLE else View.GONE
        homeView.visibility = if (user != null) View.VISIBLE else View.GONE
        helpButton.visibility = if (waitingView.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        // La primera vez que se ve cada pantalla, se explica sola (ya medida, para que el
        // círculo sepa dónde ir).
        val screen = if (user != null) homeView else if (!waitingForSetup) setupView else null
        screen?.doOnLayout { mainHandler.post { showTour(force = false) } }

        if (user == null) {
            // El perfil tarda unos segundos en quedar listo tras el asistente.
            if (waitingForSetup) mainHandler.postDelayed(::refresh, 1500)
            return
        }

        // En dos tandas: las aisladas (pocas, y la pestaña que se ve al abrir) salen enseguida;
        // las instalables tardan más (cargar los iconos de todas tus apps) y llegan después.
        executor.execute {
            val started = System.nanoTime()
            val iso = if (paused) isolated else isolatedApps(user)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                isolated = iso
                isolatedLoaded = true
                render()
            }
            val inst = installableApps(iso.map { it.packageName }.toSet())
            Log.d(TAG, "listas cargadas en ${(System.nanoTime() - started) / 1_000_000} ms (${iso.size} + ${inst.size})")
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                installable = inst
                installableLoaded = true
                render()
                if (!paused) ensureBrowser(user, iso.map { it.packageName }.toSet())
            }
        }
    }

    // ---------- Navegador del contenedor ----------

    /**
     * El contenedor nace sin navegador (en muchos teléfonos Chrome o Brave son apps normales y
     * no se copian al crear el perfil), y entonces las apps aisladas no pueden abrir enlaces.
     * Una vez por contenedor, Apx añade el navegador predeterminado del perfil personal (o
     * Chrome, o Brave, o el que haya): en modo rápido al instante; si no, preguntando.
     * Es una copia independiente: sin tu historial, contraseñas ni sesiones.
     */
    private fun ensureBrowser(user: UserHandle, inContainer: Set<String>) {
        if (tour != null || isFinishing || adbExecutor.isShutdown) return // tras el tutorial, refresh() vuelve aquí
        val prefs = getSharedPreferences(BROWSER_PREFS, MODE_PRIVATE)
        val key = "done_${userManager.getSerialNumberForUser(user)}"
        if (prefs.getBoolean(key, false) || browserOffered) return
        val browsers = browsers()
        if (browsers.isEmpty()) return
        // Ya hay uno (lo añadió el usuario, o el sistema lo copió al crear el perfil).
        if (browsers.any { it.packageName in inContainer }) {
            prefs.edit().putBoolean(key, true).apply()
            return
        }
        val default = defaultBrowser()
        val pick = browsers.firstOrNull { it.packageName == default }
            ?: PREFERRED_BROWSERS.firstNotNullOfOrNull { pkg -> browsers.firstOrNull { it.packageName == pkg } }
            ?: browsers.first()
        val item = AppItem(pick.packageName, pick.loadLabel(packageManager), pick.loadIcon(packageManager))
        // Solo se da por hecho cuando el navegador está de verdad en el contenedor (lo detecta
        // la comprobación de arriba en la siguiente vuelta) o cuando el usuario dice «Ahora no».
        // Si la instalación falla, se vuelve a ofrecer la próxima vez que se abra Apx.
        browserOffered = true
        adbExecutor.execute {
            val fast = LocalAdb.isPaired(this) && LocalAdb.state(this) == LocalAdb.State.READY
            val result = if (fast) LocalAdb.installExisting(this, pick.packageName, user) else null
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                when {
                    result?.ok == true -> {
                        Toast.makeText(this, getString(R.string.browser_added, item.label), Toast.LENGTH_LONG).show()
                        refresh()
                    }
                    else -> offerBrowser(item, isDefault = pick.packageName == default)
                }
            }
        }
    }

    /** Sin modo rápido: se pregunta, porque el método normal pide confirmación de todos modos. */
    private fun offerBrowser(item: AppItem, isDefault: Boolean) {
        MaterialAlertDialogBuilder(this)
            .setIcon(item.icon)
            .setTitle(R.string.browser_offer_title)
            .setMessage(
                getString(
                    if (isDefault) R.string.browser_offer_body_default else R.string.browser_offer_body,
                    item.label,
                )
            )
            .setNegativeButton(R.string.browser_offer_no) { _, _ ->
                // Decisión del usuario: no se vuelve a preguntar en este contenedor. Siempre
                // puede añadir un navegador desde la pestaña «Instalar».
                containerUser?.let { user ->
                    getSharedPreferences(BROWSER_PREFS, MODE_PRIVATE).edit()
                        .putBoolean("done_${userManager.getSerialNumberForUser(user)}", true).apply()
                }
            }
            .setPositiveButton(R.string.browser_offer_yes) { _, _ -> isolate(item) }
            .show()
    }

    /** Apps del perfil personal que abren páginas web (navegadores de verdad, con icono). */
    private fun browsers(): List<ApplicationInfo> =
        packageManager.queryIntentActivities(webIntent(), PackageManager.MATCH_ALL)
            .asSequence()
            .filter { !it.isCrossProfileIntentForwarderActivityCompat() }
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName != packageName && it.packageName != "android" }
            .filter { packageManager.getLaunchIntentForPackage(it.packageName) != null }
            .distinctBy { it.packageName }
            .toList()

    /** Navegador predeterminado del perfil personal, o null si no hay (saldría el selector). */
    private fun defaultBrowser(): String? =
        packageManager.resolveActivity(webIntent(), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
            ?.takeIf { it != "android" && it != packageName }

    private fun webIntent() = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com"))
        .addCategory(Intent.CATEGORY_BROWSABLE)

    private fun android.content.pm.ResolveInfo.isCrossProfileIntentForwarderActivityCompat() =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isCrossProfileIntentForwarderActivity

    private fun render() {
        statusTitle.setText(if (paused) R.string.status_paused else R.string.status_active)
        statusBody.text = if (paused) getString(R.string.status_paused_body)
        else resources.getQuantityString(R.plurals.status_count, isolated.size, isolated.size)
        statusIcon.setImageResource(if (paused) R.drawable.ic_pause else R.drawable.ic_shield)
        pauseButton.setText(if (paused) R.string.button_resume else R.string.button_pause)
        pauseButton.setIconResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)

        tabIsolated.text = getString(R.string.tab_isolated_count, isolated.size)
        tabInstall.text = if (installableLoaded) getString(R.string.tab_install_count, installable.size)
        else getString(R.string.tab_install)
        val loading = !isolatedLoaded || !showingIsolated && !installableLoaded
        findViewById<View>(R.id.loading).visibility = if (loading && !paused) View.VISIBLE else View.GONE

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
            items.isNotEmpty() || loading -> emptyView.showEmpty(false) // aún cargando: ni «vacío»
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
        if (paused && !setQuietMode(user, false)) return askPauseFromLauncher()
        runCatching {
            getSystemService(CrossProfileApps::class.java)
                .startMainActivity(ComponentName(this, ManagerActivity::class.java), user)
        }.onFailure { Toast.makeText(this, R.string.container_unreachable, Toast.LENGTH_SHORT).show() }
    }

    private fun togglePause() {
        val user = containerUser ?: return
        val pause = !paused
        if (setQuietMode(user, pause)) {
            mainHandler.postDelayed(::refresh, 600)
            return
        }
        // Android 17: sin MODIFY_QUIET_MODE solo el launcher puede pausar. El permiso es de
        // «desarrollo», así que el modo rápido (adb) puede concedérselo a Apx una vez.
        if (!LocalAdb.isPaired(this)) return askPauseFromLauncher()
        runInBackground(getString(R.string.fast_checking), {
            LocalAdb.state(this) == LocalAdb.State.READY && LocalAdb.grantQuietMode(this).ok
        }) { granted ->
            if (granted && setQuietMode(user, pause)) mainHandler.postDelayed(::refresh, 600)
            else askPauseFromLauncher()
        }
    }

    /** Pausa o reanuda el contenedor. false si Android no deja a Apx hacerlo (sin permiso). */
    private fun setQuietMode(user: UserHandle, enabled: Boolean): Boolean =
        runCatching { userManager.requestQuietModeEnabled(enabled, user); true }
            .onFailure { Log.w(TAG, "requestQuietModeEnabled($enabled)", it) }
            .getOrDefault(false)

    /** Último recurso: el botón del cajón de apps o el ajuste rápido «Apps de trabajo» sí pueden. */
    private fun askPauseFromLauncher() {
        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_pause)
            .setTitle(R.string.pause_blocked_title)
            .setMessage(R.string.pause_blocked_body)
            .setPositiveButton(android.R.string.ok, null)
            .show()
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
        adbExecutor.execute {
            // Solo mirar: abrir la app no enciende la depuración inalámbrica.
            val state = LocalAdb.state(this, wake = false)
            if (state == LocalAdb.State.READY) afterConnected()
            runOnUiThread { if (!isDestroyed) showFastStatus(state) }
        }
    }

    /** Lo que se hace una vez por sesión con el modo rápido conectado. Bloquea. */
    private fun afterConnected() {
        // Si una instalación anterior murió a medias, dejó tocado un ajuste del sistema.
        LocalAdb.restorePendingSettings(this)
        if (sessionGrantsDone) return
        sessionGrantsDone = true
        // Deja al Apx del contenedor instalar APKs por su cuenta, para que el gestor de dentro
        // no tropiece con «fuentes desconocidas».
        containerUser?.let { LocalAdb.allowUnknownSources(this, it) }
        // Permiso para encender sola la depuración inalámbrica a partir de ahora.
        val grant = LocalAdb.grantAutoWireless(this)
        if (grant.ok) return
        Log.w(TAG, "sin encendido automático: ${grant.output}")
        // Xiaomi (MIUI/HyperOS) no deja a adb conceder permisos sin una opción extra. Se
        // explica una vez; con ella activada, la próxima vez que se abra Apx lo consigue.
        val prefs = getSharedPreferences(TOUR_PREFS, MODE_PRIVATE)
        if (grant.output.contains("GRANT_RUNTIME_PERMISSIONS") && !prefs.getBoolean(AUTO_HINT, false)) {
            prefs.edit().putBoolean(AUTO_HINT, true).apply()
            runOnUiThread { if (!isDestroyed) showAutoWirelessHint() }
        }
    }

    /** Cómo dejar que Apx encienda sola la depuración inalámbrica en Xiaomi. */
    private fun showAutoWirelessHint() {
        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_shield)
            .setTitle(R.string.auto_wireless_title)
            .setMessage(R.string.auto_wireless_xiaomi)
            .setNegativeButton(R.string.browser_offer_no, null)
            .setPositiveButton(R.string.fast_open_settings) { _, _ ->
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                }
            }
            .show()
    }

    private fun showFastStatus(ready: Boolean) =
        showFastStatus(if (ready) LocalAdb.State.READY else LocalAdb.State.NOT_CONNECTED)

    private fun showFastStatus(state: LocalAdb.State) {
        fastStatus.setText(
            when (state) {
                LocalAdb.State.READY -> R.string.fast_ready
                LocalAdb.State.STANDBY -> R.string.fast_standby
                else -> R.string.fast_off
            }
        )
        fastStatus.alpha = if (state == LocalAdb.State.READY || state == LocalAdb.State.STANDBY) 1f else 0.75f
    }

    /**
     * Ejecuta [action] con el modo rápido conectado. Si falta algo, guía al usuario
     * (emparejar o activar la depuración inalámbrica). Si no es [required], ofrece
     * seguir con [fallback]; en teléfonos donde el método normal funciona, lo usa directamente.
     */
    private fun withFastMode(required: Boolean, fallback: (() -> Unit)? = null, action: () -> Unit) {
        // La depuración inalámbrica (y con ella el modo rápido) solo existe desde Android 11.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (!required && fallback != null) return fallback()
            MaterialAlertDialogBuilder(this)
                .setIcon(R.drawable.ic_shield)
                .setTitle(R.string.fast_title)
                .setMessage(getString(R.string.fast_needs_android11, Build.VERSION.RELEASE))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        if (!required && fallback != null && !isXiaomi() && !LocalAdb.isPaired(this)) return fallback()
        adbExecutor.execute {
            val state = LocalAdb.state(this)
            if (state == LocalAdb.State.READY) afterConnected()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                showFastStatus(state)
                if (state == LocalAdb.State.READY) action()
                else showFastModeDialog(state, if (required) null else fallback)
            }
        }
    }

    private fun showFastModeDialog(state: LocalAdb.State, fallback: (() -> Unit)?) {
        val paired = state == LocalAdb.State.NOT_CONNECTED || state == LocalAdb.State.STANDBY
        val intro = getString(if (isXiaomi()) R.string.fast_body_xiaomi else R.string.fast_body)
        val body = when {
            !paired -> intro + "\n\n" + getString(R.string.fast_steps)
            // Apx podría encenderla sola, pero Android solo la deja con wifi.
            LocalAdb.canAutoEnable(this) && !LocalAdb.onWifi(this) -> getString(R.string.fast_need_wifi)
            // La encendió, pero no conectó: casi siempre, Android preguntó por la red.
            LocalAdb.canAutoEnable(this) -> getString(R.string.fast_auto_failed)
            else -> getString(R.string.fast_reconnect)
        }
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
        val missing = pairingPermissionsNeeded().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) startPairing() else pairingPermissions.launch(missing.toTypedArray())
    }

    /**
     * Permisos para emparejar: la notificación donde se escribe el código (Android 13+) y,
     * en Android 17+, la red local, sin la que la búsqueda mDNS del puerto no devuelve nada.
     */
    private fun pairingPermissionsNeeded(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 37) add(LOCAL_NETWORK)
    }

    /** Arranca el emparejamiento (notificación con el código) y abre la depuración inalámbrica. */
    private fun startPairing() {
        PairingService.start(this)
        LocalAdb.openWirelessDebugging(this)
    }

    // ---------- Tutorial ----------

    /**
     * Tutorial guiado de la pantalla visible (bienvenida o inicio). Sin [force], solo se
     * muestra la primera vez; el botón «Cómo funciona» lo repite cuando se quiera.
     */
    private fun showTour(force: Boolean) {
        if (tour != null || isFinishing || isDestroyed) return
        val home = homeView.visibility == View.VISIBLE
        val setup = setupView.visibility == View.VISIBLE
        if (!home && !setup) return
        val key = if (home) TOUR_HOME else TOUR_SETUP
        val prefs = getSharedPreferences(TOUR_PREFS, MODE_PRIVATE)
        if (!force && prefs.getBoolean(key, false)) return

        val version = Build.VERSION.RELEASE
        val fastOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val versionNote = getString(if (fastOk) R.string.android_version_ok else R.string.android_version_old, version)
        val steps = if (home) listOf(
            Tour.Step(findViewById(R.id.manage_button), getString(R.string.tour_manage_title), getString(R.string.tour_manage_body)),
            Tour.Step(pauseButton, getString(R.string.tour_pause_title), getString(R.string.tour_pause_body)),
            Tour.Step(tabInstall, getString(R.string.tour_install_tab_title), getString(R.string.tour_install_tab_body)),
            Tour.Step(tabIsolated, getString(R.string.tour_isolated_tab_title), getString(R.string.tour_isolated_tab_body)),
            Tour.Step(apkFab, getString(R.string.tour_apk_title), getString(R.string.tour_apk_body)),
            Tour.Step(fastStatus, getString(R.string.tour_fast_title), getString(R.string.tour_fast_body, versionNote)),
            Tour.Step(
                null,
                getString(R.string.tour_fast_steps_title),
                if (fastOk) getString(R.string.tour_fast_steps_body)
                else getString(R.string.tour_fast_steps_old, version),
            ),
            Tour.Step(helpButton, getString(R.string.tour_help), getString(R.string.tour_help_body)),
        ) else listOf(
            Tour.Step(findViewById(R.id.setup_hero), getString(R.string.tour_welcome_title), getString(R.string.tour_welcome_body)),
            Tour.Step(findViewById(R.id.setup_button), getString(R.string.tour_create_title), getString(R.string.tour_create_body)),
            Tour.Step(null, getString(R.string.tour_next_fast_title), getString(R.string.tour_next_fast_body, versionNote)),
            Tour.Step(helpButton, getString(R.string.tour_help), getString(R.string.tour_help_body)),
        )
        // Se guarda antes de start(): si no hay nada que enseñar, start() termina en el acto y
        // su onFinish debe poder dejar tour en null.
        val newTour = Tour(this, steps) {
            prefs.edit().putBoolean(key, true).apply()
            tour = null
            refresh() // lo que esperaba a que acabase el tutorial (p. ej. el navegador)
        }
        tour = newTour
        newTour.start()
    }

    private fun isXiaomi() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    /**
     * Ejecuta [work] en segundo plano mostrando un diálogo de progreso si hay [message].
     *
     * El diálogo se puede descartar: si un comando tarda más de la cuenta, la app no se queda
     * bloqueada. El trabajo sigue en marcha y su resultado llega igualmente por Toast.
     */
    private fun <T> runInBackground(message: String?, work: () -> T, done: (T) -> Unit) {
        // Cada tarea cierra solo su propio diálogo: si se lanzan dos seguidas, la primera
        // en terminar no debe quitar el de la segunda ni dejar el suyo abierto.
        val dialog = message?.let {
            MaterialAlertDialogBuilder(this)
                .setView(R.layout.dialog_progress)
                .setCancelable(true)
                .show()
                .also { d -> d.findViewById<TextView>(R.id.progress_text)?.text = it }
        }
        if (dialog != null) progress = dialog
        executor.execute {
            val result = work()
            runOnUiThread {
                dialog?.dismiss()
                if (progress === dialog) progress = null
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
        const val TAG = "ApxMain"
        const val TOUR_PREFS = "tour"
        const val BROWSER_PREFS = "browser"

        /** Si no hay navegador predeterminado, se prefieren estos (en este orden). */
        val PREFERRED_BROWSERS = listOf("com.android.chrome", "com.brave.browser")
        const val TOUR_SETUP = "setup_seen"
        const val TOUR_HOME = "home_seen"
        const val AUTO_HINT = "auto_wireless_hint_shown"

        /** Permiso de red local de Android 17 (aún sin constante en el SDK que compila). */
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}
