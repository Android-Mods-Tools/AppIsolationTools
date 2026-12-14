package dev.ryuya.appisolationtools

/** 機能の問い合わせ結果と今回の起動中に記録された件数。個々のアプリへの適用結果は含まない。 */
internal data class KernelUmountState(
    val supported: Boolean = false,
    val featureEnabled: Boolean = false,
    val optInEnabled: Boolean = false,
    val syncedThisBoot: Boolean = false,
    val totalTargets: Int = 0,
    val addedCount: Int = 0,
    val alreadyCount: Int = 0,
    val failedCount: Int = 0,
) {
    val active get() = featureEnabled && optInEnabled && syncedThisBoot && failedCount == 0
}

/** 未対応や矛盾した出力は、明示的な無効と区別する。 */
internal fun parseKsuFeature(text: String): Boolean? {
    var enabled: Boolean? = null
    val seen = mutableSetOf<String>()
    for (line in text.lineSequence()) {
        val key = line.substringBefore(':').trim()
        val value = line.substringAfter(':', "").trim()
        val result = when (key) {
            "Value" -> when (value) {
                "1" -> true
                "0" -> false
                else -> return null
            }
            "Status" -> when (value) {
                "enabled" -> true
                "disabled" -> false
                else -> return null
            }
            else -> continue
        }
        if (!seen.add(key) || (enabled != null && enabled != result)) return null
        enabled = result
    }
    return enabled
}

internal fun parseKsuFeatureEnabled(text: String): Boolean = parseKsuFeature(text) == true

/** 古い起動の記録や欠損した集計を同期成功として表示しない。 */
internal fun parseKernelUmountStatus(text: String, bootId: String): KernelUmountState {
    val unknown = KernelUmountState()
    if (bootId.isBlank() || text.field("api") != "1" || text.field("boot") != bootId) return unknown
    fun count(key: String) = text.field(key).takeIf { value -> value.all { it in '0'..'9' } }?.toIntOrNull()
    val total = count("total_targets") ?: return unknown
    val added = count("added_count") ?: return unknown
    val already = count("already_count") ?: return unknown
    val failed = count("failed_count") ?: return unknown
    if (added.toLong() + already + failed != total.toLong()) return unknown
    return KernelUmountState(
        syncedThisBoot = true, totalTargets = total, addedCount = added, alreadyCount = already, failedCount = failed,
    )
}
