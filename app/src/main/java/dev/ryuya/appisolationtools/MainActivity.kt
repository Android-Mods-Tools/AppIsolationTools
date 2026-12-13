package dev.ryuya.appisolationtools

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private lateinit var model: IsolationModel
    private lateinit var body: LinearLayout
    private lateinit var progress: LinearProgressIndicator
    private var selectedPage = 0
    private var state = IsolationState()

    override fun onCreate(savedInstanceState: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        createDeviceProtectedStorageContext() // Rules remain attributable while the device is locked.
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
            if (value.autoStaged && value.data?.optBoolean("engineActivationNeeded") == true) {
                model.consumeAutoStagedNotice()
                MaterialAlertDialogBuilder(this).setTitle(R.string.auto_staged_title)
                    .setMessage(getString(R.string.auto_staged_message, value.data.optString("bundledSource")))
                    .setNegativeButton(R.string.later, null)
                    .setPositiveButton(R.string.activate_engine) { _, _ -> confirmActivation() }.show()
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

    override fun onResume() { super.onResume(); model.perform() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("page", selectedPage); super.onSaveInstanceState(outState) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun card(): LinearLayout {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20)) }
        val card = MaterialCardView(this).apply { addView(content) }
        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        return content
    }

    private fun text(parent: LinearLayout, value: CharSequence, style: Int = com.google.android.material.R.style.TextAppearance_Material3_BodyMedium) {
        parent.addView(MaterialTextView(this).apply {
            text = value; setTextAppearance(style); setPadding(0, dp(5), 0, dp(7))
        })
    }

    private fun button(parent: LinearLayout, title: Int, action: () -> Unit) {
        parent.addView(MaterialButton(this).apply { setText(title); isEnabled = !state.loading; setOnClickListener { action() } }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun render() {
        body.removeAllViews()
        progress.visibility = if (state.loading) View.VISIBLE else View.GONE
        state.error?.let { text(card(), getString(R.string.error_detail, it)) }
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

    private fun targetPage() {
        val data = state.data
        val hero = card()
        val targetLabel = runCatching {
            packageManager.getApplicationInfo(model.targetPackage, 0).loadLabel(packageManager).toString()
        }.getOrDefault(model.targetPackage)
        text(hero, targetLabel, com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
        text(hero, model.targetPackage, com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
        button(hero, R.string.choose_app) { AppPickerDialog.show(this, model::selectPackage) }
        text(hero, getString(when {
            data == null -> R.string.state_root_required
            data.optBoolean("enginePending") -> R.string.state_repair
            state.autoStaging -> R.string.state_auto_staging
            data.optBoolean("engineOutdated") -> R.string.state_engine_outdated
            data.optBoolean("engineActivationNeeded") -> R.string.state_restart_pending
            !data.optBoolean("engineReady") -> R.string.state_engine_required
            data.optBoolean("enabled") -> R.string.state_configured
            else -> R.string.state_off
        }))
        val target = card()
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
        val engine = card()
        text(engine, getString(R.string.engine_title), com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        text(engine, getString(R.string.engine_detail))
        val pending = data?.optBoolean("enginePending") == true
        val staged = data?.optBoolean("engineStaged") == true
        val outdated = data?.optBoolean("engineOutdated") == true
        if (!pending && (outdated || !staged)) {
            val title = if (outdated) R.string.update_engine else R.string.install_engine
            button(engine, title) {
                MaterialAlertDialogBuilder(this).setTitle(title).setMessage(R.string.stage_explanation)
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.stage_confirm) { _, _ -> model.perform("stage-engine") }.show()
            }
        }
        if (!pending && staged && data.optBoolean("runtimeStaged")) {
            button(engine, R.string.activate_engine, ::confirmActivation)
        }
        if (data?.optBoolean("enginePreviouslyStaged") == true || staged || pending) {
            button(engine, R.string.restore_engine) {
                MaterialAlertDialogBuilder(this).setTitle(R.string.restore_engine).setMessage(R.string.restore_explanation)
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.restore_engine) { _, _ -> model.perform("restore-engine") }.show()
            }
        }
    }

    private fun diagnosticPage() {
        val box = card()
        text(box, getString(R.string.diagnostics_title), com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
        text(box, getString(R.string.diagnostics_detail))
        val data = state.data
        if (data != null) {
            text(box, getString(R.string.bundled_source, data.optString("bundledSource").ifBlank { "—" }))
            text(box, getString(R.string.staged_source, data.optString("stagedSource").ifBlank { "—" }))
            for ((label, key) in listOf(R.string.engine_loaded to "engineReady", R.string.policy_enabled to "enabled")) {
                text(box, getString(label) + ": " + getString(if (data.optBoolean(key)) R.string.yes else R.string.no))
            }
            val processes = data.optJSONArray("processes")
            if (processes == null || processes.length() == 0) text(box, getString(R.string.no_processes))
            else for (i in 0 until processes.length()) {
                val process = processes.getJSONObject(i)
                text(box, process.getString("process"), com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                text(box, getString(R.string.overlay_count, process.optString("systemOverlays", "?")))
            }
            text(box, getString(R.string.verification_limit))
        }
        button(box, R.string.refresh) { model.perform() }
    }

    private fun aboutPage() {
        val box = card()
        text(box, getString(R.string.app_name), com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
        text(box, getString(R.string.about_detail))
        text(box, "© ryuya0124 · AGPL-3.0")
        button(box, R.string.licenses) { startActivity(Intent(this, LicensesActivity::class.java)) }
    }
}
