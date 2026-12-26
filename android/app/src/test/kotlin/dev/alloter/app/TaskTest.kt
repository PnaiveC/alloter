package dev.alloter.app

import java.time.LocalDate
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class TaskTest {
    private val monday = LocalDate.of(2026, 12, 7)
    private val saturday = monday.plusDays(5)

    private fun config(
        mode: Mode,
        weights: List<Int>,
        targets: List<Long>,
        strategy: Strategy = Strategy.BALANCED
    ) = TaskConfig(
        mode, mode.defaultStart(monday),
        weights.mapIndexed { index, weight -> Item(index.toLong(), "道具$index", weight) },
        targets.mapIndexed { index, target -> Participant(index.toLong(), "玩家$index", target) },
        strategy
    )

    @Test fun datesAndWeightedLimits() {
        assertEquals(saturday, Mode.DAILY.defaultStart(monday.plusDays(6)))
        assertEquals(monday, Mode.WEEKLY.defaultStart(monday.plusDays(6)))
        val task = config(Mode.DAILY, listOf(2, 1, 1), listOf(1))
        assertEquals(160L, task.theoreticalTotal)
        assertEquals(80L, config(Mode.DAILY, listOf(1, 1), listOf(1)).theoreticalTotal)
        assertEquals(32L, task.personalLimit)
        assertEquals(saturday.plusDays(7), task.end)
        assertEquals(0, task.initialSlot(monday))
        assertEquals(3, task.initialSlot(saturday.plusDays(3)))
        assertEquals(7, task.initialSlot(saturday.plusDays(8)))
        val weekly = config(Mode.WEEKLY, listOf(2), listOf(1))
        assertTrue(weekly.current(0, monday.plusDays(6)))
        assertFalse(weekly.current(0, monday.plusWeeks(1)))
        assertEquals("1", ItemInput(1, "A").weight)
        val draft = task.copyDraft(monday)
        assertTrue(runCatching { draft.copy(players = listOf(PlayerInput(1, "玩家", "33"))).configuration() }.isFailure)
        assertTrue(runCatching { draft.copy(players = listOf(PlayerInput(1, "玩家", "-1"))).configuration() }.isFailure)
    }

    @Test fun zeroTargetsStayInRosterAndNeverReceiveStock() {
        for (mode in Mode.entries) {
            val original = config(mode, listOf(2), listOf(0, 1, 1, 1, 1, 1))
            val task = original.copyDraft(monday).configuration()
            assertEquals(original.players, task.players)
            assertEquals(0L, task.adaptedTargets().getValue(0L))
            val result = optimizeSchedule(task, monday, requireFull = true)
            assertNull(validateFullAllocation(task, monday, result))
            assertNull(validateSchedule(task, result, monday))
            assertTrue(result.records.none { it.portion.playerId == 0L })
            assertNotNull(validateSchedule(task, Schedule(listOf(Distribution(Portion(0, 0, 0))))))
            assertNotNull(validateFullAllocation(task.copy(players = task.players.dropLast(1)), monday))
        }
    }

    @Test fun playerNamesUseRowNumbersAndStrictPrefixes() {
        assertEquals("玩家1", nextPlayerName(emptyList()))
        assertEquals("玩家3", nextPlayerName(listOf(PlayerInput(7, " 玩家2 ", "0"))))
        val names = savedPlayerNames(" 小王 \n小王\n\n王小明\nAlpha Beta")
        assertEquals(listOf("小王", "王小明", "Alpha Beta"), names)
        assertEquals(listOf("小王"), matchingNames(names, "小"))
        assertEquals(listOf("Alpha Beta"), matchingNames(names, "al"))
        assertTrue(matchingNames(names, "Beta").isEmpty())
        assertTrue(matchingNames(names, "").isEmpty())
        assertTrue(matchingNames(names + "小王子", "小王").isEmpty())
        assertTrue(matchingNames(names, "alpha beta").isEmpty())
        assertEquals(names + "甲", rememberNames(names, listOf(" 甲 ", "甲", "小王", "玩家1", " ")))
    }

    @Test fun undersizedRosterAndIndivisibleQuota() {
        val config = config(Mode.DAILY, listOf(2), listOf(1, 15))
        val result = optimizeSchedule(config, monday)
        assertEquals(16, result.records.size)
        assertTrue(result.records.groupBy { it.portion.slot }.values.all { it.size == 2 })
        val summary = TaskSummary(Task("a", 0, config, result), monday)
        assertEquals(StockSummary(24, 0), summary.stock.getValue(0))
        assertEquals(listOf(16L, 16L), summary.projected.values.sorted())
    }

    @Test fun allStrategiesAgreeWithExhaustiveWeightedWeeklyChoices() {
        val targets = listOf(
            listOf(1L, 3, 2, 5, 7, 6),
            listOf(7L, 6, 5, 4, 3, 2),
            listOf(3L, 3, 5, 5, 7, 7)
        )
        val weights = listOf(4, 2, 1)
        for (target in targets) for (strategy in Strategy.entries) {
            val config = config(Mode.WEEKLY, weights, target, strategy)
            val result = optimizeSchedule(config, monday)
            assertFalse(result.budgetReached)
            assertEquals(15, result.records.size)
            val totals = TaskSummary(Task("a", 0, config, result), monday).projected
            val actual = evaluation(strategy, target, target.indices.map { totals[it.toLong()] ?: 0L })
            val candidates = target.indices.flatMap { a ->
                target.indices.flatMap { b ->
                    target.indices.map { c ->
                        val omitted = listOf(a, b, c)
                        evaluation(strategy, target, target.indices.map { player ->
                            weights.indices.sumOf { item -> if (player == omitted[item]) 0L else weights[item].toLong() }
                        })
                    }
                }
            }
            val best = candidates.minWith { first, second ->
                compareValuesBy(first, second, { it[0] }, { it[1] }, { it[2] })
            }
            assertEquals("$target $strategy", best, actual)
        }
    }

    @Test fun reoptimizationKeepsIssuedAndExpiredAndFillsRemainingSlots() {
        val config = config(Mode.DAILY, listOf(2, 1), List(7) { 20L })
        val original = optimizeSchedule(config, saturday)
        val task = Task("a", 1, config, original)
        val issued = task.changeIssue(original.records.first().portion, true, saturday)
        val today = saturday.plusDays(1)
        val fixed = issued.locked(today)
        val updated = optimizeSchedule(config, today, fixed)
        assertNull(validateSchedule(config, updated, today, fixed))
        assertEquals(80, updated.records.size)
        assertEquals(9, updated.records.count { it.status(config, today) == IssueStatus.EXPIRED })
        assertEquals(10, updated.records.count { it.status(config, today) == IssueStatus.PENDING })
        assertEquals(1, updated.records.count { it.status(config, today) == IssueStatus.ISSUED })
        assertEquals(60, updated.records.count { it.status(config, today) == IssueStatus.PLANNED })
        assertNotNull(validateSchedule(config, updated.copy(records = updated.records - fixed.first()), today, fixed))
        assertNotNull(validateSchedule(config, updated.copy(records = updated.records + updated.records.last())))
        val undone = issued.changeIssue(firstIssued(issued), false, today)
        assertEquals(IssueStatus.EXPIRED, undone.schedule.records.first { it.portion == firstIssued(issued) }
            .status(config, today))
        val after = saturday.plusDays(8)
        assertEquals(issued.schedule.records.toSet(), optimizeSchedule(config, after, issued.locked(after)).records.toSet())
    }

    @Test fun fullModeAdaptsTargetsAndRejectsUnavailableStock() {
        val config = config(Mode.WEEKLY, listOf(2, 1), listOf(3, 1, 1, 1, 1, 1))
        val adapted = config.adaptedTargets()
        assertEquals(15L, adapted.values.sum())
        assertTrue(adapted.values.all { it in 0..config.personalLimit })
        val result = optimizeSchedule(config, monday, requireFull = true)
        assertTrue(result.targetsAdapted)
        assertEquals(10, result.records.size)
        val daily = config(Mode.DAILY, listOf(1), List(5) { 1L })
        assertTrue(runCatching { optimizeSchedule(daily, saturday.plusDays(1), requireFull = true) }.isFailure)
        val tooFew = config.copy(players = config.players.take(4))
        assertTrue(runCatching { optimizeSchedule(tooFew, monday, requireFull = true) }.isFailure)
        assertEquals(1, TaskDraft.example(Mode.WEEKLY, monday).items.size)
        assertEquals("星期六", daily.weekday(0))
        assertEquals("星期日", daily.weekday(1))
    }

    private fun firstIssued(task: Task): Portion =
        task.schedule.records.first { it.issuedOn != null }.portion

    @Test fun cappedSearchStillProducesMaximumValidStock() {
        val config = config(Mode.DAILY, listOf(8, 6, 4, 2), List(12) { 19L })
        val result = optimizeSchedule(config, saturday, nodeLimit = 0)
        assertTrue(result.budgetReached)
        assertEquals(160, result.records.size)
        assertNull(validateSchedule(config, result, saturday))
    }

    @Test fun totalQuotaBoundCanProveAPlanOptimalWithoutSearching() {
        val config = config(Mode.WEEKLY, listOf(1), List(6) { 1L })
        val result = optimizeSchedule(config, monday, nodeLimit = 0)
        assertFalse(result.budgetReached)
        assertEquals(5, result.records.size)
        assertNull(validateSchedule(config, result, monday))
    }

    private fun evaluation(strategy: Strategy, targets: List<Long>, totals: List<Long>): List<Double> {
        val errors = targets.zip(totals) { target, total -> abs(target - total).toDouble() }
        val relatives = errors.zip(targets) { error, target -> error * (420L / target) }
        val max = errors.max()
        val sum = errors.sum()
        return when (strategy) {
            Strategy.BALANCED -> listOf(max, sum, 0.0)
            Strategy.EXACT -> listOf(errors.count { it != 0.0 }.toDouble(), max, sum)
            Strategy.OVERALL -> listOf(errors.sumOf { it * it }, max, sum)
            Strategy.RELATIVE -> listOf(relatives.max(), relatives.sum(), sum)
        }
    }

    @Test
    fun issueProgressCountsPortionsAndTracksUndo() {
        val first = Distribution(Portion(0, 1, 1), monday)
        val second = Distribution(Portion(0, 2, 1), monday)
        assertFalse(emptyList<Distribution>().issueProgress().complete)
        assertTrue(listOf(first, second).issueProgress().complete)
        val partial = listOf(first, second.copy(issuedOn = null)).issueProgress()
        assertEquals(IssueProgress(1, 2), partial)
        assertFalse(partial.complete)
    }
}
