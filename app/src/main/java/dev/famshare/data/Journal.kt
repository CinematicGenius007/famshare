package dev.famshare.data

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the app did and what failed, for finding out why something did not arrive. Kept on the
 * phone and written to logcat. Never pass message text, codes, sender names, keys or tokens.
 */
object Journal {
    private const val TAG = "famshare"
    private const val KEEP = 300
    private var file: File? = null

    fun init(context: Context) {
        file = File(context.filesDir, "journal.txt")
    }

    fun info(event: String) {
        Log.i(TAG, event)
        append(event)
    }

    fun error(event: String, cause: Throwable) {
        // Other exceptions can quote the data they failed on, so only their type is recorded.
        val detail = if (cause is java.io.IOException) ": ${cause.message}" else ""
        val line = "$event failed (${cause.javaClass.simpleName}$detail)"
        Log.w(TAG, line)
        append(line)
    }

    /** Newest first. */
    @Synchronized
    fun lines(): List<String> = file?.takeIf(File::exists)?.readLines()?.asReversed().orEmpty()

    @Synchronized
    private fun append(line: String) {
        val target = file ?: return
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        runCatching {
            target.appendText("$time $line\n")
            if (target.length() > 40_000) target.writeText(target.readLines().takeLast(KEEP).joinToString("\n", postfix = "\n"))
        }
    }
}
