package dev.ryuya.appisolationtools

import java.io.File
import org.json.JSONException
import org.junit.Assert.*
import org.junit.Test

class LicensesCatalogTest {
    private val entries = LicensesCatalog.parse(
        """
        [
          {"id":"project","title":"App Isolation Tools","license":"AGPL-3.0","asset":"legal/app.txt"},
          {"id":"onyx-engine","title":"エンジン","license":"AGPL-3.0","asset":"legal/engine.txt"},
          {"id":"native-notices","title":"Native","license":"Other","asset":"legal/native.txt"},
          {"id":"notices","title":"Notices","license":"Other","asset":"legal/notices.txt"},
          {"id":"org.example:core","title":"Sample","license":"Apache License 2.0",
           "version":"1.7.3","asset":"legal/apache.txt","notice":"Copyright 2026"}
        ]
        """.trimIndent()
    )

    @Test fun parsesRequiredAndOptionalFields() {
        assertEquals("", entries.first().notice)
        assertEquals("", entries.first().version)
        assertEquals("legal/apache.txt", entries.last().asset)
        assertEquals("Copyright 2026", entries.last().notice)
    }

    @Test fun classifiesProjectsLibrariesAndOtherNotices() {
        val groups = entries.groupBy { it.section }.mapValues { (_, items) -> items.map { it.id } }
        assertEquals(listOf("project", "onyx-engine"), groups[LicenseSection.PROJECT])
        assertEquals(listOf("org.example:core"), groups[LicenseSection.LIBRARIES])
        assertEquals(listOf("native-notices", "notices"), groups[LicenseSection.NOTICES])
        assertEquals(LicenseSection.NOTICES, entries.first().copy(id = "extra").section)
    }

    @Test fun matchesTitleIdVersionAndLicenseIgnoringCaseAndWhitespace() {
        for (term in listOf("  aMpL ", "EXAMPLE:co", "1.7.3", "apache license")) {
            assertEquals(listOf(entries.last()), entries.filter { it.matches(term) })
        }
        assertEquals(entries[1], entries.single { it.matches("エンジン") })
    }

    @Test fun emptyQueryShowsAllAndNoticeAndAssetAreExcluded() {
        assertTrue(entries.all { it.matches("  ") })
        assertFalse(entries.any { it.matches("Copyright") || it.matches(".txt") })
        assertTrue(LicensesCatalog.parse("[]").isEmpty())
    }

    @Test(expected = JSONException::class)
    fun rejectsMissingAsset() {
        LicensesCatalog.parse("""[{"id":"project","title":"App","license":"AGPL-3.0"}]""")
    }

    @Test fun bundledCatalogHasUniqueIdsAndReadableDocuments() {
        val assets = File("src/main/assets")
        val catalog = LicensesCatalog.parse(assets.resolve(LicensesCatalog.PATH).readText())
        assertEquals(catalog.size, catalog.distinctBy { it.id }.size)
        assertEquals(BuildConfig.VERSION_NAME, catalog.single { it.id == "project" }.version)
        assertEquals(LicenseSection.entries.toSet(), catalog.map { it.section }.toSet())
        for (item in catalog) {
            assertTrue(item.id, assets.resolve(item.asset).length() > 0)
        }
    }

    @Test fun expandedNoticesReproduceTheOriginalDocumentWithinPerComponentCopyLimits() {
        val source = File("src/main/assets/legal/NATIVE-NOTICES.txt").readText()
        val sections = NativeNotices.expand(source)
        assertEquals(110, sections.size)
        assertTrue(sections.first().contains("Apache License"))
        assertTrue(sections.all { it.length <= NativeNotices.COPY_LIMIT })
        val original = sections.joinToString(NativeNotices.SEPARATOR)
        assertEquals("c463bf5fc98fd25f923f2310b7bb644610b4dfd64055612836c8e0b91097b9ed",
            sha256(original.toByteArray()))
    }

    @Test fun missingOrDuplicateSharedTextIsRejected() {
        val first = "test\n[L01]"
        val entry = NativeNotices.SEPARATOR + "[L01]\n本文"
        assertThrows(IllegalArgumentException::class.java) { NativeNotices.expand(first) }
        assertThrows(IllegalArgumentException::class.java) { NativeNotices.expand(first + entry + entry) }
        assertEquals(listOf("test\n本文"), NativeNotices.expand(first + entry))
    }
}
