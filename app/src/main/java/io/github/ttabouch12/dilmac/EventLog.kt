package io.github.ttabouch12.dilmac

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app's diagnostic log: every decision the engine makes (speech found, ignored as far away,
 * which engine answered and how fast, fallbacks, errors). Kept in memory for the log screen and
 * in a file (last ~2 MB) so a session can be shared and diagnosed later.
 */
object EventLog {
    private const val MAX_LINES = 1500
    private const val MAX_FILE = 1_000_000L
    private val lines = ArrayDeque<String>()
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var file: File? = null
    private val _changes = MutableStateFlow(0)
    /** Bumps on every new line, so screens can refresh. */
    val changes: StateFlow<Int> = _changes

    fun init(ctx: Context) {
        if (file == null) file = File(ctx.filesDir, "dilmac.log")
    }

    @Synchronized
    fun log(tag: String, message: String) {
        val line = "${clock.format(Date())} [$tag] $message"
        Log.d("Dilmac", line)
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
        file?.let { f ->
            try {
                if (f.length() > MAX_FILE) f.renameTo(File(f.parentFile, "dilmac.old.log"))
                f.appendText(line + "\n")
            } catch (e: Exception) { /* logging must never break the app */ }
        }
        _changes.value++
    }

    @Synchronized
    fun recent(): List<String> = lines.toList()

    /** Everything on disk (previous file first), for sharing. */
    @Synchronized
    fun fullText(): String {
        val f = file ?: return lines.joinToString("\n")
        val old = File(f.parentFile, "dilmac.old.log")
        return (if (old.exists()) old.readText() else "") + (if (f.exists()) f.readText() else "")
    }

    @Synchronized
    fun clear() {
        lines.clear()
        file?.delete()
        file?.let { File(it.parentFile, "dilmac.old.log").delete() }
        _changes.value++
    }
}
