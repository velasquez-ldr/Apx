package com.example.apx

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.Executors

/** Gestor que se ejecuta dentro del contenedor, como propietario del perfil. */
class ManagerActivity : AppCompatActivity() {

    private val dpm by lazy { Container.dpm(this) }
    private val admin by lazy { Container.admin(this) }
    private val executor = Executors.newSingleThreadExecutor()
    private val adapter = AppAdapter(AppAdapter.Style.MANAGE, ::showActions)
    private lateinit var emptyView: View
    private lateinit var sectionLabel: TextView

    private var apps: List<AppItem> = emptyList()
    private var query = ""

    private val apkPicker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            startActivity(
                Intent(this, CommandActivity::class.java)
                    .setAction(CommandActivity.ACTION_INSTALL_FILES)
                    .putParcelableArrayListExtra(CommandActivity.EXTRA_URIS, ArrayList(uris))
                    .putExtra(CommandActivity.EXTRA_TOKEN, CommandActivity.token)
            )
        }

    /** Recarga la lista cuando se instala o desinstala algo en el contenedor. */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (!Container.isInside(this)) {
            finish()
            return
        }
        Container.setup(this)
        setContentView(R.layout.activity_manager)
        findViewById<View>(R.id.root).applySystemBarPadding()

        emptyView = findViewById(R.id.empty)
        sectionLabel = findViewById(R.id.section_label)
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        findViewById<View>(R.id.search).onTextChanged { query = it; render() }
        findViewById<View>(R.id.play_store_card).setOnClickListener { openPlayStore() }
        findViewById<View>(R.id.install_apk_card).setOnClickListener {
            apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
        }
        findViewById<View>(R.id.menu_button).setOnClickListener(::showMenu)
        findViewById<View>(R.id.privacy_card).setOnClickListener {
            startActivity(Intent(this, PrivacyActivity::class.java))
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this, packageReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onDestroy() {
        if (::emptyView.isInitialized) unregisterReceiver(packageReceiver)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (::emptyView.isInitialized) refresh()
    }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, R.string.menu_refresh)
            menu.add(0, 2, 1, R.string.menu_delete_container)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> refresh()
                    2 -> confirmDeleteContainer()
                }
                true
            }
        }.show()
    }

    private fun refresh() {
        executor.execute {
            val caught = Siblings.freezeNew(this)
            val installed = containerApps()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.loading).visibility = View.GONE
                apps = installed
                render()
                showCaught(caught)
            }
        }
    }

    /** Avisa, una a una, de las apps que Apx acaba de congelar por haberlas instalado otra app. */
    private fun showCaught(caught: List<Siblings.Caught>) {
        val app = caught.firstOrNull() ?: return
        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_snow)
            .setTitle(getString(R.string.sibling_title, app.label))
            .setMessage(getString(R.string.sibling_body, app.installerLabel))
            .setCancelable(false)
            .setNegativeButton(R.string.sibling_keep) { _, _ -> showCaught(caught.drop(1)) }
            .setPositiveButton(R.string.sibling_approve) { _, _ ->
                Siblings.approve(this, app.packageName)
                refresh()
                showCaught(caught.drop(1))
            }
            .show()
    }

    private fun render() {
        sectionLabel.text = getString(R.string.section_container_apps, apps.size)
        val items = apps.matching(query)
        adapter.submit(items)
        when {
            items.isNotEmpty() -> emptyView.showEmpty(false)
            query.isNotBlank() -> emptyView.showEmpty(true, R.drawable.ic_search, R.string.empty_search)
            else -> emptyView.showEmpty(true, R.drawable.ic_box, R.string.empty_manager)
        }
    }

    /** Apps de usuario instaladas en el contenedor, incluidas las congeladas (ocultas). */
    private fun containerApps(): List<AppItem> {
        val pm = packageManager
        return pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .asSequence()
            .filter { it.flags and ApplicationInfo.FLAG_INSTALLED != 0 }
            .filter { it.packageName != packageName }
            .filter {
                it.flags and ApplicationInfo.FLAG_SYSTEM == 0 ||
                    it.packageName == PLAY_STORE && pm.getLaunchIntentForPackage(PLAY_STORE) != null
            }
            .map {
                AppItem(
                    packageName = it.packageName,
                    label = pm.getApplicationLabel(it),
                    icon = pm.getApplicationIcon(it),
                    frozen = dpm.isApplicationHidden(admin, it.packageName),
                )
            }
            .sortedBy { it.label.toString().lowercase() }
            .toList()
    }

    /** Hoja inferior con las acciones de una app. */
    private fun showActions(item: AppItem) {
        val sheet = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_app, null)
        view.findViewById<ImageView>(R.id.sheet_icon).setImageDrawable(item.icon)
        view.findViewById<TextView>(R.id.sheet_label).text = item.label
        view.findViewById<TextView>(R.id.sheet_package).text = item.packageName
        view.findViewById<TextView>(R.id.sheet_state).apply {
            setText(if (item.frozen) R.string.frozen else R.string.status_running)
            setTextColor(getColor(if (item.frozen) R.color.frozen else R.color.primary))
            setBackgroundResource(if (item.frozen) R.drawable.bg_chip_frozen else R.drawable.bg_feature_icon)
        }
        view.findViewById<TextView>(R.id.sheet_freeze_text)
            .setText(if (item.frozen) R.string.action_unfreeze else R.string.action_freeze)
        view.findViewById<ImageView>(R.id.sheet_freeze_icon)
            .setImageResource(if (item.frozen) R.drawable.ic_play else R.drawable.ic_snow)

        view.findViewById<View>(R.id.sheet_open).setOnClickListener { sheet.dismiss(); open(item) }
        view.findViewById<View>(R.id.sheet_freeze).setOnClickListener {
            sheet.dismiss(); setFrozen(item, !item.frozen)
        }
        view.findViewById<View>(R.id.sheet_permissions).setOnClickListener { sheet.dismiss(); showPermissions(item) }
        view.findViewById<View>(R.id.sheet_uninstall).setOnClickListener { sheet.dismiss(); uninstall(item) }
        sheet.setContentView(view)
        sheet.show()
    }

    /** Lista de grupos de permisos: marcado = bloqueado para esta app. */
    private fun showPermissions(item: AppItem) {
        val groups = Privacy.permissionState(this, item.packageName)
        val builder = MaterialAlertDialogBuilder(this)
            .setIcon(item.icon)
            .setTitle(getString(R.string.permissions_title, item.label))
        if (groups.isEmpty()) {
            builder.setMessage(R.string.permissions_none).setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val checked = groups.map { it.second }.toBooleanArray()
        builder
            .setMultiChoiceItems(groups.map { getString(it.first.label) }.toTypedArray(), checked) { _, i, on ->
                checked[i] = on
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                groups.forEachIndexed { i, (group, wasBlocked) ->
                    if (checked[i] != wasBlocked) Privacy.setBlocked(this, item.packageName, group, checked[i])
                }
                Toast.makeText(this, R.string.permissions_note, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    /**
     * Activa Play Store dentro del contenedor (viene desactivada al crear el perfil).
     * Lo que se descargue desde ahí se instala solo en el contenedor.
     */
    private fun openPlayStore() {
        for (pkg in listOf(GMS, PLAY_STORE)) {
            runCatching { dpm.enableSystemApp(admin, pkg) }
            runCatching { dpm.setApplicationHidden(admin, pkg, false) }
        }
        val intent = packageManager.getLaunchIntentForPackage(PLAY_STORE)
        if (intent == null) {
            Toast.makeText(this, R.string.play_store_missing, Toast.LENGTH_LONG).show()
            return
        }
        startActivity(intent)
    }

    private fun open(item: AppItem) {
        if (item.frozen) setFrozen(item, false)
        val intent = packageManager.getLaunchIntentForPackage(item.packageName)
        if (intent == null) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(intent)
    }

    /** Congelar = ocultar la app: no se puede ejecutar ni aparece, pero conserva sus datos. */
    private fun setFrozen(item: AppItem, frozen: Boolean) {
        // Descongelar a mano es confiar en la app: Apx no debe volver a congelarla a tus espaldas.
        if (!frozen) Siblings.approve(this, item.packageName)
        dpm.setApplicationHidden(admin, item.packageName, frozen)
        refresh()
    }

    private fun uninstall(item: AppItem) {
        if (item.frozen) dpm.setApplicationHidden(admin, item.packageName, false)
        startActivity(Intent(Intent.ACTION_DELETE, "package:${item.packageName}".toUri()))
    }

    private fun confirmDeleteContainer() {
        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_delete)
            .setTitle(R.string.delete_container_title)
            .setMessage(R.string.delete_container_body)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                // En un perfil de trabajo, esto elimina solo el perfil (no el dispositivo).
                @Suppress("DEPRECATION")
                dpm.wipeData(0)
            }
            .show()
    }

    private companion object {
        const val PLAY_STORE = "com.android.vending"
        const val GMS = "com.google.android.gms"
    }
}
