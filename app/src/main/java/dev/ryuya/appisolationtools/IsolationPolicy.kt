package dev.ryuya.appisolationtools

/** エンジンの書式と上限に合わせ、シェルの断片は受け付けない。 */
data class IsolationRule(val uid: Int, val packageName: String) {
    val isOwner get() = uid in 10000..19999
}

object IsolationPolicy {
    const val MAX_BYTES = 8192
    const val MAX_OWNER_RULES = 32
    // 固定版の両エンジンはファイル全体にも上限があり、同名の行を複数受理できない。
    private const val MAX_ENGINE_RULES = 32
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

    fun ownerPackages(rules: List<IsolationRule>) = rules.filter { it.isOwner }.map { it.packageName }

    fun registrationBlock(rules: List<IsolationRule>, name: String, uid: Int?): String = when {
        rules.any { it.isOwner && it.packageName == name } -> ""
        rules.count { it.isOwner } >= MAX_OWNER_RULES -> "ownerLimit"
        rules.size >= MAX_ENGINE_RULES -> "engineLimit"
        rules.any { it.packageName == name || it.uid == uid } -> "conflict"
        else -> ""
    }

    fun updateOwner(rules: List<IsolationRule>, name: String, uid: Int?, enabled: Boolean): List<IsolationRule> {
        require(validPackage(name) && name !in PROTECTED_PACKAGES)
        val remaining = rules.filterNot { it.isOwner && it.packageName == name }
        if (!enabled) return remaining
        require(uid != null && selectable(name, uid)) { "Target app is not installed" }
        require(registrationBlock(remaining, name, uid).isEmpty()) { "Registration limit or conflicting rule" }
        return remaining + IsolationRule(uid, name)
    }

    fun encode(rules: List<IsolationRule>): String {
        require(rules.size <= MAX_ENGINE_RULES)
        require(rules.map { it.packageName }.toSet().size == rules.size)
        require(rules.map { it.uid }.toSet().size == rules.size)
        rules.forEach { require(validPackage(it.packageName) && it.uid % 100000 in 10000..19999) }
        val text = HEADER + "\n" + rules.joinToString("") { "${it.uid} ${it.packageName}\n" }
        require(text.length <= MAX_BYTES)
        return text
    }

    fun decode(text: String): List<IsolationRule> {
        require(text.length <= MAX_BYTES && text.all { it.code <= 127 } && text.endsWith('\n'))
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

    /** 同一行はまとめ、UID とパッケージ名の対応を一意に決められる登録だけを残す。 */
    fun recover(text: String): List<IsolationRule> {
        val lines = text.lineSequence()
        if (lines.firstOrNull() != HEADER) return emptyList()
        val rows = lines.drop(1).mapNotNull { line ->
            val uid = line.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null
            val name = line.substringAfter(' ', "")
            if (uid % 100000 !in 10000..19999 || !validPackage(name) || line != "$uid $name") return@mapNotNull null
            IsolationRule(uid, name)
        }.distinct().toList()
        val uids = rows.groupingBy { it.uid }.eachCount()
        val names = rows.groupingBy { it.packageName }.eachCount()
        val recovered = rows.filter { uids[it.uid] == 1 && names[it.packageName] == 1 }
        require(recovered.size <= MAX_ENGINE_RULES) { "Too many valid rules to recover safely" }
        return recovered
    }
}
