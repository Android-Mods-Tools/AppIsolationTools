package dev.ryuya.appisolationtools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.snackbar.Snackbar
import org.json.JSONException
import java.io.IOException
import java.util.concurrent.Executors

class LicensesActivity : AppCompatActivity() {
    private lateinit var toolbar: MaterialToolbar
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private var query = ""
    private val reader = Executors.newSingleThreadExecutor()

    override fun onCreate(state: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(state)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.license_screen)
        toolbar = setupCatalogScreen()
        content = requireViewById(R.id.catalog_content)
        scroll = requireViewById(R.id.catalog_scroll)
        toolbar.setTitle(R.string.licenses)
        query = state?.getString("query").orEmpty()
        val selected = intent.getStringExtra("license_id")
        reader.execute {
            try {
                val entries = LicensesCatalog.parse(readAsset(LicensesCatalog.PATH))
                require(entries.isNotEmpty())
                val item = selected?.let { id -> requireNotNull(entries.find { it.id == id }) }
                val original = item?.let { readAsset(it.asset) }
                val sections = if (item?.id == "native-notices") NativeNotices.expand(requireNotNull(original)) else null
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    when {
                        item == null -> index(entries)
                        sections != null -> notices(item, sections)
                        else -> document(item, requireNotNull(original))
                    }
                    if (state != null && sections == null) scroll.doOnLayout { scroll.scrollTo(0, state.getInt("offset")) }
                }
            } catch (failure: Exception) {
                if (failure !is IOException && failure !is JSONException && failure !is IllegalArgumentException) throw failure
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) content.addView(label(getString(R.string.license_cannot_read)))
                }
            }
        }
    }

    override fun onDestroy() {
        reader.shutdownNow()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("query", query)
        outState.putInt("offset", scroll.scrollY)
        super.onSaveInstanceState(outState)
    }

    private fun index(entries: List<LicenseEntry>) {
        content.addView(label(getString(R.string.catalog_summary, entries.size)))
        val results = column()
        val empty = label(getString(R.string.catalog_empty)).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(120)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        layoutInflater.inflate(R.layout.license_search, content, true)
        val search = content.requireViewById<EditText>(R.id.catalog_query)
        search.setText(query)
        content.addView(results)
        content.addView(empty, LinearLayout.LayoutParams(-1, -2, 1f))

        val groups = entries.groupBy { it.section }
        val filters = LicenseSection.entries.mapNotNull { type ->
            val items = groups[type] ?: return@mapNotNull null
            val heading = when (type) {
                LicenseSection.PROJECT -> R.string.catalog_project
                LicenseSection.LIBRARIES -> R.string.catalog_libraries
                LicenseSection.NOTICES -> R.string.catalog_notices
            }
            section(results, heading, items)
        }
        fun filter() {
            // 一致したセクションの後も、残りのセクションを必ず更新する。
            empty.isVisible = filters.count { it(query) } == 0
        }
        search.doAfterTextChanged {
            query = it.toString()
            scroll.scrollTo(0, 0)
            filter()
        }
        filter()
    }

    // 入力のたびにカードを作り直さず、該当行と区切り線の表示だけを更新する。
    private fun section(
        parent: LinearLayout,
        heading: Int,
        items: List<LicenseEntry>,
    ): (String) -> Boolean {
        val section = column()
        parent.addView(section)
        section.addView(label(getString(heading)).apply {
            setTextAppearance(M.style.TextAppearance_Material3_TitleSmall)
            setTextColor(color(androidx.appcompat.R.attr.colorPrimary))
            isAccessibilityHeading = true
            setPadding(dp(8), dp(20), dp(8), dp(8))
        })
        val group = card(section)
        val rows = items.map { item ->
            val divider = MaterialDivider(this).apply {
                dividerInsetStart = dp(16)
                dividerInsetEnd = dp(16)
            }
            group.addView(divider)
            val view = row(group, item, false)
            view.isFocusable = true
            view.setOnClickListener {
                WindowCompat.getInsetsController(window, content).hide(WindowInsetsCompat.Type.ime())
                startActivity(Intent(this, LicensesActivity::class.java).putExtra("license_id", item.id))
            }
            Triple(item, divider, view)
        }
        return { term ->
            var visible = false
            for ((item, divider, view) in rows) {
                val matches = item.matches(term)
                divider.isVisible = matches && visible
                view.isVisible = matches
                visible = visible || matches
            }
            section.isVisible = visible
            visible
        }
    }

    private fun card(parent: LinearLayout): LinearLayout {
        val card = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            strokeWidth = 0
            cardElevation = 0f
            clipToOutline = true
            setCardBackgroundColor(color(M.attr.colorSurfaceContainerLow))
        }
        parent.addView(card, -1, -2)
        return column().also { card.addView(it, -1, -2) }
    }

    private fun row(parent: LinearLayout, item: LicenseEntry, detail: Boolean): View {
        val row = layoutInflater.inflate(R.layout.license_row, parent, false)
        val title = row.requireViewById<TextView>(R.id.catalog_name)
        title.text = item.title
        val badge = row.requireViewById<TextView>(R.id.catalog_badge)
        badge.text = item.license
        val version = row.requireViewById<TextView>(R.id.catalog_version)
        version.text = item.version
        version.isVisible = item.version.isNotBlank()
        val note = row.requireViewById<TextView>(R.id.catalog_note)
        note.text = listOfNotNull(
            item.id.takeIf { detail },
            item.notice.takeIf { it.isNotBlank() },
        ).joinToString("\n")
        note.isVisible = note.text.isNotEmpty()
        if (detail) {
            row.foreground = null
            row.setPadding(dp(16), dp(16), dp(16), dp(16))
            row.requireViewById<View>(R.id.catalog_next).isVisible = false
            title.setTextAppearance(M.style.TextAppearance_Material3_TitleLarge)
            title.setTextColor(color(M.attr.colorOnSurface))
            badge.backgroundTintList = android.content.res.ColorStateList.valueOf(color(M.attr.colorPrimaryContainer))
            badge.setTextColor(color(M.attr.colorOnPrimaryContainer))
        }
        parent.addView(row)
        return row
    }

    private fun document(item: LicenseEntry, original: String) {
        toolbar.title = item.title
        row(card(content), item, true)
        val body = layoutInflater.inflate(R.layout.license_body, content, false)
        body.requireViewById<TextView>(R.id.license_text).text = original
        content.addView(body)
        toolbar.menu.add(android.R.string.copy).apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            setOnMenuItemClickListener {
                copy(item.title, original, R.string.catalog_copied)
                true
            }
        }
    }

    private class NoticeHolder(val container: LinearLayout, val text: TextView? = null, val copy: MaterialButton? = null) :
        RecyclerView.ViewHolder(container)

    private fun notices(item: LicenseEntry, sections: List<String>) {
        toolbar.title = item.title
        scroll.isVisible = false
        val list = requireViewById<RecyclerView>(R.id.notice_list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = object : RecyclerView.Adapter<NoticeHolder>() {
            override fun getItemCount() = sections.size + 1
            override fun getItemViewType(position: Int) = if (position == 0) 0 else 1

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NoticeHolder {
                val container = column().apply { layoutParams = RecyclerView.LayoutParams(-1, -2) }
                if (viewType == 0) {
                    row(card(container), item, true)
                    return NoticeHolder(container)
                }
                val copy = MaterialButton(parent.context).apply { setText(R.string.copy_component) }
                container.addView(copy)
                val body = layoutInflater.inflate(R.layout.license_body, container, false)
                container.addView(body)
                return NoticeHolder(container, body.requireViewById(R.id.license_text), copy)
            }

            override fun onBindViewHolder(holder: NoticeHolder, position: Int) {
                if (position == 0) return
                val section = sections[position - 1]
                val title = section.substringBefore('\n')
                holder.text?.text = section
                holder.copy?.apply {
                    contentDescription = getString(R.string.state_value, text, title)
                    setOnClickListener { copy(title, section, R.string.component_copied) }
                }
            }
        }
        list.isVisible = true
    }

    private fun copy(title: String, value: String, success: Int) {
        val message = try {
            // UTF-16 の転送量にも余裕を残し、将来の巨大な単一文書も送信前に拒否する。
            require(value.length <= NativeNotices.COPY_LIMIT)
            val clipboard = requireNotNull(getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText(title, value))
            success
        } catch (_: Exception) {
            R.string.catalog_copy_failed
        }
        Snackbar.make(toolbar, message, Snackbar.LENGTH_SHORT).show()
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(value: String) = TextView(this).apply {
        setTextAppearance(M.style.TextAppearance_Material3_BodyMedium)
        setTextColor(color(M.attr.colorOnSurfaceVariant))
        text = value
    }

    private fun color(attribute: Int) = MaterialColors.getColor(this, attribute, "Licenses")

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun readAsset(path: String) = assets.open(path).bufferedReader().use { it.readText() }
}
