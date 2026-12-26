package dev.alloter.app

import android.content.Context
import java.io.File
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

internal class TaskFiles(context: Context) {
    private val file = File(context.filesDir, "tasks.json")
    private val legacy = AllocationFiles(context)

    fun read(): TaskState = synchronized(lock) { load() }

    fun update(change: (TaskState) -> TaskState): TaskState = synchronized(lock) {
        val state = load()
        val next = change(state)
        if (next != state) writeAtomically(file, next.encode())
        next
    }

    private fun load(): TaskState {
        if (file.exists()) return JSONObject(file.readText(Charsets.UTF_8)).decodeState()
        val draft = runCatching { legacy.readDraft() }
        val plan = runCatching { legacy.readPlan() }
        val state = TaskState.migrate(
            draft.getOrNull(), plan.getOrNull(), LocalDate.now(), draft.isFailure || plan.isFailure
        )
        writeAtomically(file, state.encode())
        return state
    }

    companion object {
        private val lock = Any()
    }
}

private fun TaskState.encode() = JSONObject()
    .put("version", 1)
    .put("migrationWarning", migrationWarning)
    .put("drafts", JSONArray(drafts.values.map { it.encode() }))
    .put("tasks", JSONArray(tasks.map { it.encode() }))
    .put("selected", JSONObject(selected.mapKeys { it.key.name }))

private fun JSONObject.decodeState(): TaskState {
    require(getInt("version") == 1) { "无法读取当前任务数据版本" }
    val tasks = getJSONArray("tasks").rows().map { it.decodeTask() }
    require(tasks.distinctBy { it.id }.size == tasks.size)
    val selected = getJSONObject("selected")
    return TaskState(
        getJSONArray("drafts").rows().map { it.decodeDraft() }.associateBy { it.mode },
        tasks, Mode.entries.filter { selected.has(it.name) }.associateWith { selected.getString(it.name) },
        optBoolean("migrationWarning")
    )
}

private fun TaskDraft.encode() = JSONObject()
    .put("mode", mode.name).put("start", start.toString()).put("strategy", strategy.name)
    .put("items", JSONArray(items.map { named(it.id, it.name).put("weight", it.weight) }))
    .put("players", JSONArray(players.map { named(it.id, it.name).put("target", it.quota).put("score", it.score) }))
    .put("byScore", byScore)

private fun JSONObject.decodeDraft() = TaskDraft(
    Mode.valueOf(getString("mode")), LocalDate.parse(getString("start")),
    getJSONArray("items").rows().map { ItemInput(it.getLong("id"), it.getString("name"), it.getString("weight")) },
    getJSONArray("players").rows().map { PlayerInput(it.getLong("id"), it.getString("name"), it.getString("target"), it.optString("score", "1")) },
    Strategy.valueOf(getString("strategy")), optBoolean("byScore")
)

private fun Task.encode() = JSONObject()
    .put("id", id).put("revision", revision)
    .put("mode", config.mode.name).put("start", config.start?.toString() ?: JSONObject.NULL)
    .put("strategy", config.strategy.name).put("imported", config.imported)
    .put("items", JSONArray(config.items.map { named(it.id, it.name).put("weight", it.weight) }))
    .put("players", JSONArray(config.players.map { named(it.id, it.name).put("target", it.target) }))
    .put("source", config.source?.encode())
    .put("budgetReached", schedule.budgetReached)
    .put("targetsAdapted", schedule.targetsAdapted)
    .put("records", JSONArray(schedule.records.map {
        JSONObject().put("slot", it.portion.slot).put("itemId", it.portion.itemId)
            .put("playerId", it.portion.playerId).put("issuedOn", it.issuedOn?.toString() ?: JSONObject.NULL)
    }))

private fun JSONObject.decodeTask(): Task {
    val config = TaskConfig(
        Mode.valueOf(getString("mode")), dateOrNull("start"),
        getJSONArray("items").rows().map { Item(it.getLong("id"), it.getString("name"), it.getInt("weight")) },
        getJSONArray("players").rows().map { Participant(it.getLong("id"), it.getString("name"), it.getLong("target")) },
        Strategy.valueOf(getString("strategy")), getBoolean("imported"), optJSONObject("source")?.decodeDraft()
    )
    val schedule = Schedule(getJSONArray("records").rows().map {
        Distribution(Portion(it.getInt("slot"), it.getLong("itemId"), it.getLong("playerId")), it.dateOrNull("issuedOn"))
    }, getBoolean("budgetReached"), optBoolean("targetsAdapted"))
    validateSchedule(config, schedule)?.let { error(it) }
    return Task(getString("id"), getLong("revision"), config, schedule)
}

private fun JSONObject.dateOrNull(key: String): LocalDate? =
    if (isNull(key)) null else LocalDate.parse(getString(key))

private fun JSONArray.rows(): List<JSONObject> = List(length()) { getJSONObject(it) }

private fun named(id: Long, name: String): JSONObject = JSONObject().put("id", id).put("name", name)
