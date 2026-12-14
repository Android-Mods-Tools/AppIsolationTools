package dev.ryuya.appisolationtools

import org.junit.Assert.*
import org.junit.Test

class IsolationPolicyTest {
    @Test fun roundTripKeepsUidAndPackageBoundaries() {
        val rules = listOf(IsolationRule(10991, IsolationPolicy.TARGET), IsolationRule(1010992, "com.example.other"))
        assertEquals(rules, IsolationPolicy.decode(IsolationPolicy.encode(rules)))
        assertEquals(emptyList<IsolationRule>(), IsolationPolicy.decode("app-isolation-v1\n"))
    }

    @Test fun rejectsShellAndPathFragmentsAndDuplicateUid() {
        for (name in listOf("com.example;id", "../com.example", "com.example\n0 android", "com.example:worker", "android")) {
            assertFalse(IsolationPolicy.validPackage(name))
        }
        for (text in listOf("app-isolation-v1", "app-isolation-v1\n10991 com.a.b", "app-isolation-v1\n0 android\n", "app-isolation-v1\n10991 com.a.b\n10991 com.c.d\n")) {
            assertThrows(IllegalArgumentException::class.java) { IsolationPolicy.decode(text) }
        }
    }

    @Test fun processScopeRequiresExactNameAndSameUserForIsolatedUids() {
        fun matches(process: String, uid: Int, target: Int = 10042) =
            IsolationPolicy.matchesProcess("com.example.app", target, process, uid)
        assertTrue(matches("com.example.app", 10042))
        assertTrue(matches("com.example.app:worker", 10042))
        assertTrue(matches("com.example.app:isolated", 99002))
        assertTrue(matches("com.example.app:isolated", 1099002, 1010042))
        assertFalse(matches("com.example.app2", 10042))
        assertFalse(matches("com.example.app:worker", 10043))
        assertFalse(matches("com.example.app.old:isolated", 99002))
        assertFalse(matches("com.example.app", 1010042))
        assertFalse(matches("com.example.app:isolated", 1099002))
        assertFalse(matches("com.example.app:isolated", 99002, 1010042))
    }

    @Test fun quotesPathsWithoutExecutingSubstitutions() {
        assertEquals("'a'\\''b'", shellQuote("a'b"))
        assertEquals("'\$(id)'", shellQuote("\$(id)"))
    }
}
