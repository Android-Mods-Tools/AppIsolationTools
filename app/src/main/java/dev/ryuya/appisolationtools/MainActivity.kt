package dev.ryuya.appisolationtools

import android.content.Intent
import androidx.core.net.toUri
import android.util.LruCache
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.R as Material
import org.json.JSONObject
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textview.MaterialTextView

class MainActivity : AppCompatActivity() {
    private val icons by lazy { AppIcons(this) }
    private val labels = LruCache<String, String>(64)
    private lateinit var model: IsolationModel
    private lateinit var body: LinearLayout
    private lateinit var progress: LinearProgressIndicator
    private var selectedPage = 0
    private var state = IsolationState()
    private val appPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val pkg = result.data?.getStringExtra(AppPickerActivity.EXTRA_SELECTED_PACKAGE)
            ?: return@registerForActivityResult
        if (IsolationPolicy.validPackage(pkg) && pkg !in IsolationPolicy.PROTECTED_PACKAGES) {
            model.selectPackage(pkg)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        createDeviceProtectedStorageContext() // ロック中も端末保護領域を利用できるようにする。
        selectedPage = savedInstanceState?.getInt("page") ?: 0
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)
        WindowCompat.getInsetsController(window, root).isAppearanceLightStatusBars =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        root.addView(MaterialToolbar(this).apply { title = getString(R.string.app_name); subtitle = BuildConfig.VERSION_NAME })
        val tabs = TabLayout(this)
        listOf(R.string.tab_apps, R.string.tab_diagnostics, R.string.tab_about).forEach { tabs.addTab(tabs.newTab().setText(it)) }
        root.addView(tabs)
        progress = LinearProgressIndicator(this).apply { isIndeterminate = true; visibility = View.GONE }
        root.addView(progress)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(28)) }
        root.addView(ScrollView(this).apply { isFillViewport = true; addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        model = ViewModelProvider(this)[IsolationModel::class.java]
        model.state.observe(this) { value ->
            state = value
            render()
            if (value.autoStaged || value.autoUpdatedZn || value.autoSyncedSusfs) {
                val notice = when {
                    value.autoStaged -> R.string.auto_staged_title
                    value.autoUpdatedZn -> R.string.auto_zn
                    else -> R.string.auto_susfs_synced
                }
                Snackbar.make(root, notice, Snackbar.LENGTH_SHORT).show()
                model.consumeNotices()
            }
        }
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) { selectedPage = tab.position; render() }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        tabs.getTabAt(selectedPage)?.select()
        render()
    }

    override fun onDestroy() { icons.close(); super.onDestroy() }
    override fun onResume() { super.onResume(); model.perform() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("page", selectedPage); super.onSaveInstanceState(outState) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun card(tone: Int? = null): LinearLayout {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20)) }
        val card = MaterialCardView(this).apply {
            if (tone != null) setCardBackgroundColor(MaterialColors.getColor(this, tone))
            addView(content)
        }
        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        return content
    }

    private fun text(
        parent: LinearLayout, value: CharSequence,
        style: Int = Material.style.TextAppearance_Material3_BodyMedium,
        ink: Int? = null,
    ) {
        parent.addView(MaterialTextView(this).apply {
            text = value
            setTextAppearance(style)
            if (ink != null) setTextColor(MaterialColors.getColor(this, ink))
            setPadding(0, dp(5), 0, dp(7))
        })
    }

    private fun button(parent: LinearLayout, title: Int, action: () -> Unit) {
        parent.addView(MaterialButton(this).apply { setText(title); isEnabled = !state.loading; setOnClickListener { action() } }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun render() {
        body.removeAllViews()
        progress.visibility = if (state.loading) View.VISIBLE else View.GONE
        if (selectedPage == 0) state.data?.let(::banners)
        if (state.rootUnavailable) {
            val box = card(Material.attr.colorErrorContainer)
            text(box, getString(R.string.root_unavailable_title), Material.style.TextAppearance_Material3_TitleMedium,
                Material.attr.colorOnErrorContainer)
            text(box, getString(R.string.root_unavailable_detail), ink = Material.attr.colorOnErrorContainer)
            button(box, R.string.refresh) { model.perform() }
        } else {
            state.error?.let { text(card(), getString(R.string.error_detail, it)) }
        }
        when (selectedPage) {
            0 -> targetPage()
            1 -> diagnosticPage()
            else -> aboutPage()
        }
    }

    private fun confirmActivation() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.activate_engine).setMessage(R.string.activate_explanation)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.activate_confirm) { _, _ -> model.perform("activate-engine") }.show()
    }

    private fun confirm(title: Int, message: Int, operation: String) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(title) { _, _ -> model.perform(operation) }.show()
    }

    private fun confirmReboot() = confirm(R.string.reboot, R.string.reboot_explanation, "reboot-device")

    private fun banners(data: JSONObject) {
        when (data.optString("backend")) {
            "onyx" -> if (data.optBoolean("engineActivationNeeded")) {
                val box = card(Material.attr.colorPrimaryContainer)
                text(box, getString(R.string.activation_pending), Material.style.TextAppearance_Material3_TitleMedium, Material.attr.colorOnPrimaryContainer)
                button(box, R.string.activate_engine, ::confirmActivation)
            }
            "zygisk_next" -> {
                if (data.optBoolean("znRebootRequired")) {
                    val box = card(Material.attr.colorPrimaryContainer)
                    text(box, getString(R.string.reboot_pending), Material.style.TextAppearance_Material3_TitleMedium, Material.attr.colorOnPrimaryContainer)
                    button(box, R.string.reboot, ::confirmReboot)
                }
                if (data.optBoolean("znDenylistConflict")) {
                    val box = card(Material.attr.colorErrorContainer)
                    text(box, getString(R.string.conflict), ink = Material.attr.colorOnErrorContainer)
                    button(box, R.string.umount) { model.perform("zn-denylist-umount") }
                }
            }
        }
    }

    private fun isolatedPackages(data: JSONObject?): Set<String> {
        val names = data?.optJSONArray("isolatedPackages") ?: return emptySet()
        return (0 until names.length()).map { names.getString(it) }.toSet()
    }

    private fun label(name: String): String = labels.get(name) ?: runCatching {
        packageManager.getApplicationInfo(name, 0).loadLabel(packageManager).toString().also { labels.put(name, it) }
    }.getOrDefault(name)

    private fun targetPage() {
        val data = state.data
        val isolated = isolatedPackages(data)
        val name = model.targetPackage
        val targetLabel = label(name)
        val target = card()
        target.addView(AppRow(this, target = true).apply {
            bind(AppPickerItem(name, targetLabel, false, data?.optBoolean("enabled") == true, true), icons)
        })
        button(target, R.string.choose_app) {
            appPicker.launch(Intent(this, AppPickerActivity::class.java).apply {
                putExtra(AppPickerActivity.EXTRA_CURRENT_PACKAGE, name)
                putExtra(AppPickerActivity.EXTRA_ISOLATED_PACKAGES, isolated.toTypedArray())
            })
        }
        text(target, getString(when {
            data == null -> R.string.state_root_required
            state.autoUpdatingZn -> R.string.updating_zn
            state.autoStaging -> R.string.state_auto_staging
            data.optString("backend") == "onyx" && data.optBoolean("enginePending") -> R.string.state_repair
            data.optString("backend") == "onyx" && data.optBoolean("engineOutdated") -> R.string.state_engine_outdated
            !data.optBoolean("effectiveReady") -> R.string.state_engine_required
            data.optBoolean("enabled") -> R.string.state_configured
            else -> R.string.state_off
        }))
        if (data != null && !data.optBoolean("installed")) text(target, getString(R.string.state_not_installed))
        target.addView(MaterialSwitch(this).apply {
            text = getString(R.string.isolation_toggle)
            isChecked = data?.optBoolean("enabled") == true
            isEnabled = !state.loading && data?.optBoolean("installed") == true
            setOnCheckedChangeListener { _, checked ->
                MaterialAlertDialogBuilder(this@MainActivity).setTitle(R.string.apply_target)
                    .setMessage(getString(R.string.apply_target_detail, targetLabel))
                    .setNegativeButton(android.R.string.cancel) { _, _ -> render() }
                    .setOnCancelListener { render() }
                    .setPositiveButton(R.string.apply_target) { _, _ -> model.perform(if (checked) "enable" else "disable") }.show()
            }
        })
        text(target, getString(R.string.isolation_detail))
        if (isolated.isNotEmpty()) {
            val apps = card()
            text(apps, getString(R.string.isolated_count, isolated.size), Material.style.TextAppearance_Material3_TitleMedium)
            for (pkg in isolated) {
                apps.addView(AppRow(this).apply {
                    bind(AppPickerItem(pkg, label(pkg), false, true, pkg == name), icons)
                    isEnabled = !state.loading && pkg !in IsolationPolicy.PROTECTED_PACKAGES
                    isFocusable = true
                    setOnClickListener { model.selectPackage(pkg) }
                })
            }
        }
        if (data == null) return
        val engine = card()
        text(engine, getString(R.string.engine_title), Material.style.TextAppearance_Material3_TitleMedium)
        backendDetails(engine, data)
        when (data.optString("backend")) {
            "onyx" -> onyxControls(engine, data)
            "zygisk_next" -> znControls(engine, data)
            else -> {
                text(engine, getString(R.string.backend_missing))
                znControls(engine, data)
            }
        }
        susfsCard(data, interactive = true)
    }

    private fun znControls(engine: LinearLayout, data: JSONObject) {
        val title = when {
            data.optBoolean("znOutdated") -> R.string.update_zn
            data.optBoolean("znInstalled") || data.optBoolean("znPendingUpdate") -> R.string.reinstall_zn
            else -> R.string.install_zn
        }
        if (data.optString("znBundledVersion").isNotBlank()) {
            button(engine, title) { confirm(title, R.string.install_explanation, "install-zn-module") }
        }
        if (data.optBoolean("znRebootRequired")) button(engine, R.string.reboot, ::confirmReboot)
        if (data.optBoolean("znInstalled") || data.optBoolean("znPendingUpdate")) {
            button(engine, R.string.uninstall_zn) {
                confirm(R.string.uninstall_zn, R.string.remove_explanation, "uninstall-zn-module")
            }
        }
    }

    private fun onyxControls(engine: LinearLayout, data: JSONObject) {
        text(engine, getString(R.string.engine_detail))
        val pending = data.optBoolean("enginePending")
        val fullyStaged = data.optBoolean("engineStaged") && data.optBoolean("runtimeStaged")
        val outdated = data.optBoolean("engineOutdated")
        if (!pending && (outdated || !fullyStaged)) {
            val title = if (outdated) R.string.update_engine else R.string.install_engine
            button(engine, title) {
                MaterialAlertDialogBuilder(this).setTitle(title).setMessage(R.string.stage_explanation)
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.stage_confirm) { _, _ -> model.perform("stage-engine") }.show()
            }
        }
        if (!pending && fullyStaged) {
            button(engine, R.string.activate_engine, ::confirmActivation)
        }
        if (data.optBoolean("enginePreviouslyStaged") || pending) {
            button(engine, R.string.restore_engine) {
                MaterialAlertDialogBuilder(this).setTitle(R.string.restore_engine).setMessage(R.string.restore_explanation)
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.restore_engine) { _, _ -> model.perform("restore-engine") }.show()
            }
        }
    }

    private fun backendDetails(box: LinearLayout, data: JSONObject) {
        val backend = data.optString("backend")
        val value = when (backend) {
            "onyx" -> getString(R.string.onyx_backend, data.optString("onyxVersion"))
            "zygisk_next" -> "Zygisk Next ${data.optString("znVersion")}"
            else -> getString(R.string.undetected)
        }
        text(box, getString(R.string.backend, value))
        if (backend == "onyx") {
            text(box, getString(R.string.bundled_source, data.optString("bundledSource").ifBlank { "—" }))
            text(box, getString(R.string.staged_source, data.optString("stagedSource").ifBlank { "—" }))
        } else {
            if (backend == "zygisk_next") {
                val modeLabel = when (data.optString("znMode")) {
                    "companion" -> R.string.zn_mode_companion
                    "enforced_kernel" -> R.string.zn_mode_kernel
                    "conflict" -> R.string.zn_mode_conflict
                    else -> R.string.zn_mode_inactive
                }
                text(box, getString(modeLabel), Material.style.TextAppearance_Material3_TitleSmall)
                val mode = when (data.optInt("znEnforceDenylist", -1)) {
                    0 -> R.string.disabled
                    1 -> R.string.enforced
                    2 -> R.string.only_umount
                    else -> R.string.unknown
                }
                text(box, getString(R.string.denylist, getString(mode)))
                fun option(key: String, zero: String, one: String) = when (data.optInt(key, -1)) {
                    0 -> zero
                    1 -> one
                    else -> getString(R.string.unknown)
                }
                text(box, getString(R.string.zn_options, option("znMemoryType", "default", "anonymous"),
                    option("znLinker", "system", "builtin")))
                kernelDetails(box, data)
            }
            val status = when {
                data.optBoolean("znPendingUpdate") -> R.string.pending
                data.optBoolean("znOutdated") -> R.string.outdated
                data.optBoolean("znRebootRequired") -> R.string.pending
                data.optBoolean("znInstalled") && data.optBoolean("znCompanionLive") -> R.string.running
                data.optBoolean("znInstalled") -> R.string.unknown
                else -> R.string.absent
            }
            text(box, getString(R.string.companion, getString(status)))
            val bundled = data.optString("znBundledVersion")
            if (bundled.isBlank()) text(box, getString(R.string.zn_bundle_invalid))
            else text(box, getString(R.string.zn_bundled, bundled, data.optString("znBundledSource")))
            text(box, getString(R.string.zn_installed, data.optString("znInstalledVersion").ifBlank { "—" }))
            if (data.optBoolean("znPendingUpdate")) text(box, getString(R.string.zn_pending, data.optString("znPendingVersion")))
        }
    }

    private fun kernelDetails(box: LinearLayout, data: JSONObject) {
        val enabled = data.optBoolean("znKernelUmountEnabled")
        val status = when {
            !data.optBoolean("ksuKernelUmountSupported") -> R.string.ksu_unknown
            !data.optBoolean("ksuKernelUmountFeatureEnabled") -> R.string.ksu_disabled
            !enabled -> R.string.disabled
            data.optBoolean("znKernelUmountActive") -> R.string.ksu_synced
            data.optInt("znKernelUmountFailed") > 0 -> R.string.ksu_failed
            else -> R.string.ksu_no_record
        }
        text(box, getString(R.string.ksu_status, getString(status)))
        if (data.optBoolean("znKernelUmountSyncedThisBoot")) {
            text(box, getString(R.string.ksu_counts, data.optInt("znKernelUmountTotal"),
                data.optInt("znKernelUmountAdded"), data.optInt("znKernelUmountAlready"),
                data.optInt("znKernelUmountFailed")))
        }
        if (enabled) text(box, getString(R.string.ksu_scope))
    }

    private fun susfsCard(data: JSONObject, interactive: Boolean) {
        if (!data.optBoolean("susfsDetected")) return
        val box = card()
        text(box, getString(R.string.susfs_title), Material.style.TextAppearance_Material3_TitleMedium)
        val unknown = getString(R.string.unknown)
        text(box, getString(R.string.susfs_status, data.optString("susfsVersion").ifBlank { unknown },
            data.optString("susfsVariant").ifBlank { unknown }))

        data.optJSONArray("susfsFeatures")?.let { features ->
            val names = (0 until features.length()).map { features.optString(it) }
            val summary = susfsFeatureSummary(names)
            text(box, getString(R.string.susfs_features, summary.size, summary.joinToString(" / ").ifEmpty { "—" }))
        }
        val registered = data.optInt("susfsProtectedPathsCount", -1)
        if (registered >= 0) {
            text(box, getString(R.string.susfs_registered, registered, data.optInt("susfsExistingPathsCount")))
        } else {
            text(box, getString(R.string.susfs_registration_unknown))
        }
        text(box, getString(R.string.susfs_protect_status,
            getString(if (data.optBoolean("susfsProtectEnabled")) R.string.enabled else R.string.disabled)))
        if (interactive && data.optBoolean("susfsPathControl")) {
            box.addView(MaterialSwitch(this).apply {
                text = getString(R.string.susfs_protect_toggle)
                isChecked = data.optBoolean("susfsProtectEnabled")
                isEnabled = !state.loading
                setOnCheckedChangeListener { _, checked ->
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle(R.string.susfs_protect_toggle)
                        .setMessage(if (checked) R.string.susfs_enable_confirm else R.string.susfs_disable_confirm)
                        .setNegativeButton(android.R.string.cancel) { _, _ -> render() }
                        .setOnCancelListener { render() }
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            model.perform(if (checked) "susfs-enable" else "susfs-disable")
                        }.show()
                }
            })
            if (data.optBoolean("susfsNeedsSync")) {
                button(box, R.string.susfs_sync_now) { model.perform("susfs-sync") }
            }
        }
        fun featureStatus(key: String, label: String): String? {
            val value = when (data.optInt(key, -1)) {
                1 -> R.string.enabled
                0 -> R.string.disabled
                else -> return null
            }
            return getString(R.string.state_value, label, getString(value))
        }
        val flags = listOfNotNull(
            featureStatus("ksuAvcSpoof", "avc_spoof"),
            featureStatus("ksuSelinuxHide", "selinux_hide"),
        )
        if (flags.isNotEmpty()) text(box, flags.joinToString("　"))
        text(box, getString(R.string.susfs_scope))
    }

    private fun diagnosticPage() {
        val box = card()
        text(box, getString(R.string.diagnostics_title), Material.style.TextAppearance_Material3_TitleLarge)
        text(box, getString(R.string.diagnostics_detail))
        val data = state.data
        if (data != null) {
            backendDetails(box, data)
            fun flag(label: Int, key: String) {
                val value = getString(if (data.optBoolean(key)) R.string.yes else R.string.no)
                text(box, getString(R.string.state_value, getString(label), value))
            }
            if (data.optString("backend") == "zygisk_next") flag(R.string.companion_live, "znCompanionLive")
            flag(R.string.engine_loaded, "effectiveReady")
            text(box, getString(R.string.isolated_count, isolatedPackages(data).size))
            text(box, model.targetPackage, Material.style.TextAppearance_Material3_TitleSmall)
            flag(R.string.policy_enabled, "enabled")
            val processes = data.optJSONArray("processes")
            if (processes == null || processes.length() == 0) text(box, getString(R.string.no_processes))
            else for (i in 0 until processes.length()) {
                val process = processes.getJSONObject(i)
                text(box, process.getString("process"), Material.style.TextAppearance_Material3_LabelLarge)
                text(box, getString(R.string.overlay_count, process.optString("systemOverlays", "?")))
            }
            text(box, getString(R.string.verification_limit))
        }
        button(box, R.string.refresh) { model.perform() }
        if (data != null) susfsCard(data, interactive = false)
    }

    private fun aboutPage() {
        val box = card()
        text(box, getString(R.string.app_name), Material.style.TextAppearance_Material3_HeadlineSmall)
        text(box, getString(R.string.about_detail))
        text(box, "© ryuya0124 · AGPL-3.0")
        text(box, getString(R.string.repositories), Material.style.TextAppearance_Material3_TitleMedium)
        for (repo in listOf("Android-Mods-Tools/AppIsolationTools", "Android-Mods-Tools/app-isolation-engine")) {
            box.addView(MaterialTextView(this).apply {
                text = repo
                setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                setPadding(0, dp(14), 0, dp(14))
                isFocusable = true
                setOnClickListener {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, "https://github.com/$repo".toUri())) }
                        .onFailure { Snackbar.make(body, "https://github.com/$repo", Snackbar.LENGTH_LONG).show() }
                }
            })
        }
        button(box, R.string.licenses) { startActivity(Intent(this, LicensesActivity::class.java)) }
    }
}
