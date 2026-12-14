package dev.ryuya.appisolationtools

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView
import com.google.android.material.R as Material
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class AppIcons(context: Context) {
    private val manager = context.applicationContext.packageManager
    private val cache = LruCache<String, Drawable.ConstantState>(64)
    val worker = ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue())

    fun bind(view: ImageView, name: String) {
        view.tag = name
        val cached = cache.get(name)
        view.setImageDrawable(cached?.newDrawable(view.resources) ?: manager.defaultActivityIcon)
        if (cached != null || worker.isShutdown) return
        worker.execute {
            val icon = runCatching { manager.getApplicationIcon(name) }.getOrNull() ?: return@execute
            icon.constantState?.let { cache.put(name, it) }
            view.post { if (!worker.isShutdown && view.tag == name) view.setImageDrawable(icon) }
        }
    }

    fun close() { worker.shutdownNow() }
}

/** 一覧では行自体を再利用し、対象カードでも同じ配置を使う。 */
internal class AppRow @JvmOverloads constructor(context: Context, private val target: Boolean = false) : LinearLayout(context) {
    private fun dp(size: Int) = (size * resources.displayMetrics.density).toInt()
    private val icon = ImageView(context)
    private fun line(style: Int) = MaterialTextView(context).apply {
        setTextAppearance(style)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val title = line(Material.style.TextAppearance_Material3_TitleSmall)
    private val subtitle = line(Material.style.TextAppearance_Material3_BodySmall)
    private val badge = line(Material.style.TextAppearance_Material3_LabelSmall)

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(10), 0, dp(10))
        if (!target) {
            val ripple = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
        }
        val size = dp(if (target) 44 else 40)
        addView(icon, LayoutParams(size, size))
        title.setTypeface(title.typeface, android.graphics.Typeface.BOLD)
        subtitle.setTextColor(MaterialColors.getColor(this, Material.attr.colorOnSurfaceVariant))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
            addView(title)
            addView(subtitle)
        }, LayoutParams(0, -2, 1f))
        badge.setPadding(dp(8), dp(4), dp(8), dp(4))
        addView(badge, LayoutParams(-2, -2))
    }

    fun bind(item: AppPickerItem, icons: AppIcons) {
        icons.bind(icon, item.packageName)
        title.text = item.label
        subtitle.text = item.packageName
        val isolated = item.isIsolated
        badge.isVisible = target || isolated || item.isCurrent
        badge.setText(when {
            isolated -> R.string.isolated
            target -> R.string.not_isolated
            else -> R.string.selected
        })
        val fill = if (isolated) Material.attr.colorPrimaryContainer else Material.attr.colorSecondaryContainer
        val ink = if (isolated) Material.attr.colorOnPrimaryContainer else Material.attr.colorOnSecondaryContainer
        badge.setTextColor(MaterialColors.getColor(this, ink))
        badge.background = GradientDrawable().apply {
            cornerRadius = dp(32).toFloat()
            setColor(MaterialColors.getColor(this@AppRow, fill))
        }
    }
}

internal object AppPickerDialog {
    // マニフェストの照会範囲で見えるアプリのみを列挙し、全パッケージの権限は要求しない。
    @SuppressLint("QueryPermissionsNeeded")
    fun show(activity: AppCompatActivity, currentPackage: String, isolatedPackages: Set<String>, selected: (String) -> Unit) {
        fun dp(value: Int) = (activity.resources.displayMetrics.density * value).toInt()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
        }
        val search = TextInputEditText(activity).apply { setSingleLine(true) }
        content.addView(TextInputLayout(activity).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setHint(R.string.search_apps)
            addView(search, LinearLayout.LayoutParams(-1, -2))
            endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
        })
        val chips = ChipGroup(activity).apply { isSingleSelection = true; isSelectionRequired = true }
        content.addView(chips)
        val filters = mapOf(
            AppFilterMode.USER to activity.getString(R.string.user_apps),
            AppFilterMode.ISOLATED to activity.getString(R.string.filter_isolated, isolatedPackages.size),
            AppFilterMode.ALL to activity.getString(R.string.all_apps),
        ).map { (mode, label) ->
            val chip = Chip(activity).apply {
                id = View.generateViewId()
                text = label
                isCheckable = true
            }
            chips.addView(chip)
            chip.id to mode
        }.toMap()
        chips.check(filters.keys.first())
        val progress = LinearProgressIndicator(activity).apply { isIndeterminate = true }
        content.addView(progress)
        val empty = MaterialTextView(activity).apply {
            setText(R.string.no_matches)
            gravity = Gravity.CENTER
            isVisible = false
        }
        val list = ListView(activity).apply { divider = null }
        content.addView(empty, LinearLayout.LayoutParams(-1, dp(280), 1f))
        content.addView(list, LinearLayout.LayoutParams(-1, dp(360), 1f))
        val icons = AppIcons(activity)
        var all = emptyList<AppPickerItem>()
        var visible = emptyList<AppPickerItem>()
        val adapter = object : BaseAdapter() {
            override fun getCount() = visible.size
            override fun getItem(position: Int) = visible[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                ((convertView as? AppRow) ?: AppRow(activity)).apply { bind(getItem(position), icons) }
        }
        list.adapter = adapter
        fun filter() {
            val mode = filters[chips.checkedChipId] ?: AppFilterMode.USER
            visible = AppPickerLogic.filterAndSort(all, mode, search.text?.toString().orEmpty())
            adapter.notifyDataSetChanged()
            empty.isVisible = visible.isEmpty() && !progress.isVisible
            list.isVisible = !empty.isVisible
            list.setSelection(0)
        }
        search.doAfterTextChanged { filter() }
        chips.setOnCheckedStateChangeListener { _, _ -> filter() }
        val dialog = MaterialAlertDialogBuilder(activity).setTitle(R.string.choose_app)
            .setView(content).setNegativeButton(android.R.string.cancel, null).create()
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { icons.close(); dialog.dismiss() }
        }
        activity.lifecycle.addObserver(observer)
        dialog.setOnDismissListener { icons.close(); activity.lifecycle.removeObserver(observer) }
        list.setOnItemClickListener { _, _, position, _ ->
            val chosen = adapter.getItem(position).packageName
            dialog.dismiss()
            selected(chosen)
        }
        dialog.show()
        icons.worker.execute {
            val manager = activity.packageManager
            val entries = runCatching { manager.getInstalledApplications(0) }.getOrDefault(emptyList())
                .mapNotNull { info ->
                    if (Thread.currentThread().isInterrupted) return@execute
                    val name = info.packageName
                    if (!IsolationPolicy.selectable(name, info.uid)) return@mapNotNull null
                    val label = runCatching { info.loadLabel(manager).toString() }.getOrDefault(name)
                    AppPickerItem(name, label, info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                        name in isolatedPackages, name == currentPackage)
                }
            activity.runOnUiThread {
                if (dialog.isShowing && !activity.isDestroyed) {
                    all = entries
                    progress.isVisible = false
                    filter()
                }
            }
        }
    }
}
