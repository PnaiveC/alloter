package dev.alloter.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class QuotaReviewTest {
    private val date = LocalDate.of(2026, 12, 7)
    private val draft = TaskDraft(
        Mode.WEEKLY, date, listOf(ItemInput(1, "甲"), ItemInput(2, "乙", "2")),
        (1L..7L).map { PlayerInput(it, "P$it", "2", "100") }, byScore = true
    )

    @Test fun scoresAndManualInputsStaySeparate() {
        val next = draft.appendPlayers("新人 999999\n旁观 0")
        val config = next.configuration()
        assertEquals(3L, config.players[7].target)
        assertEquals(0L, config.players[8].target)
        assertEquals(15L, config.players.sumOf { it.target })
        assertEquals(1L, next.copy(byScore = false).configuration().players[7].target)
        assertEquals(next, config.copyDraft(date))
    }

    @Test fun balanceHonorsLocksAndCapacity() {
        val review = QuotaReview(draft.configuration())
        val result = review.balance(mapOf(1L to 1L))
        assertEquals(1L, result[1L])
        assertEquals(15L, result.values.sum())
        assertTrue(result.values.all { it <= 3 })
        assertThrows(IllegalArgumentException::class.java) {
            review.balance(mapOf(1L to 0L, 2L to 0L, 3L to 0L))
        }
    }

    @Test fun globalConflictEvenWhenEachTargetIsReachable() {
        val review = QuotaReview(draft.configuration())
        val config = review.confirm(review.suggested, true)
        val task = Task("a", 0, config, optimizeSchedule(config, date, requireFull = true))
        assertNull(validateFullAllocation(config, date, task.schedule))
        assertThrows(IllegalStateException::class.java) { task.requireExact(date) }
        val limited = task.copy(schedule = task.schedule.copy(budgetReached = true))
        assertTrue(assertThrows(IllegalStateException::class.java) {
            limited.requireExact(date)
        }.message!!.contains("搜索达到上限"))
    }

    @Test fun strictRejectsUnreachableValuesAndAcceptsExactPlan() {
        val review = QuotaReview(draft.copy(items = listOf(ItemInput(1, "甲", "2"))).configuration())
        assertThrows(IllegalStateException::class.java) { review.confirm(review.suggested, true) }
        review.confirm(review.suggested, false)
        val config = review.confirm(review.balance(mapOf(1L to 0L, 2L to 0L)), true)
        Task("a", 0, config, optimizeSchedule(config, date, requireFull = true)).requireExact(date)
    }
}
