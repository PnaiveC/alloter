package dev.alloter.app

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AllocationTest {
    @Test
    fun exampleMatchesTheReleasedDartAllocation() {
        val draft = Draft.example()
        val plan = generatePlan(draft)
        assertEquals(
            listOf(
                listOf(7, 7, 7, 7, 7, 7, 7, 7),
                listOf(7, 3, 7, 5, 7, 6, 7, 3),
                listOf(5, 7, 6, 3, 3, 7, 5, 6),
                listOf(3, 6, 5, 6, 6, 5, 3, 5),
                listOf(6, 1, 3, 5, 5, 2, 6, 3),
                listOf(1, 6, 4, 3, 2, 5, 1, 6),
                listOf(6, 1, 2, 4, 5, 2, 4, 1),
                listOf(0, 4, 1, 2, 0, 1, 2, 4)
            ),
            plan.players.map { it.days }
        )
        assertEquals(plan, generatePlan(draft))
        checkRules(plan, listOf(24, 20, 18, 16, 14, 12, 10, 6))
    }

    @Test
    fun fullAndZeroQuotasKeepAllRows() {
        val quotas = listOf(24, 24, 0, 24, 24, 24, 0)
        val plan = generatePlan(draft(quotas))
        checkRules(plan, quotas)
        for (row in plan.players) assertEquals(List(DAY_COUNT) { if (row.quota == 0) 0 else 7 }, row.days)
    }

    @Test
    fun oneHundredTwentySingleRecipientsCoverEverySlot() {
        val quotas = List(TOTAL_STOCK) { 1 }
        checkRules(generatePlan(draft(quotas)), quotas)
    }

    @Test
    fun randomLegalInputsMeetHardRulesAndSpreadTargets() {
        val random = Random(120)
        repeat(300) {
            var remaining = TOTAL_STOCK
            val quotas = mutableListOf(0, 0, 0)
            while (remaining > 0) {
                val quota = random.nextInt(1, minOf(remaining, MAX_QUOTA) + 1)
                remaining -= quota
                quotas.add(quota)
            }
            quotas.shuffle(random)
            checkRules(generatePlan(draft(quotas)), quotas)
        }
    }

    @Test
    fun invalidQuotasAreRejected() {
        val cases = listOf(
            listOf(24, 20, 18, 16, 14, 12, 10, 5),
            listOf(24, 20, 18, 16, 14, 12, 10, 7),
            listOf(25, 23, 24, 24, 24),
            listOf(24, 24, 24, 24, 24, -1),
            listOf(24, 24, 24, 24, 0)
        )
        for (quotas in cases) {
            val invalid = draft(quotas)
            assertNotNull(validateDraft(invalid))
            assertThrows(IllegalArgumentException::class.java) { generatePlan(invalid) }
        }
    }

    @Test
    fun inputRequiresNamesUniqueIdsAndDecimalQuotas() {
        val input = Draft.example()
        val first = input.players.first()
        val tail = input.players.drop(1)
        val badRows = listOf(first.copy(name = " "), first.copy(name = " 玩家2 "),
            first.copy(id = tail.first().id)) +
            listOf("", "24.0", "1e2", "0x18").map { first.copy(quota = it) }
        for (row in badRows) assertNotNull(validateDraft(input.copy(players = listOf(row) + tail)))
        assertNotNull(validateDraft(input.copy(items = listOf(" ", "B", "C"))))
        assertNull(validateDraft(input.copy(players = listOf(first.copy(quota = " 024 ")) + tail)))
    }

    @Test
    fun independentValidationRejectsCorruptRowsAndInventory() {
        val plan = generatePlan(Draft.example())
        val first = plan.players.first()
        val corrupt = listOf(
            first.copy(days = listOf(8) + first.days.drop(1)),
            first.copy(days = listOf(0) + first.days.drop(1)),
            first.copy(quota = first.quota - 1),
            first.copy(days = first.days.dropLast(1))
        )
        for (row in corrupt) assertNotNull(validatePlan(plan.copy(players = listOf(row) + plan.players.drop(1))))
        val second = plan.players[1]
        val masks = second.days.toMutableList()
        masks[1] = 5
        val tampered = plan.copy(players = listOf(first, second.copy(days = masks)) + plan.players.drop(2))
        assertTrue(validatePlan(tampered).orEmpty().contains("每类 5 份"))
    }

    private fun draft(quotas: List<Int>) = Draft(
        listOf("矿石", "木材", "结晶"),
        quotas.mapIndexed { index, quota -> PlayerInput(index.toLong(), "P$index", quota.toString()) }
    )

    private fun checkRules(plan: Plan, quotas: List<Int>) {
        assertNull(validatePlan(plan))
        assertEquals(quotas, plan.players.map { it.quota })
        var total = 0
        for (day in 0 until DAY_COUNT) {
            var dayTotal = 0
            for (item in 0 until ITEM_COUNT) {
                val names = plan.recipients(day, item)
                assertEquals(STOCK_PER_SLOT, names.size)
                assertEquals(STOCK_PER_SLOT, names.toSet().size)
                dayTotal += names.size
            }
            assertEquals(ITEM_COUNT * STOCK_PER_SLOT, dayTotal)
            total += dayTotal
        }
        assertEquals(TOTAL_STOCK, total)
        for (row in plan.players) {
            val daily = row.days.map { it.countOneBits() }
            val items = List(ITEM_COUNT) { type -> row.days.count { it and (1 shl type) != 0 } }
            assertTrue(daily.max() - daily.min() <= 1)
            assertTrue(items.max() - items.min() <= 1)
        }
    }
}
