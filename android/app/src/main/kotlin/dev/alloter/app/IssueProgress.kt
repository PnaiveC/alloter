package dev.alloter.app

internal data class IssueProgress(val issued: Int, val total: Int) {
    val complete get() = total > 0 && issued == total
}

internal fun List<Distribution>.issueProgress() = IssueProgress(count { it.issuedOn != null }, size)

internal fun Task.nextPending(slot: Int, after: Int): Int? {
    val items = config.items
    for (step in 1..items.size) {
        val index = (after + step) % items.size
        if (schedule.recipients(slot, items[index].id).any { it.issuedOn == null }) return index
    }
    return null
}

internal data class IssueUndo(val before: Task, val slot: Int, val index: Int) {
    fun matches(task: Task) = task.id == before.id && task.revision == before.revision + 1

    fun applyTo(state: TaskState, today: java.time.LocalDate): TaskState {
        val current = state.task(before.id)
        require(matches(current) && current.config.current(slot, today)) { "任务或日期已变化，无法撤销" }
        val item = before.config.items[index]
        val added = before.schedule.recipients(slot, item.id).filter { it.issuedOn == null }
        require(added.isNotEmpty()) { "没有可撤销的记录" }
        return added.fold(state) { next, record ->
            next.changeIssue(before.id, next.task(before.id).revision, record.portion, false, today)
        }
    }
}
