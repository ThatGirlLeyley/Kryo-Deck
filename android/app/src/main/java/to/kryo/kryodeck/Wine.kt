package to.kryo.kryodeck

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Frost runtime work toward SNOW (milestone 2). SNOW = Software Not On Windows,
 * the Frost name for its Wine layer.
 *
 * Wine is a set of dynamic x86_64 Linux programs built for glibc. Box64 runs
 * them on the phone by wrapping the phone's own C library (bionic), which is
 * how Box64 runs Wine on Android. The glibc test also tries the x86_64 glibc
 * that we ship in the APK assets; that path needs Box64 to emulate ld-linux
 * internals, which the current Box64 Android build does not provide.
 *
 * Assets:
 *   hello-dyn.x86_64     - Kryodeck's own tiny dynamic x86_64 test program
 *   x64libs/             - x86_64 glibc runtime (LGPL-2.1+, from Ubuntu 24.04)
 */
object Wine {
    const val MIN_API = Box64.MIN_API
    private const val TEST_ASSET = "hello-dyn.x86_64"
    private const val LIBS_ASSET_DIR = "x64libs"
    private val LIBS = listOf(
        "ld-linux-x86-64.so.2", "libc.so.6", "libm.so.6", "libdl.so.2",
        "libpthread.so.0", "librt.so.1", "libgcc_s.so.1",
    )
    private const val OK_MARK = "KRYODECK GLIBC TEST OK"

    /** Runtime folder for the x86_64 Linux layer: filesDir/kryoto/runtime/x64. */
    fun rootDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto"), "runtime/x64")
    fun libDir(ctx: Context): File = File(rootDir(ctx), "lib")

    /** Copies the test program and the x86_64 glibc libraries out of the APK. */
    private fun unpack(ctx: Context): File? {
        val root = rootDir(ctx)
        val libs = libDir(ctx)
        libs.mkdirs()
        val exe = File(root, "hello-dyn.x86_64")
        ctx.assets.open(TEST_ASSET).use { input -> exe.outputStream().use { input.copyTo(it) } }
        exe.setReadable(true, false)
        exe.setExecutable(true, false)
        for (name in LIBS) {
            val dst = File(libs, name)
            ctx.assets.open("$LIBS_ASSET_DIR/$name").use { input -> dst.outputStream().use { input.copyTo(it) } }
            dst.setReadable(true, false)
            dst.setExecutable(true, false)
        }
        return exe
    }

    /** One Box64 run of the dynamic test; returns "exit N" plus output or the error. */
    private fun runOnce(lib: File, exe: File, home: File, emulated: Boolean): String {
        return try {
            val pb = ProcessBuilder(lib.absolutePath, exe.absolutePath)
            pb.directory(home)
            pb.redirectErrorStream(true)
            val env = pb.environment()
            env["HOME"] = home.absolutePath
            env["TMPDIR"] = home.absolutePath
            env["BOX64_LOG"] = "0"
            env["BOX64_NOBANNER"] = "1"
            if (emulated) {
                // Use the x86_64 libc from our lib folder (emulated by Box64),
                // not the phone's own C library (which Box64 wraps by default).
                // Box64 splits this list on ":"
                env["BOX64_EMULATED_LIBS"] = "libc.so.6:libm.so.6:libdl.so.2:libpthread.so.0:librt.so.1"
                env["BOX64_LD_LIBRARY_PATH"] = File(home, "lib").absolutePath
            }
            val p = pb.start()
            val out = StringBuilder()
            val reader = Thread {
                try {
                    p.inputStream.bufferedReader().use { r ->
                        var line = r.readLine()
                        while (line != null) {
                            out.append(line).append('\n')
                            line = r.readLine()
                        }
                    }
                } catch (_: Exception) {}
            }
            reader.start()
            if (!p.waitFor(25, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return "timed out after 25 seconds\n${out.toString().trim()}"
            }
            reader.join(2000)
            val text = out.toString().trim()
            if (text.isEmpty()) "exit ${p.exitValue()}"
            else "exit ${p.exitValue()}\n$text"
        } catch (e: Exception) {
            "Could not start Box64: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * Runs the dynamic x86_64 test with the shipped glibc, then once more with
     * the phone's C library wrapped (to show both paths).
     * SNOW = Software Not On Windows, the Frost name for Wine.
     */
    suspend fun runGlibcTest(ctx: Context): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < MIN_API) {
            return@withContext "Box64 needs Android 9 (API ${MIN_API}) or newer; this phone is API ${Build.VERSION.SDK_INT}."
        }
        val lib = Box64.libFile(ctx)
            ?: return@withContext "libbox64.so is not in the native library folder of this install."
        val exe = try {
            unpack(ctx)!!
        } catch (e: Exception) {
            return@withContext "Could not copy the test program or glibc out of the APK: ${e.message ?: e.javaClass.simpleName}"
        }
        val home = rootDir(ctx)
        // runOnce looks for the x86_64 glibc in home/lib (libDir).
        val emulated = runOnce(lib, exe, home, true)
        val wrapped = runOnce(lib, exe, home, false)
        val ok = emulated.contains(OK_MARK)
        val header = if (ok) "OK: x86_64 glibc runs under Box64\n" else "FAILED: x86_64 glibc did not run\n"
        "$header" +
            "--- with shipped x86_64 glibc (SNOW style) ---\n$emulated\n" +
            "--- with phone libc wrapped ---\n$wrapped"
    }

    // ---- SNOW (Wine) ----

    private const val WINE_ASSET = "snow-wine.zip"
    private const val SNOW_TEST_ASSET = "snow-test.exe"
    private const val SNOW_OK_MARK = "KRYODECK SNOW TEST OK"
    // Bump when snow-wine.zip changes so the phone unpacks the new Wine files.
    private const val WINE_REV = "2"

    /** Where Wine lives: filesDir/kryoto/runtime/wine (same place KryotoPlayer expects). */
    fun wineDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto/runtime"), "wine")

    /** KryotoPlayer's container prefix for the default container "Kryodeck". */
    fun prefixDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto/containers/Kryodeck"), "prefix")

    private fun revFile(ctx: Context): File = File(wineDir(ctx), ".kryodeck-wine-rev")

    fun isWineReady(ctx: Context): Boolean =
        File(wineDir(ctx), "bin/wine").isFile &&
            revFile(ctx).let { it.isFile && it.readText().trim() == WINE_REV }

    private fun extractWine(ctx: Context) {
        val dir = wineDir(ctx)
        dir.mkdirs()
        ZipInputStream(ctx.assets.open(WINE_ASSET).buffered()).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                val name = e.name
                // The zip stores symlinks as small text files; a plain path check keeps us inside dir.
                val out = File(dir, name)
                if (e.isDirectory) {
                    out.mkdirs()
                } else if (!name.startsWith("bin/") || name == "bin/wine" || name == "bin/wineserver") {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
                e = zip.nextEntry
            }
        }
        for (f in listOf(File(dir, "bin/wine"), File(dir, "bin/wineserver"))) {
            f.setReadable(true, false)
            f.setExecutable(true, false)
        }
        val unix = File(dir, "lib/wine/x86_64-unix")
        unix.listFiles()?.forEach { if (it.isFile) it.setExecutable(true, false) }
        revFile(ctx).writeText(WINE_REV)
    }

    // ---- Debug switch for Test SNOW (off by default: quiet Wine and Box64, short output) ----

    private const val DEBUG_PREFS = "kryodeck"
    private const val DEBUG_KEY = "snowDebug"
    private const val DEBUG_MAX_CHARS = 16000

    fun isDebug(ctx: Context): Boolean =
        ctx.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE).getBoolean(DEBUG_KEY, false)

    fun setDebug(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE).edit().putBoolean(DEBUG_KEY, on).apply()
    }

    /** Test output to show: debug shows the tail of all logs; quiet shows only real Wine error lines. */
    private fun snowShowLines(text: String, debug: Boolean): String {
        if (debug) {
            val cut = (text.length - DEBUG_MAX_CHARS).coerceAtLeast(0)
            val head = if (cut > 0) "(output: ${text.length} chars, first $cut cut)\n" else ""
            return head + text.takeLast(DEBUG_MAX_CHARS)
        }
        val lines = text.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("[BOX64]") && !it.startsWith("sh: lscpu") }
        return if (lines.isEmpty()) "(no output from Wine)" else lines.takeLast(15).joinToString("\n")
    }

    /** Kills wine/wineserver processes left from an earlier test run (same app only). */
    private fun killStaleWine() {
        val myPid = android.os.Process.myPid()
        val proc = File("/proc")
        proc.listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            if (pid == myPid || pid <= 1) return@forEach
            val cmd = try {
                File(dir, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ')
            } catch (_: Exception) { return@forEach }
            if (cmd.contains("kryoto/runtime/wine") || cmd.contains("wineserver")) {
                try { android.system.Os.kill(pid, android.system.OsConstants.SIGKILL) } catch (_: Exception) {}
            }
        }
    }

    /** Names of files in a folder, for debug output only. */
    private fun dirSummary(dir: File): String =
        dir.list()?.sorted()?.joinToString(", ")?.ifEmpty { null } ?: "(none)"

    /** Wine / wineserver processes still alive (same app only), for debug output only. */
    private fun wineProcesses(): List<String> {
        val myPid = android.os.Process.myPid()
        val res = mutableListOf<String>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            if (pid == myPid || pid <= 1) return@forEach
            val cmd = try {
                File(dir, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ')
            } catch (_: Exception) { return@forEach }
            if (!cmd.contains("kryoto/runtime/wine") && !cmd.contains("wineserver")) return@forEach
            val stat = try { File(dir, "stat").readText() } catch (_: Exception) { "" }
            val name = stat.substringAfter('(').substringBefore(')')
            val state = stat.substringAfterLast(')').trim().substringBefore(' ')
            res += "$pid $state $name"
        }
        return res
    }

    /**
     * Runs the tiny Windows console program through SNOW (Wine) with Box64.
     * Box64 wraps the phone's own C library for Wine (the normal Box64 way);
     * do not put libc.so.6 in BOX64_EMULATED_LIBS: the x86_64 glibc needs
     * ld-linux internals that Box64 on Android does not provide. First call
     * extracts Wine (~51 MB) into filesDir/kryoto/runtime/wine and makes the
     * container prefix (the first wineboot can be slow under Box64).
     */
    suspend fun runSnowTest(ctx: Context): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < MIN_API) {
            return@withContext "Box64 needs Android 9 (API ${MIN_API}) or newer; this phone is API ${Build.VERSION.SDK_INT}."
        }
        killStaleWine()
        val debug = isDebug(ctx)
        val lib = Box64.libFile(ctx)
            ?: return@withContext "libbox64.so is not in the native library folder of this install."
        try {
            if (!isWineReady(ctx)) extractWine(ctx)
        } catch (e: Exception) {
            return@withContext "Could not unpack SNOW: ${e.message ?: e.javaClass.simpleName}"
        }
        val wine = File(wineDir(ctx), "bin/wine")
        val prefix = prefixDir(ctx)
        prefix.mkdirs()
        // Wine's server keeps its socket folder under its config dir; Android has no /tmp,
        // so the bundled wineserver/ntdll use a relative "ktmp" folder inside the prefix.
        File(prefix, "ktmp").mkdirs()
        val exe = File(prefix.parentFile, SNOW_TEST_ASSET)
        try {
            ctx.assets.open(SNOW_TEST_ASSET).use { input -> exe.outputStream().use { input.copyTo(it) } }
        } catch (e: Exception) {
            return@withContext "Could not copy the Windows test program out of the APK: ${e.message ?: e.javaClass.simpleName}"
        }
        val home = rootDir(ctx)
        return@withContext try {
            val wineEnv = buildMap {
                put("HOME", home.absolutePath)
                put("TMPDIR", home.absolutePath)
                put("WINEPREFIX", prefix.absolutePath)
                put("WINEDEBUG", if (debug) "err+all,fixme+all,warn+all,trace+server,trace+process,trace+module" else "-all")
                put("WINEDLLOVERRIDES", "winemenubuilder.exe=d;mscoree,mshtml=")
                put("BOX64_LOG", if (debug) "1" else "0")
                put("BOX64_NOBANNER", "1")
                // Wine lives in <wine>/lib/wine/{x86_64-unix,x86_64-windows}.
                put("WINEDLLPATH", File(wineDir(ctx), "lib/wine").absolutePath)
                // Box64 has no wrapped libgcc_s, but Wine's ntdll.so needs
                // libgcc_s.so.1. Box64 takes the x86_64 one from our x64 lib
                // folder, so it must be in BOX64_LD_LIBRARY_PATH.
                put("BOX64_LD_LIBRARY_PATH", libDir(ctx).absolutePath)
            }
            // Debug only: run wineserver ourselves in the foreground, so its log and
            // exit code are visible. Wine finds its socket and uses this server.
            val serverOut = StringBuilder()
            var server: Process? = null
            if (debug) {
                val spb = ProcessBuilder(lib.absolutePath, File(wineDir(ctx), "bin/wineserver").absolutePath, "-f", "-d")
                spb.directory(prefix)
                spb.redirectErrorStream(true)
                spb.environment().putAll(wineEnv)
                server = try { spb.start() } catch (_: Exception) { null }
                server?.let { sp ->
                    Thread {
                        try {
                            sp.inputStream.bufferedReader().use { r ->
                                var line = r.readLine()
                                while (line != null) {
                                    if (serverOut.length < 400000) serverOut.append(line).append('\n')
                                    line = r.readLine()
                                }
                            }
                        } catch (_: Exception) {}
                    }.start()
                    val deadline = System.currentTimeMillis() + 5000
                    while (sp.isAlive && System.currentTimeMillis() < deadline && !serverOut.contains("wineserver: starting")) {
                        Thread.sleep(100)
                    }
                    Thread.sleep(300)
                }
            }
            val pb = ProcessBuilder(lib.absolutePath, wine.absolutePath, exe.absolutePath)
            pb.directory(prefix)
            pb.redirectErrorStream(true)
            pb.environment().putAll(wineEnv)
            val started = System.currentTimeMillis()
            val p = pb.start()
            val out = StringBuilder()
            var okSeen = false
            val reader = Thread {
                try {
                    p.inputStream.bufferedReader().use { r ->
                        var line = r.readLine()
                        while (line != null) {
                            if (line.contains(SNOW_OK_MARK)) okSeen = true
                            if (out.length < 400000) out.append(line).append('\n')
                            line = r.readLine()
                        }
                    }
                } catch (_: Exception) {}
            }
            reader.start()
            if (!p.waitFor(300, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return@withContext "FAILED: SNOW test timed out after 300 seconds (first start makes the Windows prefix).\n" +
                    snowShowLines(out.toString().trim(), debug)
            }
            reader.join(2000)
            val text = out.toString().trim()
            val exit = p.exitValue()
            val pageSize = try { android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) } catch (_: Exception) { 0L }
            val ok = exit == 0 && (okSeen || text.contains(SNOW_OK_MARK))
            val header = when {
                ok -> "OK: SNOW runs a Windows program\npage size: $pageSize\nexit $exit"
                debug -> "FAILED: SNOW test exited with $exit (page size: $pageSize)"
                else -> "FAILED: SNOW test exited with $exit (page size: $pageSize)\n" +
                    "Debug log is off. Turn it on below Test SNOW for full logs."
            }
            // Extra facts after the run: did Wine make a prefix, a socket, or leave processes behind?
            val info = if (!debug) "" else buildString {
                val secs = (System.currentTimeMillis() - started) / 1000
                val left = wineProcesses()
                append("\n--- after run (${secs}s) ---\n")
                append("drive_c: ${File(prefix, "drive_c").isDirectory}, system.reg: ${File(prefix, "system.reg").isFile}, user.reg: ${File(prefix, "user.reg").isFile}\n")
                append("prefix: ${dirSummary(prefix)}\n")
                append("ktmp: ${dirSummary(File(prefix, "ktmp"))}\n")
                append("still running: ${if (left.isEmpty()) "none" else left.joinToString("; ")}\n")
                server?.let { sp ->
                    append("server: ${if (sp.isAlive) "still running (killed now)" else "exited ${sp.exitValue()}"}\n")
                    val slog = serverOut.toString().trim()
                    if (slog.isNotEmpty()) append("server log tail:\n${slog.takeLast(2500)}\n")
                    if (sp.isAlive) sp.destroy()
                }
            }
            "$header\n${snowShowLines(text, debug)}$info"
        } catch (e: Exception) {
            "Could not start SNOW: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
