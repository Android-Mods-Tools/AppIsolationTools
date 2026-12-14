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
