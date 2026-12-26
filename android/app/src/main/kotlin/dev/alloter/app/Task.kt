package dev.alloter.app

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit.DAYS
import java.time.temporal.TemporalAdjusters.previousOrSame
import java.math.BigInteger

internal enum class Mode(val title: String, val slots: Int) {
    DAILY("按天分配", 8),
    WEEKLY("按周分配", 1);

    fun defaultStart(today: LocalDate): LocalDate =
        normalize(today).plusDays(if (this == DAILY) 5 else 0)

    fun normalize(date: LocalDate): LocalDate = date.with(previousOrSame(DayOfWeek.MONDAY))

    fun dayLabel(slot: Int, start: LocalDate?): String {
        val weekdays = "一二三四五六日"
        val first = start?.dayOfWeek?.value ?: DayOfWeek.SATURDAY.value
        return weekdays[(first - 1 + slot) % weekdays.length].toString()
    }
}

internal enum class Strategy(val title: String) {
    BALANCED("个人偏差均衡优先"),
    OVERALL("综合最优"),
    EXACT("精确匹配人数优先"),
    RELATIVE("比例均衡")
}

internal data class ItemInput(val id: Long, val name: String, val weight: String = "1")
internal data class Item(val id: Long, val name: String, val weight: Int)
internal data class Participant(val id: Long, val name: String, val target: Long)

internal data class TaskDraft(
    val mode: Mode,
    val start: LocalDate,
    val items: List<ItemInput>,
    val players: List<PlayerInput>,
    val strategy: Strategy = Strategy.BALANCED,
    val byScore: Boolean = false
) {
    val personalLimit: Long
        get() = mode.slots * items.sumOf { (it.weight.toIntOrNull() ?: 0).coerceAtLeast(0).toLong() }

    fun configuration(): TaskConfig {
        require(items.isNotEmpty()) { "请添加至少一种道具" }
        val savedItems = items.mapIndexed { index, item ->
            val weight = parseQuota(item.weight)?.takeIf { it in 1..Int.MAX_VALUE }
            require(item.name.isNotBlank() && weight != null) {
                "请填写第 ${index + 1} 种道具的名称和正整数单份额度（最大 ${Int.MAX_VALUE}）"
            }
            Item(item.id, item.name.trim(), weight.toInt())
        }
        val limit = mode.slots * savedItems.sumOf { it.weight.toLong() }
        val savedPlayers = players.mapIndexed { index, player ->
            val name = player.name.trim()
            require(name.isNotEmpty()) { "请填写第 ${index + 1} 名玩家的名称" }
            if (byScore) {
                val score = parseQuota(player.score)
                require(score != null && score >= 0) { "${name}的分数须为非负整数" }
                return@mapIndexed Participant(player.id, name, score)
            }
            val target = parseQuota(player.quota)?.takeIf { it in 0..limit }
            require(target != null) { "${name}的目标额度须为 0 至 $limit 的整数" }
            Participant(player.id, name, target)
        }
        val raw = TaskConfig(mode, start, savedItems, savedPlayers, strategy, source = this)
        val config = if (byScore) raw.withTargets(raw.split(raw.theoreticalTotal)) else raw
        validateConfig(config)?.let { throw IllegalArgumentException(it) }
        return config
    }

    companion object {
        fun example(mode: Mode, today: LocalDate): TaskDraft {
            val example = Draft.example()
            return TaskDraft(
                mode, mode.defaultStart(today),
                example.items.take(if (mode == Mode.WEEKLY) 1 else example.items.size)
                    .mapIndexed { index, name -> ItemInput(index + 1L, name) },
                example.players.map { if (mode == Mode.WEEKLY) it.copy(quota = "1") else it }
            )
        }
    }
}

internal data class TaskConfig(
    val mode: Mode,
    val start: LocalDate?,
    val items: List<Item>,
    val players: List<Participant>,
    val strategy: Strategy,
    val imported: Boolean = false,
    val source: TaskDraft? = null
) {
    val end: LocalDate? get() = start?.plusDays(if (mode == Mode.DAILY) 7 else 6)
    val personalLimit: Long get() = mode.slots * items.sumOf { it.weight.toLong() }
    val theoreticalTotal: Long get() = STOCK_PER_SLOT * personalLimit

    fun slotDate(slot: Int): LocalDate? = start?.plusDays(slot.toLong())
    fun slotEnd(slot: Int): LocalDate? = if (mode == Mode.WEEKLY) end else slotDate(slot)
    fun expired(slot: Int, today: LocalDate): Boolean = slotEnd(slot)?.isBefore(today) == true
    fun current(slot: Int, today: LocalDate): Boolean =
        slotDate(slot)?.let { !today.isBefore(it) && !expired(slot, today) } == true

    fun weekday(slot: Int): String = "星期${mode.dayLabel(slot, start)}"

    fun initialSlot(today: LocalDate, legacySlot: Int = 0): Int =
        (start?.let { DAYS.between(it, today) } ?: legacySlot.toLong())
            .coerceIn(0, mode.slots - 1L).toInt()

    fun copyDraft(today: LocalDate): TaskDraft = source?.copy(start = mode.defaultStart(today)) ?: TaskDraft(
        mode, mode.defaultStart(today),
        items.map { ItemInput(it.id, it.name, it.weight.toString()) },
        players.map { PlayerInput(it.id, it.name, it.target.toString()) },
        strategy
    )
}

internal data class Portion(val slot: Int, val itemId: Long, val playerId: Long)
internal data class Distribution(val portion: Portion, val issuedOn: LocalDate? = null) {
    fun status(config: TaskConfig, today: LocalDate): IssueStatus = when {
        issuedOn != null -> IssueStatus.ISSUED
        config.expired(portion.slot, today) -> IssueStatus.EXPIRED
        config.current(portion.slot, today) -> IssueStatus.PENDING
        else -> IssueStatus.PLANNED
    }
}

internal enum class IssueStatus(val title: String) {
    PLANNED("计划分配"), ISSUED("已发放"), PENDING("待发放"), EXPIRED("已失效")
}

internal data class Schedule(
    val records: List<Distribution>,
    val budgetReached: Boolean = false,
    val targetsAdapted: Boolean = false
) {
    fun recipients(slot: Int, itemId: Long): List<Distribution> =
        records.filter { it.portion.slot == slot && it.portion.itemId == itemId }
}

internal data class Task(
    val id: String,
    val revision: Long,
    val config: TaskConfig,
    val schedule: Schedule
) {
    fun locked(today: LocalDate): List<Distribution> = schedule.records.filter {
        it.issuedOn != null || config.expired(it.portion.slot, today)
    }

    fun changeIssue(portion: Portion, issued: Boolean, today: LocalDate): Task {
        require(!issued || config.current(portion.slot, today)) { "仅可确认当前有效时段的发放" }
        val record = schedule.records.singleOrNull { it.portion == portion }
        require(record != null && (record.issuedOn != null) != issued) { "发放记录已变更" }
        return copy(schedule = schedule.copy(records = schedule.records.map {
            if (it.portion == portion) it.copy(issuedOn = today.takeIf { issued }) else it
        }))
    }

    fun completeIssue(slot: Int, itemId: Long, today: LocalDate): Task {
        require(config.current(slot, today)) { "仅可确认当前有效时段的发放" }
        require(schedule.recipients(slot, itemId).isNotEmpty()) { "当前道具没有分配记录" }
        return copy(schedule = schedule.copy(records = schedule.records.map {
            if (it.portion.slot == slot && it.portion.itemId == itemId && it.issuedOn == null) {
                it.copy(issuedOn = today)
            } else it
        }))
    }
}

internal fun validateFullAllocation(config: TaskConfig, today: LocalDate, schedule: Schedule? = null): String? =
    when {
        config.players.count { it.target > 0 } < STOCK_PER_SLOT -> "每种道具需要发完 5 份，至少需要 5 名目标额度大于 0 的玩家"
        (0 until config.mode.slots).any { config.expired(it, today) } ->
            "所选周期已有库存过期，请选择尚未失效的周期"
        schedule != null && schedule.records.size.toLong() != config.mode.slots.toLong() *
            config.items.size * STOCK_PER_SLOT -> "方案仍有未分配的道具，请检查任务配置"
        else -> null
    }

// Scale requested targets proportionally, distributing the remainder without
// exceeding anyone's theoretical limit. These targets guide the optimizer only.
internal fun TaskConfig.adaptedTargets(): Map<Long, Long> {
    if (players.sumOf { it.target } == theoreticalTotal) return players.associate { it.id to it.target }
    return split(theoreticalTotal)
}

internal fun TaskConfig.withTargets(values: Map<Long, Long>) =
    copy(players = players.map { it.copy(target = values.getValue(it.id)) })

internal fun TaskConfig.split(amount: Long): Map<Long, Long> {
    val targets = players.associateTo(linkedMapOf()) { it.id to 0L }
    var remaining = amount
    var candidates = players.filter { it.target > 0 }
    val cap = BigInteger.valueOf(personalLimit)
    while (candidates.isNotEmpty()) {
        val total = candidates.fold(BigInteger.ZERO) { sum, player -> sum + BigInteger.valueOf(player.target) }
        val pool = BigInteger.valueOf(remaining)
        val capped = candidates.filter { BigInteger.valueOf(it.target) * pool >= cap * total }
        if (capped.isNotEmpty()) {
            capped.forEach { targets[it.id] = personalLimit }
            remaining -= personalLimit * capped.size
            val ids = capped.mapTo(hashSetOf()) { it.id }
            candidates = candidates.filterNot { it.id in ids }
            continue
        }
        val remainders = candidates.map { player ->
            val share = (BigInteger.valueOf(player.target) * pool).divideAndRemainder(total)
            val rounded = share[0].toLong()
            targets[player.id] = rounded
            remaining -= rounded
            player.id to share[1]
        }
        remainders.sortedWith(compareByDescending<Pair<Long, BigInteger>> { it.second }.thenBy { it.first })
            .take(remaining.toInt()).forEach { (id, _) -> targets[id] = targets.getValue(id) + 1 }
        break
    }
    return targets
}

internal fun validateConfig(config: TaskConfig): String? = with(config) {
    when {
        start == null && (!imported || mode != Mode.DAILY) -> "活动日期无效"
        mode == Mode.WEEKLY && start?.dayOfWeek != DayOfWeek.MONDAY -> "自然周须从周一开始"
        items.isEmpty() || items.any { it.name.isBlank() || it.weight <= 0 } -> "道具配置无效"
        items.distinctBy { it.id }.size != items.size -> "道具标识重复"
        players.isEmpty() -> "请添加至少一名玩家"
        players.distinctBy { it.id }.size != players.size -> "玩家标识重复"
        players.distinctBy { it.name.trim() }.size != players.size -> "玩家名称重复"
        players.any {
            it.name.isBlank() || it.target !in 0L..personalLimit
        } -> "玩家目标额度无效"
        else -> null
    }
}

internal fun validateSchedule(
    config: TaskConfig,
    schedule: Schedule,
    today: LocalDate? = null,
    locked: List<Distribution> = emptyList()
): String? {
    validateConfig(config)?.let { return it }
    val players = config.players.associateBy { it.id }
    val items = config.items.map { it.id }.toSet()
    val fixed = locked.toSet()
    val records = schedule.records.toSet()
    if (!records.containsAll(fixed)) return "锁定的发放记录已变更"
    val portions = hashSetOf<Portion>()
    val counts = hashMapOf<Pair<Int, Long>, Int>()
    for (record in schedule.records) {
        val (slot, item, player) = record.portion
        if (slot !in 0 until config.mode.slots || item !in items || (players[player]?.target ?: 0) <= 0) {
            return "方案含无效时段、道具或玩家"
        }
        if (!portions.add(record.portion)) return "同一玩家在同一时段重复领取同种道具"
        val key = slot to item
        val count = (counts[key] ?: 0) + 1
        if (count > STOCK_PER_SLOT) return "每种道具每个时段最多分配 5 份"
        counts[key] = count
        if (record.issuedOn?.let { !config.current(slot, it) } == true) return "发放日期超出有效时段"
        if (today != null && record !in fixed && (config.expired(slot, today) || record.issuedOn != null)) {
            return "新方案含已失效时段或新增已发放记录"
        }
    }
    return null
}

internal data class StockSummary(val unassigned: Int, val expired: Int)

internal class TaskSummary(task: Task, today: LocalDate) {
    val projected: Map<Long, Long>
    val issued: Long
    val stock: Map<Long, StockSummary>

    init {
        val config = task.config
        val weights = config.items.associate { it.id to it.weight.toLong() }
        val totals = hashMapOf<Long, Long>()
        val assigned = hashMapOf<Pair<Long, Int>, Int>()
        var delivered = 0L
        for (record in task.schedule.records) {
            val (slot, item, player) = record.portion
            if (record.status(config, today) == IssueStatus.EXPIRED) continue
            val weight = weights.getValue(item)
            totals[player] = (totals[player] ?: 0) + weight
            val key = item to slot
            assigned[key] = (assigned[key] ?: 0) + 1
            if (record.issuedOn != null) delivered += weight
        }
        projected = totals
        issued = delivered
        stock = config.items.associate { item ->
            var unassigned = 0
            var expired = 0
            repeat(config.mode.slots) { slot ->
                val unused = STOCK_PER_SLOT - (assigned[item.id to slot] ?: 0)
                if (config.expired(slot, today)) expired += unused else unassigned += unused
            }
            item.id to StockSummary(unassigned, expired)
        }
    }
}
