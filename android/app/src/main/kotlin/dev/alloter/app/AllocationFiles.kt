package dev.alloter.app

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

private const val DRAFT_FILE = "draft.json"
private const val PLAN_FILE = "plan.json"
internal const val OVERLAY_PREFS = "overlay"

internal class AllocationFiles(context: Context) {
    private val dir = context.filesDir

    fun readDraft(): Draft? = read(DRAFT_FILE)?.let { json ->
        val players = json.getJSONArray("players").objects().map {
            PlayerInput(it.integer("id"), it.get("name") as String, it.get("quota") as String)
        }
        val items = json.items()
        require(items.size == ITEM_COUNT && players.map { it.id }.toSet().size == players.size)
        Draft(items, players)
    }

    fun readPlan(): Plan? = read(PLAN_FILE)?.let { json ->
        val plan = Plan(json.items(), json.getJSONArray("players").objects().map { row ->
            val days = row.getJSONArray("days")
            Allocation(
                row.integer("id"),
                row.get("name") as String,
                row.integer("quota").toIntExact(),
                List(days.length()) { integerValue(days.get(it)).toIntExact() }
            )
        })
        validatePlan(plan)?.let { error(it) }
        plan
    }

    fun writeDraft(draft: Draft) = write(
        DRAFT_FILE,
        data(draft.items, draft.players.map {
            player(it.id, it.name).put("quota", it.quota)
        })
    )

    fun writePlan(plan: Plan) {
        validatePlan(plan)?.let { error(it) }
        val players = plan.players.map {
            player(it.id, it.name).put("quota", it.quota).put("days", JSONArray(it.days))
        }
        write(PLAN_FILE, data(plan.items, players))
    }

    private fun read(name: String): JSONObject? =
        File(dir, name).takeIf { it.exists() }?.readText(Charsets.UTF_8)?.let(::JSONObject)

    private fun write(name: String, json: JSONObject) = writeAtomically(File(dir, name), json)
}

internal fun writeAtomically(file: File, json: JSONObject) {
    val temporary = File.createTempFile(file.name, ".new", file.parentFile)
    try {
        FileOutputStream(temporary).use { output ->
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        Files.move(
            temporary.toPath(), file.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
        )
    } finally {
        temporary.delete()
    }
}

private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

private fun JSONObject.items(): List<String> = getJSONArray("items").let { items ->
    List(items.length()) { items.get(it) as String }
}

private fun JSONObject.integer(key: String): Long = integerValue(get(key))

private fun integerValue(value: Any): Long = when (value) {
    is Int -> value.toLong()
    is Long -> value
    else -> error("需要整数")
}

private fun Long.toIntExact(): Int = Math.toIntExact(this)

private fun data(items: List<String>, players: List<JSONObject>): JSONObject =
    JSONObject().put("items", JSONArray(items)).put("players", JSONArray(players))

private fun player(id: Long, name: String): JSONObject = JSONObject().put("id", id).put("name", name)
