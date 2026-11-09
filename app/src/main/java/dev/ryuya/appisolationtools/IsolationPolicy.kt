package dev.ryuya.appisolationtools

/** Matches the backend's strict, bounded format. No shell fragments are accepted. */
data class IsolationRule(val uid: Int, val packageName: String)

object IsolationPolicy {
    const val HEADER = "app-isolation-v1"
    const val TARGET = "com.ymaghsoft.dktools.deb"
    val PROTECTED_PACKAGES = setOf("android", "com.android.systemui", "com.sec.android.app.launcher", "dev.ryuya.appisolationtools")
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun validPackage(value: String) = value.length <= 200 && packagePattern.matches(value)

    fun encode(rules: List<IsolationRule>): String {
        require(rules.size <= 32)
        require(rules.map { it.packageName }.toSet().size == rules.size)
        require(rules.map { it.uid }.toSet().size == rules.size)
        rules.forEach { require(validPackage(it.packageName) && it.uid % 100000 in 10000..19999) }
        val text = HEADER + "\n" + rules.joinToString("") { "${it.uid} ${it.packageName}\n" }
        require(text.length <= 8192)
        return text
    }

    fun decode(text: String): List<IsolationRule> {
        require(text.length <= 8192 && text.all { it.code <= 127 } && text.endsWith('\n'))
        val lines = text.dropLast(1).split('\n')
        require(lines.first() == HEADER)
        val rules = lines.drop(1).map { line ->
            val parts = line.split(' ')
            require(parts.size == 2)
            IsolationRule(parts[0].toInt(), parts[1])
        }
        require(encode(rules) == text)
        return rules
    }
}
