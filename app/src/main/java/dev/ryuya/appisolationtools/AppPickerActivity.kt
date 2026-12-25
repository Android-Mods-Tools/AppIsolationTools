package dev.ryuya.appisolationtools

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.DynamicColors

class AppPickerActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_CURRENT_PACKAGE = "current_package"
        const val EXTRA_ISOLATED_PACKAGES = "isolated_packages"
        const val EXTRA_SELECTED_PACKAGE = "selected_package"
    }

    private val icons by lazy { AppIcons(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.app_picker_screen)
        val toolbar = setupCatalogScreen()
        val current = intent.getStringExtra(EXTRA_CURRENT_PACKAGE)
        val isolated = intent.getStringArrayExtra(EXTRA_ISOLATED_PACKAGES).orEmpty().toSet()
        val search = requireViewById<EditText>(R.id.catalog_query).apply {
            setHint(R.string.search_apps)
            isSaveEnabled = true
        }
        val chips = requireViewById<ChipGroup>(R.id.app_filters)
        requireViewById<Chip>(R.id.filter_isolated).text = getString(R.string.filter_isolated, isolated.size)
        val progress = requireViewById<View>(R.id.app_progress)
        val empty = requireViewById<View>(R.id.app_empty)
        val list = requireViewById<ListView>(R.id.app_list)
        var all = emptyList<AppPickerItem>()
        var visible = emptyList<AppPickerItem>()
        val adapter = object : BaseAdapter() {
            override fun getCount() = visible.size
            override fun getItem(position: Int) = visible[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                ((convertView as? AppRow) ?: AppRow(parent.context, picker = true)).apply {
                    bind(getItem(position), icons)
                }
        }
        list.adapter = adapter
        fun filter() {
            if (progress.isVisible) return
            val mode = when (chips.checkedChipId) {
                R.id.filter_isolated -> AppFilterMode.ISOLATED
                R.id.filter_all -> AppFilterMode.ALL
                else -> AppFilterMode.USER
            }
            visible = AppPickerLogic.filter(all, mode, search.text.toString())
            toolbar.subtitle = getString(R.string.picker_summary, visible.size, isolated.size)
            adapter.notifyDataSetChanged()
            empty.isVisible = visible.isEmpty()
            list.isVisible = visible.isNotEmpty()
            list.setSelection(0)
        }
        search.doAfterTextChanged { filter() }
        chips.setOnCheckedStateChangeListener { _, _ -> filter() }
        list.setOnItemClickListener { _, _, position, _ ->
            WindowCompat.getInsetsController(window, search).hide(WindowInsetsCompat.Type.ime())
            setResult(RESULT_OK, Intent().putExtra(EXTRA_SELECTED_PACKAGE, adapter.getItem(position).packageName))
            finish()
        }
        icons.worker.execute {
            val entries = AppPickerLogic.prepare(loadApps(current, isolated), isolated, current)
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                all = entries
                progress.isVisible = false
                filter()
            }
        }
    }

    // マニフェストの照会範囲内で、所有者ユーザーが選べるアプリだけを列挙する。
    @SuppressLint("QueryPermissionsNeeded")
    private fun loadApps(current: String?, isolated: Set<String>): List<AppPickerItem> {
        val manager = packageManager
        return runCatching { manager.getInstalledApplications(0) }.getOrDefault(emptyList())
            .mapNotNull { info ->
                if (Thread.currentThread().isInterrupted) return emptyList()
                val name = info.packageName
                if (!IsolationPolicy.selectable(name, info.uid)) return@mapNotNull null
                val label = runCatching { info.loadLabel(manager).toString() }.getOrDefault(name)
                AppPickerItem(name, label, info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    name in isolated, name == current)
            }
    }

    override fun onDestroy() {
        icons.close()
        super.onDestroy()
    }
}
