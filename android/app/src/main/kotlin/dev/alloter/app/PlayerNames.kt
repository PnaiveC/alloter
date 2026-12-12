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
    if (prefix.isBlank()) emptyList() else names.filter { it.startsWith(prefix, ignoreCase = true) }
