package dev.alloter.app

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val DRAFT_FILE = "draft.json"
internal const val PLAN_FILE = "plan.json"
internal const val OVERLAY_PREFS = "overlay"

internal class AllocationFiles(context: Context) {
    private val dir = context.filesDir

    fun hasPlan(): Boolean = File(dir, PLAN_FILE).isFile

    fun read(name: String): String? =
        File(dir, name).takeIf { it.exists() }?.readText(Charsets.UTF_8)

    fun write(name: String, json: String) {
        val file = File(dir, name)
        val temporary = File.createTempFile(name, ".new", dir)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(json.toByteArray(Charsets.UTF_8))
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
}
