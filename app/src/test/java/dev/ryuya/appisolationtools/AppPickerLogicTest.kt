package dev.ryuya.appisolationtools

import org.junit.Assert.*
import org.junit.Test

class AppPickerLogicTest {
    private val user = AppPickerItem("dev.user", "Alpha", false, false, false)
    private val current = AppPickerItem("dev.current", "Zulu", false, false, true)
    private val system = AppPickerItem("dev.system", "Maps", true, false, false)
    private val isolated = AppPickerItem("dev.isolated", "設定", true, true, false)
    private val all = AppPickerLogic.prepare(listOf(user, system, current, isolated), emptySet(), null)

    @Test fun filtersKeepIsolatedSystemApps() {
        assertEquals(listOf(isolated, current, user), AppPickerLogic.filter(all, AppFilterMode.USER, " "))
        assertEquals(listOf(isolated), AppPickerLogic.filter(all, AppFilterMode.ISOLATED, ""))
        assertEquals(listOf(isolated, current, user, system), AppPickerLogic.filter(all, AppFilterMode.ALL, ""))
    }

    @Test fun matchesLabelAndPackageAfterTrimming() {
        assertEquals(listOf(user), AppPickerLogic.filter(all, AppFilterMode.USER, " lPh "))
        assertEquals(listOf(isolated), AppPickerLogic.filter(all, AppFilterMode.USER, " V.ISO "))
        assertEquals(listOf(isolated), AppPickerLogic.filter(all, AppFilterMode.ISOLATED, "設定"))
        assertTrue(AppPickerLogic.filter(all, AppFilterMode.USER, "Maps").isEmpty())
        assertTrue(AppPickerLogic.filter(emptyList(), AppFilterMode.ALL, "").isEmpty())
    }

    @Test fun prioritizesCurrentWithinEachGroupAndBreaksTiesByPackage() {
        val active = isolated.copy(packageName = "dev.active", label = "最終", isCurrent = true)
        val tie = user.copy(packageName = "dev.aaa", label = "alpha")
        assertEquals(listOf(active, isolated, current, tie, user),
            AppPickerLogic.prepare(listOf(user, current, isolated, tie, active), emptySet(), null))
    }

    @Test fun addsUnlistedRegistrationOnceAndFiltersWithoutResorting() {
        val list = AppPickerLogic.prepare(all, setOf("dev.removed", isolated.packageName), "dev.removed")
        assertEquals("dev.removed", list.first().packageName)
        assertTrue(list.first().isIsolated && list.first().isCurrent)
        assertEquals(2, AppPickerLogic.filter(list, AppFilterMode.ISOLATED, "").size)
        assertEquals(list.reversed(), AppPickerLogic.filter(list.reversed(), AppFilterMode.ALL, "dev."))
    }

    @Test fun restrictsSelectionToOrdinaryOwnerApps() {
        assertTrue(IsolationPolicy.selectable("dev.user", 10000))
        assertTrue(IsolationPolicy.selectable("dev.user", 19999))
        for (uid in listOf(0, 1000, 20000, 90000, 99001, 1010000, 1099001)) {
            assertFalse(IsolationPolicy.selectable("dev.user", uid))
        }
        for (name in IsolationPolicy.PROTECTED_PACKAGES + listOf("dev.user:isolated", "bad", "dev.user;id")) {
            assertFalse(IsolationPolicy.selectable(name, 10001))
        }
    }
}
