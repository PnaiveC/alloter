package dev.alloter.app

import java.time.LocalDate

internal data class TaskPreview(val task: Task, val generatedOn: LocalDate, val replaceRevision: Long? = null)

internal data class TaskState(
    val drafts: Map<Mode, TaskDraft> = emptyMap(),
    val tasks: List<Task> = emptyList(),
    val selected: Map<Mode, String> = emptyMap(),
    val migrationWarning: Boolean = false
) {
    fun task(id: String): Task = tasks.firstOrNull { it.id == id } ?: error("任务已删除")
    fun active(mode: Mode): Task? = tasks.firstOrNull { it.id == selected[mode] && it.config.mode == mode }
        ?: tasks.firstOrNull { it.config.mode == mode }

    fun select(id: String): TaskState = copy(selected = selected + (task(id).config.mode to id))

    fun delete(id: String, revision: Long): TaskState {
        current(id, revision)
        return copy(tasks = tasks.filterNot { it.id == id }, selected = selected.filterValues { it != id })
    }

    fun commit(preview: TaskPreview, today: LocalDate): TaskState {
        require(preview.generatedOn == today) { "日期已变化，请重新生成" }
        val next = preview.task
        val previous = preview.replaceRevision?.let { current(next.id, it) }
        if (previous == null) {
            require(tasks.none { it.id == next.id }) { "该任务已保存" }
            require(!next.config.imported && next.config.start != null) { "新任务的配置无效" }
            validateFullAllocation(next.config, today, next.schedule)?.let { error(it) }
        } else {
            check(previous.config == next.config) { "已保存的任务配置发生变化" }
        }
        validateSchedule(next.config, next.schedule, today, previous?.locked(today).orEmpty())?.let { error(it) }
        return replace(next.copy(revision = (previous?.revision ?: 0) + 1)).select(next.id)
    }

    fun bindDate(id: String, revision: Long, start: LocalDate): TaskState {
        val previous = current(id, revision)
        require(previous.config.imported && previous.config.start == null) { "该方案已绑定活动日期" }
        return replace(previous.copy(revision = revision + 1, config = previous.config.copy(start = start)))
    }

    fun changeIssue(id: String, revision: Long, portion: Portion, issued: Boolean, today: LocalDate): TaskState {
        val next = current(id, revision).changeIssue(portion, issued, today)
        validateSchedule(next.config, next.schedule)?.let { error(it) }
        return replace(next.copy(revision = revision + 1))
    }

    fun completeIssue(id: String, revision: Long, slot: Int, itemId: Long, today: LocalDate): TaskState {
        val previous = current(id, revision)
        val next = previous.completeIssue(slot, itemId, today)
        validateSchedule(next.config, next.schedule)?.let { error(it) }
        return if (previous == next) this else replace(next.copy(revision = revision + 1))
    }

    private fun current(id: String, revision: Long): Task = task(id).also {
        require(it.revision == revision) { "任务已有更新，请刷新后重试" }
    }

    private fun replace(task: Task): TaskState = copy(
        tasks = if (tasks.none { it.id == task.id }) listOf(task) + tasks else tasks.map {
            if (it.id == task.id) task else it
        }
    )

    companion object {
        fun migrate(draft: Draft?, plan: Plan?, today: LocalDate, warning: Boolean): TaskState {
            val newDrafts = if (draft == null) emptyMap() else mapOf(Mode.DAILY to TaskDraft(
                Mode.DAILY, Mode.DAILY.defaultStart(today),
                draft.items.mapIndexed { index, name -> ItemInput(index + 1L, name) }, draft.players
            ))
            val state = TaskState(drafts = newDrafts, migrationWarning = warning)
            if (plan == null) return state
            val config = TaskConfig(
                Mode.DAILY, null, plan.items.mapIndexed { index, name -> Item(index + 1L, name, 1) },
                plan.players.map { Participant(it.id, it.name, it.quota.toLong()) }, Strategy.BALANCED,
                imported = true
            )
            val records = plan.players.flatMap { player ->
                player.days.flatMapIndexed { slot, mask ->
                    config.items.mapIndexedNotNull { index, item ->
                        if (mask and (1 shl index) != 0) Distribution(Portion(slot, item.id, player.id)) else null
                    }
                }
            }
            val schedule = Schedule(records)
            validateSchedule(config, schedule)?.let { error(it) }
            return state.replace(Task("legacy-plan", 1, config, schedule)).select("legacy-plan")
        }
    }
}
