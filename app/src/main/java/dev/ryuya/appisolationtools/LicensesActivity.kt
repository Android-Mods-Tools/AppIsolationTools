package dev.ryuya.appisolationtools

import android.os.Bundle
import android.content.res.Configuration
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textview.MaterialTextView
import org.json.JSONArray

class LicensesActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)
        WindowCompat.getInsetsController(window, root).isAppearanceLightStatusBars =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        root.addView(MaterialToolbar(this).apply {
            title = getString(R.string.licenses)
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationContentDescription(R.string.back)
            setNavigationOnClickListener { finish() }
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 16, 32, 32) }
        root.addView(ScrollView(this).apply { addView(list) })
        val entries = JSONArray(assets.open("legal/libraries.json").bufferedReader().use { it.readText() })
        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            val label = MaterialTextView(this).apply {
                text = entry.getString("title") + "\n" + entry.optString("version") + " · " + entry.getString("license")
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                setPadding(28, 26, 28, 26)
            }
            val card = MaterialCardView(this).apply {
                addView(label)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val license = assets.open(entry.getString("asset")).bufferedReader().use { it.readText() }
                    val text = MaterialTextView(this@LicensesActivity).apply { this.text = license; setTextIsSelectable(true); setPadding(32, 16, 32, 16) }
                    MaterialAlertDialogBuilder(this@LicensesActivity).setTitle(entry.getString("title"))
                        .setView(ScrollView(this@LicensesActivity).apply { addView(text) }).setPositiveButton(android.R.string.ok, null).show()
                }
            }
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 16 })
        }
    }
}
