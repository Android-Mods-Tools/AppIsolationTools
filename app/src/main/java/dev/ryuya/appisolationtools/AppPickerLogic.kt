package dev.ryuya.appisolationtools

enum class AppFilterMode { USER, ISOLATED, ALL }

data class AppPickerItem(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val isIsolated: Boolean,
    val isCurrent: Boolean,
)

object AppPickerLogic {
    private val order = compareByDescending<AppPickerItem> { it.isIsolated }
        .thenByDescending { it.isCurrent }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
        .thenBy { it.packageName }

    /** 列挙できない登録もパッケージ名から個別に解除できるようにする。 */
    fun prepare(installed: List<AppPickerItem>, registered: Set<String>, current: String?): List<AppPickerItem> {
        val missing = registered - installed.map { it.packageName }.toSet()
        val unlisted = missing.filter { IsolationPolicy.validPackage(it) && it !in IsolationPolicy.PROTECTED_PACKAGES }
            .map { AppPickerItem(it, it, false, true, it == current) }
        return (installed + unlisted).sortedWith(order)
    }

    fun filter(items: List<AppPickerItem>, mode: AppFilterMode, query: String): List<AppPickerItem> {
        val term = query.trim()
        return items.filter {
            val included = when (mode) {
                AppFilterMode.USER -> !it.isSystem || it.isIsolated
                AppFilterMode.ISOLATED -> it.isIsolated
                AppFilterMode.ALL -> true
            }
            included && (term.isEmpty() || it.label.contains(term, true) || it.packageName.contains(term, true))
        }
    }
}
