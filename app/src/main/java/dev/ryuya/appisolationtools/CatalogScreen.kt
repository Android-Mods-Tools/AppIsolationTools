package dev.ryuya.appisolationtools

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.R as Material
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors

/** 画面回転やウィンドウ幅の変更後も、安全領域の中央に一覧を収める。 */
internal fun AppCompatActivity.setupCatalogScreen(): MaterialToolbar {
    val toolbar = requireViewById<MaterialToolbar>(R.id.catalog_toolbar)
    toolbar.setNavigationOnClickListener { finish() }
    val root = toolbar.parent as View
    val surface = MaterialColors.getColor(root, Material.attr.colorSurface)
    val darkIcons = ColorUtils.calculateLuminance(surface) > 0.5
    WindowCompat.getInsetsController(window, root).apply {
        isAppearanceLightStatusBars = darkIcons
        isAppearanceLightNavigationBars = darkIcons
    }
    val maxWidth = (704 * resources.displayMetrics.density + 0.5f).toInt()
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
        val safe = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime()
        )
        val margin = ((view.width - safe.left - safe.right - maxWidth) / 2).coerceAtLeast(0)
        view.setPadding(safe.left + margin, safe.top, safe.right + margin, safe.bottom)
        insets
    }
    root.addOnLayoutChangeListener { view, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left != oldRight - oldLeft) ViewCompat.requestApplyInsets(view)
    }
    ViewCompat.requestApplyInsets(root)
    return toolbar
}
