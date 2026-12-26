package dev.alloter.app

import java.time.LocalDate

internal fun checkInputs(config: TaskConfig, today: LocalDate) {
    validateFullAllocation(config, today)?.let { throw IllegalArgumentException(it) }
}

internal class QuotaReview(val config: TaskConfig) {
    val suggested = config.adaptedTargets()
    private val weights = if (config.source?.byScore == true) {
        config.source.players.associate { it.id to requireNotNull(parseQuota(it.score)) }
    } else config.players.associate { it.id to it.target }

    // Bounded subset sums. For large inventories defer the check to the solver.
    private val reachable: Set<Long>? = run {
        var sums = setOf(0L)
        for (item in config.items) {
            if (sums.size > 4096) return@run null
            sums = sums.flatMapTo(hashSetOf()) { base ->
                (0..config.mode.slots).map { base + it * item.weight.toLong() }
            }
        }
        sums
    }

    fun balance(fixed: Map<Long, Long>): Map<Long, Long> {
        val remaining = config.theoreticalTotal - fixed.values.sum()
        require(remaining >= 0) { "固定额度已超过库存" }
        val free = config.withTargets(weights).players.filterNot { it.id in fixed }
        val result = config.copy(players = free).split(remaining)
        require(result.values.sum() == remaining) { "其余玩家无法接收剩余额度，请解除部分锁定" }
        return fixed + result
    }

    fun confirm(values: Map<Long, Long>, strict: Boolean): TaskConfig {
        val next = config.withTargets(values)
        for (player in next.players) {
            require(player.target in 0..config.personalLimit) { "${player.name} 超出个人上限" }
            require(weights[player.id] != 0L || player.target == 0L) { "${player.name} 原输入为 0，不参与分配" }
            if (strict && reachable != null && player.target !in reachable) {
                val near = reachable.sortedBy { kotlin.math.abs(it - player.target) }.take(2)
                error("${player.name} 的 ${player.target} 无法用整份道具组合，可改为 ${near.joinToString(" 或 ")}")
            }
        }
        require(values.values.sum() == config.theoreticalTotal) { "请先平衡总额度" }
        require(next.players.count { it.target > 0 } >= STOCK_PER_SLOT) { "至少需要 5 名正额度玩家" }
        return next
    }
}

internal fun Task.requireExact(today: LocalDate) {
    val projected = TaskSummary(this, today).projected
    val mismatch = config.players.firstOrNull { (projected[it.id] ?: 0L) != it.target } ?: return
    error(if (schedule.budgetReached) "搜索达到上限，尚未找到严格匹配方案，可尝试智能近似"
        else "无法同时满足全部额度（${mismatch.name} 等），请微调或选择智能近似")
}
