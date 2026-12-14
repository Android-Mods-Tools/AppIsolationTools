package dev.ryuya.appisolationtools

/** エンジンの書式と上限に合わせ、シェルの断片は受け付けない。 */
data class IsolationRule(val uid: Int, val packageName: String)

object IsolationPolicy {
    const val HEADER = "app-isolation-v1"
    const val TARGET = "com.ymaghsoft.dktools.deb"
    val PROTECTED_PACKAGES = setOf("android", "com.android.systemui", "com.sec.android.app.launcher", "dev.ryuya.appisolationtools")
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun validPackage(value: String) = value.length <= 200 && packagePattern.matches(value)

    // Root 操作の対象は所有者ユーザーの通常アプリだけに限定する。
    fun selectable(name: String, uid: Int) = uid in 10000..19999 && validPackage(name) && name !in PROTECTED_PACKAGES

    /** 同じ名前でも別ユーザーのプロセスは診断に含めない。 */
    fun matchesProcess(name: String, targetUid: Int, process: String, processUid: Int): Boolean {
        if (targetUid < 0 || processUid < 0 || targetUid / 100000 != processUid / 100000) return false
        if (targetUid != processUid && processUid % 100000 !in 90000..99999) return false
        return process == name || (process.startsWith("$name:") && process.length > name.length + 1)
    }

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
