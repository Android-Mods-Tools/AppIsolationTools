package dev.ryuya.appisolationtools

import org.json.JSONArray
import org.json.JSONObject

/** 登録件数の集計対象。登録元のモジュールはパスだけでは判別できない。 */
internal val OWN_SUSFS_PATHS = listOf(
    "/data/adb/app-isolation-tools",
    "/data/adb/onyxzygisk",
    "/data/adb/modules/onyxzygisk",
    "/data/adb/modules/$ZN_ID",
)

internal fun formatSusfsPathCommand(action: String, path: String): String {
    require(action == "add" || action == "del")
    require(path in OWN_SUSFS_PATHS)
    return "$action $path\n"
}

internal fun safeSusfsDirectoryMode(path: String, observedMode: Int?): Int {
    val fallback = when (path) {
        "/data/adb/app-isolation-tools" -> 0x1c0 // 8 進数の 0700
        "/data/adb/onyxzygisk" -> 0x16d // 8 進数の 0555
        else -> 0x1ed // 8 進数の 0755
    }
    val mode = observedMode?.and(0x1ff) ?: return fallback
    // 既にグループまたはその他に書き込み権限がある場合は安全な既定値へ修復する。
    return if ((mode and 0x12) != 0) fallback else mode
}

internal fun encodeSusfsSyncStatus(bootId: String, addedPaths: Collection<String>): String {
    require(bootId.isNotBlank() && bootId.none { it == '\n' || it == '\r' })
    return buildString {
        append("api=1\nboot=$bootId\n")
        addedPaths.filter { it in OWN_SUSFS_PATHS }.distinct().forEach { append("added=$it\n") }
    }
}

internal fun parseSusfsSyncAdded(text: String, bootId: String): Set<String> {
    if (bootId.isBlank() || text.lineSequence().firstOrNull { it.startsWith("api=") } != "api=1" ||
        text.lineSequence().firstOrNull { it.startsWith("boot=") } != "boot=$bootId") return emptySet()
    return text.lineSequence().filter { it.startsWith("added=") }
        .map { it.removePrefix("added=") }.filter { it in OWN_SUSFS_PATHS }.toSet()
}

internal fun parseSusfsSupported(text: String): Boolean = text.trim() == "Supported"

private val featureName = Regex("[A-Z0-9_]+")

internal fun parseSusfsFeatures(text: String): List<String> =
    text.lineSequence().map { it.trim() }.filter { featureName.matches(it) }.distinct().toList()

internal fun susfsFeatureSummary(features: List<String>): List<String> =
    listOf("SUS_PATH", "SUS_MOUNT", "SUS_MAP", "HIDE_KSU_SUSFS_SYMBOLS")
        .filter { "CONFIG_KSU_SUSFS_$it" in features }

internal fun parseSusfsProtectedPaths(procSusfsPathText: String): Set<String> =
    procSusfsPathText.lineSequence().map { it.trim() }
        .filter { it.startsWith("path=/") }
        .map { it.removePrefix("path=").takeWhile { char -> !char.isWhitespace() } }
        .toSet()

private fun displayValue(text: String): String =
    text.trim().lineSequence().first().filterNot {
        it.isISOControl() || it.category == CharCategory.FORMAT || it == '\u2028' || it == '\u2029'
    }.take(64).trim()

/** 読み取り専用の診断結果。登録件数が不明な場合は 0 件と区別する。 */
internal data class SusfsState(
    val lkmSupported: Boolean = false,
    val lkmLoaded: Boolean = false,
    val version: String = "",
    val variant: String = "",
    val features: List<String> = emptyList(),
    val existingPathsCount: Int = 0,
    val protectedPathsCount: Int? = null,
    val selinuxHideEnabled: Boolean? = null,
    val avcSpoofEnabled: Boolean? = null,
    val pathControlAvailable: Boolean = false,
    val optInEnabled: Boolean = false,
    val existingOwnPaths: List<String> = emptyList(),
    val protectedOwnPaths: List<String> = emptyList(),
) {
    val detected: Boolean get() = lkmSupported && lkmLoaded
    val missingOwnPaths: List<String> get() = existingOwnPaths.filterNot { it in protectedOwnPaths }
    val canToggleProtect: Boolean get() = detected && pathControlAvailable
    val needsSync: Boolean get() = canToggleProtect && optInEnabled && missingOwnPaths.isNotEmpty()
    val fullyProtected: Boolean get() = canToggleProtect && existingOwnPaths.isNotEmpty() && missingOwnPaths.isEmpty()

    fun withDetails(
        versionText: String,
        variantText: String,
        procPathText: String?,
        existingOwnPaths: List<String>,
        selinuxHideEnabled: Boolean? = null,
        avcSpoofEnabled: Boolean? = null,
        procPathWritable: Boolean = false,
        optInEnabled: Boolean = false,
    ): SusfsState {
        if (!detected) return this
        val existing = existingOwnPaths.filter { it in OWN_SUSFS_PATHS }.distinct()
        val registered = procPathText?.let(::parseSusfsProtectedPaths)
        return copy(
            version = displayValue(versionText),
            variant = displayValue(variantText),
            existingPathsCount = existing.size,
            protectedPathsCount = registered?.let { paths -> existing.count { it in paths } },
            existingOwnPaths = existing,
            protectedOwnPaths = existing.filter { it in registered.orEmpty() },
            pathControlAvailable = procPathText != null && procPathWritable && "CONFIG_KSU_SUSFS_SUS_PATH" in features,
            optInEnabled = optInEnabled,
            selinuxHideEnabled = selinuxHideEnabled,
            avcSpoofEnabled = avcSpoofEnabled,
        )
    }

    companion object {
        fun evaluate(supportText: String, featuresText: String, lkmInitState: String): SusfsState {
            val features = parseSusfsFeatures(featuresText)
            val supported = parseSusfsSupported(supportText) && "SUSFS_LKM_MODULES" in features
            val loaded = lkmInitState.trim() == "live"
            return SusfsState(
                lkmSupported = supported,
                lkmLoaded = loaded,
                features = if (supported && loaded) features else emptyList(),
            )
        }
    }
}

/** 生のパスや他モジュールの登録内容は管理画面に渡さない。 */
internal fun JSONObject.putSusfsState(state: SusfsState): JSONObject {
    fun flag(value: Boolean?) = when (value) {
        true -> 1
        false -> 0
        null -> -1
    }
    return put("susfsDetected", state.detected)
        .put("susfsLkmSupported", state.lkmSupported)
        .put("susfsLkmLoaded", state.lkmLoaded)
        .put("susfsVersion", state.version)
        .put("susfsVariant", state.variant)
        .put("susfsFeatures", JSONArray(state.features))
        .put("susfsExistingPathsCount", state.existingPathsCount)
        .put("susfsProtectedPathsCount", state.protectedPathsCount ?: -1)
        .put("susfsPathControl", state.pathControlAvailable)
        .put("susfsProtectEnabled", state.optInEnabled)
        .put("susfsNeedsSync", state.needsSync)
        .put("susfsFullyProtected", state.fullyProtected)
        .put("ksuSelinuxHide", flag(state.selinuxHideEnabled))
        .put("ksuAvcSpoof", flag(state.avcSpoofEnabled))
}
