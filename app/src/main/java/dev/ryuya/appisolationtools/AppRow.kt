package dev.ryuya.appisolationtools

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.isVisible
import com.google.android.material.color.MaterialColors
import com.google.android.material.textview.MaterialTextView
import com.google.android.material.R as Material
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class AppIcons(context: Context) {
    private val manager = context.applicationContext.packageManager
    private val cache = LruCache<String, Drawable.ConstantState>(64)
    val worker = ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue())

    private val main = Handler(Looper.getMainLooper())
    private val inFlight = mutableMapOf<String, MutableSet<ImageView>>()

    /** 購読先の変更と完了通知をメインスレッドにまとめ、同じ名前の取得を共有する。 */
    fun bind(view: ImageView, name: String) {
        if (worker.isShutdown || view.tag == name) return
        (view.tag as? String)?.let { inFlight[it]?.remove(view) }
        view.tag = name
        val cached = cache.get(name)
        view.setImageDrawable(cached?.newDrawable(view.resources) ?: manager.defaultActivityIcon)
        if (cached != null) return
        inFlight[name]?.let { it.add(view); return }
        inFlight[name] = mutableSetOf(view)
        worker.execute {
            val icon = runCatching { manager.getApplicationIcon(name) }.getOrNull()
            main.post {
                val waiting = inFlight.remove(name) ?: return@post
                val drawable = icon ?: return@post
                drawable.constantState?.let { cache.put(name, it) }
                waiting.forEach { target ->
                    if (target.tag == name) {
                        target.setImageDrawable(drawable.constantState?.newDrawable(target.resources) ?: drawable)
                    }
                }
            }
        }
    }

    fun close() {
        inFlight.clear()
        worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }
}

/** 一覧では行自体を再利用し、対象カードでも同じ配置を使う。 */
internal class AppRow @JvmOverloads constructor(context: Context, private val target: Boolean = false, picker: Boolean = false) : LinearLayout(context) {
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
        val inset = if (picker) dp(16) else 0
        if (picker) minimumHeight = dp(68)
        setPadding(inset, dp(10), inset, dp(10))
        if (!target) {
            val ripple = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
        }
        val size = dp(if (target || picker) 44 else 40)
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

    private var bound: AppPickerItem? = null
    private var statusKnown = true

    fun bind(item: AppPickerItem, icons: AppIcons, known: Boolean = true) {
        if (bound == item && statusKnown == known) return
        statusKnown = known
        bound = item
        icons.bind(icon, item.packageName)
        title.text = item.label
        subtitle.text = item.packageName
        val isolated = item.isIsolated
        badge.isVisible = target || isolated || item.isCurrent
        badge.setText(when {
            !known -> R.string.unknown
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
