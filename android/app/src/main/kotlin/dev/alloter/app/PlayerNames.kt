package dev.alloter.app

internal fun nextPlayerName(players: List<PlayerInput>): String {
    val taken = players.mapTo(hashSetOf()) { it.name.trim() }
    var index = players.size + 1
    while ("玩家$index" in taken) index++
    return "玩家$index"
}

internal fun savedPlayerNames(text: String): List<String> =
    text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

internal fun matchingNames(names: List<String>, prefix: String): List<String> =
    if (prefix.isBlank() || names.any { it.equals(prefix.trim(), ignoreCase = true) }) emptyList()
    else names.filter { it.startsWith(prefix, ignoreCase = true) }

internal fun rememberNames(saved: List<String>, entered: List<String>): List<String> =
    (saved + entered.map { it.trim() }.filter { it.isNotEmpty() && !it.matches(Regex("玩家[0-9]+")) }).distinct()

internal fun TaskDraft.appendPlayers(text: String): TaskDraft {
    val names = players.mapTo(hashSetOf()) { it.name.trim() }
    var id = players.maxOfOrNull { it.id } ?: 0L
    val limit = if (byScore) Long.MAX_VALUE else personalLimit
    val separator = Regex("""\s*[,，\t]\s*|\s+""")
    val rows = text.lines().mapIndexedNotNull { index, raw ->
        if (raw.isBlank()) return@mapIndexedNotNull null
        val parts = raw.trim().split(separator)
        val line = "第 ${index + 1} 行"
        require(parts.size in 1..2 && parts.first().isNotBlank()) { "$line 请填写姓名和额度" }
        val name = parts.first()
        require(names.add(name)) { "$line 玩家重名：$name" }
        val quota = parseQuota(parts.getOrNull(1) ?: "1")
        require(quota != null && quota in 0..limit) { "$line 输入须为 0–$limit 的整数" }
        if (byScore) PlayerInput(++id, name, "1", quota.toString()) else PlayerInput(++id, name, quota.toString())
    }
    require(rows.isNotEmpty()) { "请至少输入一名玩家" }
    return copy(players = players + rows)
}
