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

    fun filterAndSort(items: List<AppPickerItem>, mode: AppFilterMode, query: String): List<AppPickerItem> {
        val term = query.trim()
        return items.filter {
            val included = when (mode) {
                AppFilterMode.USER -> !it.isSystem || it.isIsolated
                AppFilterMode.ISOLATED -> it.isIsolated
                AppFilterMode.ALL -> true
            }
            included && (term.isEmpty() || it.label.contains(term, true) || it.packageName.contains(term, true))
        }.sortedWith(order)
    }
}
