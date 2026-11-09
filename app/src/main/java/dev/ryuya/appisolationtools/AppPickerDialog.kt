package dev.ryuya.appisolationtools

import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView
import java.util.concurrent.Executors

/** Local package selection; the worker exists only while this dialog is open. */
internal object AppPickerDialog {
    private data class Entry(val packageName: String, val label: String)

    fun show(activity: AppCompatActivity, selected: (String) -> Unit) {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (density * value).toInt()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val search = TextInputEditText(activity).apply { setSingleLine(true) }
        content.addView(TextInputLayout(activity).apply { setHint(R.string.search_apps); addView(search) })
        val list = ListView(activity)
        content.addView(list, LinearLayout.LayoutParams(-1, dp(360)))
        val all = mutableListOf<Entry>()
        val visible = mutableListOf<Entry>()
        val adapter = object : BaseAdapter() {
            override fun getCount() = visible.size
            override fun getItem(position: Int) = visible[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val entry = getItem(position)
                return ((convertView as? MaterialTextView) ?: MaterialTextView(activity).apply {
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                    setPadding(dp(4), dp(14), dp(4), dp(14))
                    minHeight = dp(64)
                }).apply { text = entry.label + "\n" + entry.packageName }
            }
        }
        list.adapter = adapter
        fun filter() {
            val query = search.text?.toString().orEmpty().trim()
            visible.clear()
            visible.addAll(all.filter { it.label.contains(query, true) || it.packageName.contains(query, true) })
            adapter.notifyDataSetChanged()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filter()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        val dialog = MaterialAlertDialogBuilder(activity).setTitle(R.string.choose_app)
            .setView(content).setNegativeButton(android.R.string.cancel, null).create()
        val worker = Executors.newSingleThreadExecutor()
        dialog.setOnDismissListener { worker.shutdownNow() }
        list.setOnItemClickListener { _, _, position, _ ->
            val chosen = adapter.getItem(position).packageName
            dialog.dismiss()
            selected(chosen)
        }
        dialog.show()
        worker.execute {
            val entries = runCatching { activity.packageManager.getInstalledApplications(0) }.getOrDefault(emptyList())
                .filter { info: ApplicationInfo -> info.uid % 100000 in 10000..19999 && info.packageName !in IsolationPolicy.PROTECTED_PACKAGES }
                .map { Entry(it.packageName, runCatching { it.loadLabel(activity.packageManager).toString() }.getOrDefault(it.packageName)) }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            Handler(Looper.getMainLooper()).post {
                if (dialog.isShowing && !activity.isDestroyed) { all.addAll(entries); filter() }
            }
        }
    }
}
