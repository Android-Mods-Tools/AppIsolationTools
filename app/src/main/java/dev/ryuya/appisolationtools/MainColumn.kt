package dev.ryuya.appisolationtools

import android.content.Context
import android.view.View
import android.widget.LinearLayout

/** カードとその行をキーで再利用し、追加・削除・並び替えが必要な場所だけを更新する。 */
internal class MainColumn(context: Context) : LinearLayout(context) {
    private val rows = mutableMapOf<String, View>()
    private val next = linkedMapOf<String, View>()
    val position get() = next.size

    init { orientation = VERTICAL }

    inline fun <reified T : View> row(key: String, create: () -> T): T {
        val view = rows[key] as? T ?: create()
        check(next.put(key, view) == null)
        return view
    }

    fun finish() {
        rows.forEach { (key, view) -> if (next[key] !== view) removeView(view) }
        next.values.forEachIndexed { index, view ->
            if (getChildAt(index) !== view) {
                if (view.parent === this) removeView(view)
                addView(view, index)
            }
        }
        rows.clear()
        rows.putAll(next)
        next.clear()
    }
}
