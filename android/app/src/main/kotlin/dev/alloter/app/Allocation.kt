package dev.alloter.app

internal const val DAY_COUNT = 8
internal const val ITEM_COUNT = 3
internal const val STOCK_PER_SLOT = 5
internal const val TOTAL_STOCK = DAY_COUNT * ITEM_COUNT * STOCK_PER_SLOT
internal const val MAX_QUOTA = DAY_COUNT * ITEM_COUNT

internal data class PlayerInput(val id: Long, val name: String, val quota: String, val score: String = "1")

internal data class Draft(val items: List<String>, val players: List<PlayerInput>) {
    val total: Long get() = players.sumOf { parseQuota(it.quota) ?: 0L }

    companion object {
        fun example() = Draft(
            listOf("道具A", "道具B", "道具C"),
            listOf(24, 20, 18, 16, 14, 12, 10, 6).mapIndexed { index, quota ->
                val number = index + 1
                PlayerInput(number.toLong(), "玩家$number", quota.toString())
            }
        )
    }
}

internal data class Allocation(val id: Long, val name: String, val quota: Int, val days: List<Int>)

internal data class Plan(val items: List<String>, val players: List<Allocation>) {
    fun recipients(day: Int, item: Int): List<String> =
        players.filter { it.days[day] and (1 shl item) != 0 }.map { it.name }
}

private val decimalInteger = Regex("-?[0-9]+")

private fun String.trimInput(): String =
    trim { it in '\u0009'..'\u000d' || it == '\u0085' || it == '\ufeff' || Character.isSpaceChar(it) }

internal fun parseQuota(text: String): Long? =
    text.trimInput().takeIf(decimalInteger::matches)?.toLongOrNull()

internal fun validateDraft(draft: Draft): String? {
    if (draft.items.size != ITEM_COUNT || draft.items.any { it.trimInput().isEmpty() }) {
        return "请填写全部 3 种道具名称"
    }
    val names = hashSetOf<String>()
    val ids = hashSetOf<Long>()
    var positive = 0
    for ((index, player) in draft.players.withIndex()) {
        val name = player.name.trimInput()
        if (name.isEmpty()) return "第 ${index + 1} 位玩家的名称不能为空"
        if (!names.add(name)) return "玩家名称重复：$name"
        if (!ids.add(player.id)) return "玩家标识重复"
        val quota = parseQuota(player.quota)
        if (quota == null || quota < 0 || quota > MAX_QUOTA) return "$name 的额度须为 0 至 24 的整数"
        if (quota > 0) positive++
    }
    if (positive < STOCK_PER_SLOT) return "至少需要 5 名额度大于 0 的玩家"
    if (draft.total != TOTAL_STOCK.toLong()) return "额度合计须为 120 份"
    return null
}

internal fun validatePlan(plan: Plan): String? {
    if (plan.items.size != ITEM_COUNT || plan.items.any { it.trimInput().isEmpty() }) {
        return "方案的道具名称无效"
    }
    val counts = Array(DAY_COUNT) { IntArray(ITEM_COUNT) }
    val ids = hashSetOf<Long>()
    val names = hashSetOf<String>()
    for (row in plan.players) {
        val name = row.name.trimInput()
        if (!ids.add(row.id) || name.isEmpty() || !names.add(name) ||
            row.quota !in 0..MAX_QUOTA || row.days.size != DAY_COUNT
        ) {
            return "方案中的玩家资料无效"
        }
        var actual = 0
        for ((day, mask) in row.days.withIndex()) {
            if (mask !in 0 until (1 shl ITEM_COUNT)) return "方案包含未知道具"
            for (type in 0 until ITEM_COUNT) {
                if (mask and (1 shl type) == 0) continue
                counts[day][type]++
                actual++
            }
        }
        if (actual != row.quota) return "$name 的实际分配与额度不符"
    }
    for ((day, types) in counts.withIndex()) {
        if (types.any { it != STOCK_PER_SLOT }) return "第 ${day + 1} 天有道具未按每类 5 份分配"
    }
    return null
}

internal fun generatePlan(draft: Draft): Plan {
    validateDraft(draft)?.let { throw IllegalArgumentException(it) }
    val spreadDays = intArrayOf(0, 4, 2, 6, 1, 5, 3, 7)
    val quotas = draft.players.map { checkNotNull(parseQuota(it.quota)).toInt() }
    var best = emptyList<Allocation>()
    var bestScore = Int.MAX_VALUE
    for (offset in spreadDays.indices) {
        var slot = offset
        var score = 0
        val rows = draft.players.mapIndexed { index, player ->
            val quota = quotas[index]
            val days = IntArray(DAY_COUNT)
            val dailyCounts = IntArray(DAY_COUNT)
            repeat(quota) {
                val day = spreadDays[slot % DAY_COUNT]
                days[day] = days[day] or (1 shl (slot % ITEM_COUNT))
                dailyCounts[day]++
                slot++
            }
            var received = 0
            for ((day, count) in dailyCounts.withIndex()) {
                received += count
                val error = received * DAY_COUNT - quota * (day + 1)
                score += error * error
            }
            Allocation(player.id, player.name.trimInput(), quota, days.toList())
        }
        if (score < bestScore) {
            best = rows
            bestScore = score
        }
    }
    val plan = Plan(draft.items.map { it.trimInput() }, best)
    validatePlan(plan)?.let { error(it) }
    return plan
}
