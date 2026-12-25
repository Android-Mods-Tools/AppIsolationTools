package dev.ryuya.appisolationtools

import org.json.JSONArray

internal enum class LicenseSection { PROJECT, LIBRARIES, NOTICES }

internal data class LicenseEntry(
    val id: String,
    val title: String,
    val license: String,
    val asset: String,
    val version: String,
    val notice: String,
) {
    val section: LicenseSection
        get() = when {
            id == "project" || id == "onyx-engine" -> LicenseSection.PROJECT
            ':' in id -> LicenseSection.LIBRARIES
            else -> LicenseSection.NOTICES
        }

    fun matches(query: String): Boolean {
        val term = query.trim()
        return title.contains(term, true) || id.contains(term, true) ||
            version.contains(term, true) || license.contains(term, true)
    }
}

internal object LicensesCatalog {
    const val PATH = "legal/libraries.json"

    fun parse(json: String): List<LicenseEntry> {
        val entries = JSONArray(json)
        return List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            LicenseEntry(
                id = entry.getString("id"),
                title = entry.getString("title"),
                license = entry.getString("license"),
                asset = entry.getString("asset"),
                version = entry.optString("version"),
                notice = entry.optString("notice"),
            )
        }
    }
}

/** 末尾の共通本文を展開し、元のコンポーネント単位で表示・コピーする。 */
internal object NativeNotices {
    const val SEPARATOR = "\n-----------\n\n"
    const val COPY_LIMIT = 96 * 1024
    private val reference = Regex("""^\[L[0-9]+]$""", RegexOption.MULTILINE)

    fun expand(source: String): List<String> {
        val sections = source.split(SEPARATOR)
        val definitions = mutableMapOf<String, String>()
        val components = sections.filter { section ->
            val key = section.substringBefore('\n')
            if (!reference.matches(key)) return@filter true
            val body = section.substringAfter('\n', "").trimEnd('\n')
            require(body.isNotBlank() && definitions.put(key, body) == null)
            false
        }
        require(components.isNotEmpty())
        return components.map { section ->
            val expanded = reference.replace(section) { requireNotNull(definitions[it.value]) }
            require(expanded.isNotBlank() && !reference.containsMatchIn(expanded))
            expanded
        }
    }
}
