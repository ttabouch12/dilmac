package io.github.ttabouch12.dilmac

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saved conversations: one JSON-lines file per conversation in the app's private storage. */
class TranscriptStore(ctx: Context) {
    data class Entry(val time: Long, val who: String, val original: String, val translation: String, val lang: String)

    private val dir = folder(ctx)
    private var current: File? = null

    /** The next line starts a new file. */
    fun newConversation() {
        current = null
    }

    @Synchronized
    fun append(who: String, original: String, translation: String, lang: String) {
        val f = current ?: File(dir, SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date()) + ".jsonl").also { current = it }
        val line = JSONObject().put("t", System.currentTimeMillis()).put("who", who)
            .put("orig", original).put("tr", translation).put("lang", lang)
        f.appendText(line.toString() + "\n")
    }

    companion object {
        fun folder(ctx: Context) = File(ctx.filesDir, "transcripts").apply { mkdirs() }

        /** Newest first. */
        fun list(ctx: Context): List<File> = folder(ctx).listFiles { f -> f.extension == "jsonl" }.orEmpty()
            .sortedByDescending { it.name }

        fun read(file: File): List<Entry> = file.readLines().mapNotNull { l ->
            runCatching {
                val o = JSONObject(l)
                Entry(o.getLong("t"), o.optString("who"), o.optString("orig"), o.optString("tr"), o.optString("lang"))
            }.getOrNull()
        }

        /** Plain text for sharing: time, who, what they said, and the translation. */
        fun toText(file: File): String {
            val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
            return "Dilmaç conversation ${file.nameWithoutExtension}\n\n" + read(file).joinToString("\n\n") {
                "[${clock.format(Date(it.time))}] ${it.who}: ${it.original}\n  → ${it.translation}"
            }
        }
    }
}
