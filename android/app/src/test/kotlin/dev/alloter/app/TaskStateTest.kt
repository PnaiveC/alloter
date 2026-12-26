package dev.alloter.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class TaskStateTest {
    private val today = LocalDate.of(2026, 12, 12)

    @Test fun legacyMigrationPreservesConfigurationAndEveryRecipientList() {
        val draft = Draft.example()
        val plan = generatePlan(draft)
        val edited = draft.copy(players = draft.players + PlayerInput(123, "未完成", "0"))
        val state = TaskState.migrate(edited, plan, today, false)
        val task = checkNotNull(state.active(Mode.DAILY))
        assertNull(task.config.start)
        assertEquals(7, task.config.initialSlot(today, 7))
        assertEquals(edited.players, state.drafts.getValue(Mode.DAILY).players)
        assertEquals(plan.items, task.config.items.map { it.name })
        val names = task.config.players.associate { it.id to it.name }
        for (day in 0 until DAY_COUNT) for (item in 0 until ITEM_COUNT) {
            assertEquals(
                plan.recipients(day, item),
                task.schedule.recipients(day, item + 1L).map { names.getValue(it.portion.playerId) }
            )
        }
        val bound = state.bindDate(task.id, task.revision, today).task(task.id)
        assertEquals(today, bound.config.start)
        assertEquals(task.schedule, bound.schedule)
        assertTrue(runCatching { state.bindDate(task.id, task.revision, today).bindDate(task.id, 2, today) }.isFailure)
    }

    @Test fun copyHasIndependentHistoryAndReusesOnlyConfiguration() {
        val draft = TaskDraft.example(Mode.WEEKLY, today)
        val original = create(TaskState(), draft, "original")
        val task = original.task("original")
        val portion = task.schedule.records.first().portion
        val issued = original.changeIssue(task.id, task.revision, portion, true, today)
        val copy = task.config.copyDraft(today)
        val withCopy = create(issued, copy, "copy")
        assertEquals(task.config, withCopy.task("copy").config)
        assertTrue(withCopy.task("copy").schedule.records.none { it.issuedOn != null })
        assertEquals(today, withCopy.task("original").schedule.records.first().issuedOn)
        assertEquals("copy", withCopy.active(Mode.WEEKLY)?.id)
        val removed = withCopy.delete("copy", 1)
        assertEquals("original", removed.active(Mode.WEEKLY)?.id)
        assertNull(removed.active(Mode.DAILY))
    }

    @Test fun stalePreviewCannotOverwriteIssuanceOrCrossDateBoundary() {
        val original = create(TaskState(), TaskDraft.example(Mode.DAILY, today), "task")
        val task = original.task("task")
        val preview = TaskPreview(task, today, task.revision)
        val first = task.schedule.records.first()
        val updated = original.changeIssue(task.id, task.revision, first.portion, true, today)
        assertTrue(runCatching { original.commit(preview, today.plusDays(1)) }.isFailure)
        assertTrue(runCatching { updated.commit(preview, today) }.isFailure)
        val reloaded = updated.task(task.id)
        val modified = reloaded.copy(schedule = task.schedule)
        assertTrue(runCatching { updated.commit(TaskPreview(modified, today, reloaded.revision), today) }.isFailure)
        val valid = updated.commit(TaskPreview(reloaded, today, reloaded.revision), today)
        assertEquals(today, valid.task(task.id).schedule.records.first().issuedOn)
    }

    @Test fun overlayCompletionIsAtomicAndUndoAllowsCompletingAgain() {
        val initial = create(TaskState(), TaskDraft.example(Mode.DAILY, today), "task")
        val task = initial.task("task")
        val item = task.config.items.first()
        val complete = initial.completeIssue(task.id, task.revision, 0, item.id, today)
        val updated = complete.task(task.id)
        val issued = updated.schedule.records.filter { it.issuedOn != null }
        assertEquals(5, issued.size)
        assertTrue(issued.all { it.portion.slot == 0 && it.portion.itemId == item.id })
        assertEquals(complete, complete.completeIssue(task.id, updated.revision, 0, item.id, today))
        assertTrue(runCatching { complete.completeIssue(task.id, updated.revision, 1, item.id, today) }.isFailure)
        val undone = complete.changeIssue(task.id, updated.revision, issued.first().portion, false, today)
        assertEquals(4, undone.task(task.id).schedule.records.count { it.issuedOn != null })
        val again = undone.completeIssue(task.id, undone.task(task.id).revision, 0, item.id, today)
        assertEquals(5, again.task(task.id).schedule.records.count { it.issuedOn != null })
    }

    @Test fun batchPlayersChecksWholeInputAndKeepsExistingIds() {
        val draft = TaskDraft.example(Mode.DAILY, today)
        val next = draft.appendPlayers("甲 0\n乙，2\n丙\t1\n丁")
        assertEquals(draft.players, next.players.take(draft.players.size))
        assertEquals(listOf("0", "2", "1", "1"), next.players.takeLast(4).map { it.quota })
        next.configuration()
        for (text in listOf("", "甲\n甲", "甲 -1", "甲 99999", "甲,abc", draft.players.first().name)) {
            assertTrue(runCatching { draft.appendPlayers(text) }.isFailure)
        }
    }

    @Test fun quickUndoOnlyRestoresNewlyConfirmedAndRejectsStaleRevision() {
        val initial = create(TaskState(), TaskDraft.example(Mode.DAILY, today).copy(start = today), "a")
        val first = initial.task("a").schedule.records.first { it.portion.slot == 0 }.portion
        val partial = initial.changeIssue("a", 1, first, true, today)
        val task = partial.task("a")
        val index = task.config.items.indexOfFirst { it.id == first.itemId }
        val undo = IssueUndo(task, 0, index)
        val done = partial.completeIssue("a", task.revision, 0, first.itemId, today)
        val restored = undo.applyTo(done, today)
        assertEquals(task.schedule, restored.task("a").schedule)
        assertTrue(runCatching { undo.applyTo(restored, today) }.isFailure)
        assertTrue(runCatching { undo.applyTo(done, today.plusDays(1)) }.isFailure)
    }

    @Test fun nextPendingWrapsAndStopsAtSlotBoundary() {
        val draft = TaskDraft.example(Mode.DAILY, today).copy(start = today)
        var task = create(TaskState(), draft, "a").task("a")
        val items = task.config.items
        assertTrue(items.size > 1)
        for (i in items.lastIndex downTo 1) task = task.completeIssue(0, items[i].id, today)
        assertEquals(0, task.nextPending(0, 1))
        task = task.completeIssue(0, items.first().id, today)
        assertNull(task.nextPending(0, 0))
        assertEquals(1, task.nextPending(1, 0))
    }

    private fun create(state: TaskState, draft: TaskDraft, id: String): TaskState {
        val config = draft.configuration()
        val task = Task(id, 0, config, optimizeSchedule(config, today))
        return state.commit(TaskPreview(task, today), today)
    }
}
