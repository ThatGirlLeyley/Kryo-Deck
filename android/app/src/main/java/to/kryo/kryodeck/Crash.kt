package to.kryo.kryodeck

import android.content.Context
import java.io.File
import java.util.Date

/**
 * Small crash capture: the last uncaught error goes to kryoto/crash.txt and
 * shows in the Play log, so it can be sent without a screenshot.
 */
object Crash {
    private const val MAX_CHARS = 12000
    private val lock = Any()

    @Volatile
    private var app: Context? = null

    /** Last crash text in memory (the same text as the file). */
    @Volatile
    var text: String = ""
        private set

    fun file(ctx: Context): File = File(File(ctx.filesDir, "kryoto"), "crash.txt")

    /** Installs the crash handler. Call once, at app start. Keeps the system handler too. */
    fun install(ctx: Context) {
        val c = ctx.applicationContext ?: ctx
        if (app == null) {
            app = c
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, e ->
                try { record("uncaught on thread ${thread.name}", e) } catch (_: Throwable) {}
                // Still let Android end the app the normal way.
                prev?.uncaughtException(thread, e)
            }
        }
        // Load an old crash file, so the Play log can show it after a restart.
        try {
            val f = file(c)
            if (f.isFile) text = f.readText()
        } catch (_: Throwable) {}
    }

    /** Saves one error into the crash file and memory, keeping the last 12000 characters. */
    fun record(where: String, e: Throwable) {
        val c = app ?: return
        val sb = StringBuilder()
        sb.append("=== Kryodeck crash, ${BuildConfig.DRIVER_CODENAME} build ${BuildConfig.BUILD_NUMBER} ===\n")
        sb.append("Time: ${Date()}\n")
        sb.append("Where: $where\n\n")
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 8) {
            sb.append("${t.javaClass.name}: ${t.message}\n")
            t = t.cause
            depth++
        }
        sb.append("\n")
        try { sb.append(e.stackTraceToString()) } catch (_: Throwable) {}
        val block = sb.toString().take(MAX_CHARS)
        synchronized(lock) {
            val merged = if (text.isBlank()) block else text + "\n" + block
            val kept = if (merged.length > MAX_CHARS) merged.substring(merged.length - MAX_CHARS) else merged
            text = kept
            try {
                val f = file(c)
                f.parentFile?.mkdirs()
                f.writeText(kept)
            } catch (_: Throwable) {}
        }
    }

    /** Crash text from memory or the file, or "" if there is none. */
    fun read(ctx: Context): String {
        if (text.isNotBlank()) return text
        return try {
            val f = file(ctx)
            if (f.isFile) f.readText() else ""
        } catch (_: Throwable) { "" }
    }
}
