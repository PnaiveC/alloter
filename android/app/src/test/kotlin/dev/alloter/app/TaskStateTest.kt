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

    private fun create(state: TaskState, draft: TaskDraft, id: String): TaskState {
        val config = draft.configuration()
        val task = Task(id, 0, config, optimizeSchedule(config, today))
        return state.commit(TaskPreview(task, today), today)
    }
}
