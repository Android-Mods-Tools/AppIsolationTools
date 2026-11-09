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

    @Test fun quotesPathsWithoutExecutingSubstitutions() {
        assertEquals("'a'\\''b'", shellQuote("a'b"))
        assertEquals("'\$(id)'", shellQuote("\$(id)"))
    }
}
