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
 *   x64libs/             - x86_64 glibc runtime (LGPL-2.1+, from Ubuntu 24.04),
 *                          FreeType with its dependencies (fonts), and the X11
 *                          libraries Wine's winex11.drv needs (display), all
 *                          unmodified from Ubuntu 24.04
 */
object Wine {
    const val MIN_API = Box64.MIN_API
    private const val TEST_ASSET = "hello-dyn.x86_64"
    private const val LIBS_ASSET_DIR = "x64libs"
    // FreeType and the libraries it needs. Wine's win32u.so and dwrite.so load
    // libfreetype.so.6 for fonts. D-Bus and the resolver stay out: Wine only uses
    // them on demand (mountmgr, winebth, dnsapi), and the glibc libresolv.so.2
    // and libgpg-error.so.0 (through libdbus -> libsystemd -> libgcrypt) need
    // glibc-private or gettext symbols that Box64's wrapped Android libc does
    // not export (build 108 Play log).
    private val FREETYPE_LIBS = listOf(
        "libfreetype.so.6", "libpng16.so.16", "libz.so.1", "libbz2.so.1.0",
        "libbz2.so.1", "libbrotlidec.so.1", "libbrotlicommon.so.1",
        // Fontconfig and Expat: win32u.so asks for libfontconfig.so.1 while
        // loading fonts. libfontconfig needs libexpat.so.1 and libfreetype.
        "libfontconfig.so.1", "libexpat.so.1",
    )
    // X11 libraries for Wine's X11 driver (winex11.so loads libX11.so.6 and
    // libXext.so.6; libX11 needs libxcb.so.1, and libxcb needs libXau.so.6 and
    // libXdmcp.so.6, which needs libbsd.so.0 -> libmd.so.0). Display needs an
    // X11 server in the app and DISPLAY set; see the changelog Roadmap.
    private val X11_LIBS = listOf(
        "libX11.so.6", "libXext.so.6", "libxcb.so.1", "libXau.so.6",
        "libXdmcp.so.6", "libbsd.so.0", "libmd.so.0",
    )
    // Kryodeck's own x86_64 helper library (source android/x64compat/). Box64's
    // wrapped Android libc has no dcgettext, random_r or initstate_r, which
    // libfontconfig.so.1 needs; BOX64_LD_PRELOAD loads this into every run.
    private const val COMPAT_LIB = "libkryo-glibc-compat.so"
    private val COMPAT_LIBS = listOf(COMPAT_LIB)
    private val LIBS = listOf(
        "ld-linux-x86-64.so.2", "libc.so.6", "libm.so.6", "libdl.so.2",
        "libpthread.so.0", "librt.so.1", "libgcc_s.so.1",
    ) + FREETYPE_LIBS + X11_LIBS + COMPAT_LIBS

    // Box64 has native (Android) wrappers for some of these names, but Android has no
    // such libraries. These names make Box64 use the x86_64 copies in libDir instead.
    private val EMULATED_LIBS = FREETYPE_LIBS + X11_LIBS

    // Bump when the x64libs set changes, so the phone removes old files and copies the new set.
    private const val X64_REV = "7"
    private const val OK_MARK = "KRYODECK GLIBC TEST OK"

    /** Runtime folder for the x86_64 Linux layer: filesDir/kryoto/runtime/x64. */
    fun rootDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto"), "runtime/x64")
    fun libDir(ctx: Context): File = File(rootDir(ctx), "lib")

    private fun x64RevFile(ctx: Context): File = File(libDir(ctx), ".kryodeck-x64-rev")

    /** Copies the x86_64 Linux libraries out of the APK if they are not there yet. */
    private fun ensureX64Libs(ctx: Context) {
        val libs = libDir(ctx)
        libs.mkdirs()
        val rev = x64RevFile(ctx)
        val current = rev.isFile && rev.readText().trim() == X64_REV
        if (!current) {
            // New set: drop old libraries so removed or changed files do not stay.
            libs.listFiles()?.forEach { if (it.isFile && it.name.contains(".so")) it.delete() }
        }
        for (name in LIBS) {
            val dst = File(libs, name)
            if (!dst.isFile || dst.length() == 0L) {
                ctx.assets.open("$LIBS_ASSET_DIR/$name").use { input -> dst.outputStream().use { input.copyTo(it) } }
            }
            dst.setReadable(true, false)
            dst.setExecutable(true, false)
        }
        if (!current) rev.writeText(X64_REV)
    }

    /** Copies the test program and the x86_64 glibc libraries out of the APK. */
    private fun unpack(ctx: Context): File? {
        val root = rootDir(ctx)
        root.mkdirs()
        val exe = File(root, "hello-dyn.x86_64")
        ctx.assets.open(TEST_ASSET).use { input -> exe.outputStream().use { input.copyTo(it) } }
        exe.setReadable(true, false)
        exe.setExecutable(true, false)
        ensureX64Libs(ctx)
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
                killStaleWine()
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
    private const val WINE_REV = "3"

    /** Where Wine lives: filesDir/kryoto/runtime/wine (same place KryotoPlayer expects). */
    fun wineDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto/runtime"), "wine")

    /** KryotoPlayer's container prefix for the default container "Kryodeck". */
    fun prefixDir(ctx: Context): File = File(File(ctx.filesDir, "kryoto/containers/Kryodeck"), "prefix")

    private fun revFile(ctx: Context): File = File(wineDir(ctx), ".kryodeck-wine-rev")

    fun isWineReady(ctx: Context): Boolean =
        File(wineDir(ctx), "bin/wine").isFile &&
            revFile(ctx).let { it.isFile && it.readText().trim() == WINE_REV }

    /**
     * Makes Frost ready to start a Windows program: unpacks SNOW (Wine) and the
     * x86_64 glibc libraries if they are not there yet. Returns null on success,
     * or a short error message.
     */
    suspend fun prepareSnow(ctx: Context): String? = withContext(Dispatchers.IO) {
        try {
            rootDir(ctx).mkdirs()
            ensureX64Libs(ctx)
            if (!isWineReady(ctx)) extractWine(ctx)
            if (File(wineDir(ctx), "bin/wine").isFile) null
            else "SNOW (Wine) did not unpack: ${File(wineDir(ctx), "bin/wine").path} is missing."
        } catch (e: Exception) {
            "Could not unpack SNOW: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    @Synchronized
    private fun extractWine(ctx: Context) {
        val dir = wineDir(ctx)
        dir.mkdirs()
        val root = dir.canonicalFile
        ZipInputStream(ctx.assets.open(WINE_ASSET).buffered()).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                val name = e.name
                // The zip stores symlinks as small text files. Keep every path inside dir.
                val out = File(dir, name).canonicalFile
                if (out != root && !out.path.startsWith(root.path + File.separator)) {
                    e = zip.nextEntry
                    continue
                }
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
    private const val DEBUG_MAX_CHARS = 6000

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

    /** Kills wine/wineserver processes left from an earlier run (same app only). */
    fun killStaleWine() {
        val myPid = android.os.Process.myPid()
        val proc = File("/proc")
        proc.listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            if (pid == myPid || pid <= 1) return@forEach
            val cmd = try {
                File(dir, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ')
            } catch (_: Exception) { return@forEach }
            // Only this app's SNOW folder: wine, wineserver and their children all run from there.
            if (cmd.contains("/kryoto/runtime/wine/")) {
                try { android.system.Os.kill(pid, android.system.OsConstants.SIGKILL) } catch (_: Exception) {}
            }
        }
    }

    private class SnowRun(val exit: Int, val ok: Boolean, val timedOut: Boolean, val crashed: Boolean, val text: String)

    /** The environment for running a Windows program in SNOW: Box64 path, Wine DLL path, prefix. */
    fun snowEnv(ctx: Context, debug: Boolean): Map<String, String> {
        val home = rootDir(ctx)
        val prefix = prefixDir(ctx)
        val env = HashMap(System.getenv())
        env["HOME"] = home.absolutePath
        env["TMPDIR"] = home.absolutePath
        env["WINEPREFIX"] = prefix.absolutePath
        env["WINEDEBUG"] = if (debug) "err+fixme+server+process+module" else "-all"
        env["WINEDLLOVERRIDES"] = "winemenubuilder.exe=d;mscoree,mshtml="
        // Frost's small X11 server (X11Server), display ":0" over TCP on loopback.
        env["DISPLAY"] = X11Server.DISPLAY
        env["BOX64_LOG"] = if (debug) "1" else "0"
        env["BOX64_NOBANNER"] = "1"
        if (debug) {
            // Ask Box64 to print details if a native signal (for example SIGSEGV) happens.
            env["BOX64_SHOWBT"] = "1"
            env["BOX64_SHOWSEGV"] = "1"
        }
        // Wine lives in <wine>/lib/wine/{x86_64-unix,x86_64-windows}.
        env["WINEDLLPATH"] = File(wineDir(ctx), "lib/wine").absolutePath
        // Box64 has no wrapped libgcc_s, but Wine's ntdll.so needs
        // libgcc_s.so.1. Box64 takes the x86_64 one from our x64 lib
        // folder, so it must be in BOX64_LD_LIBRARY_PATH.
        env["BOX64_LD_LIBRARY_PATH"] = libDir(ctx).absolutePath
        // FreeType and X11 with their deps are x86_64 libraries from our x64 lib
        // folder, not Android libraries. Box64 emulates them.
        env["BOX64_EMULATED_LIBS"] = EMULATED_LIBS.joinToString(":")
        // Our helper symbols for libfontconfig (Box64's Android libc lacks them).
        env["BOX64_LD_PRELOAD"] = File(libDir(ctx), COMPAT_LIB).absolutePath
        return env
    }

    private fun runSnowOnce(
        lib: File,
        wine: File,
        exe: File,
        prefix: File,
        home: File,
        env: Map<String, String>,
        timeoutSec: Long,
        maxChars: Int,
        stopOnSignal: Boolean = false,
    ): SnowRun {
        killStaleWine()
        val pb = ProcessBuilder(lib.absolutePath, wine.absolutePath, exe.absolutePath)
        pb.directory(prefix)
        pb.redirectErrorStream(true)
        pb.environment().putAll(env)
        val p = pb.start()
        val out = StringBuilder()
        val okSeen = java.util.concurrent.atomic.AtomicBoolean(false)
        val crashed = java.util.concurrent.atomic.AtomicBoolean(false)
        val reader = Thread {
            try {
                p.inputStream.bufferedReader().use { r ->
                    var line = r.readLine()
                    while (line != null) {
                        if (line.contains(SNOW_OK_MARK)) okSeen.set(true)
                        if (stopOnSignal && line.contains("Signal 11") && crashed.compareAndSet(false, true)) {
                            p.destroyForcibly()
                        }
                        if (out.length < maxChars) out.append(line).append('\n')
                        line = r.readLine()
                    }
                }
            } catch (_: Exception) {}
        }
        reader.start()
        val done = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!done) {
            p.destroyForcibly()
            try { p.waitFor(5, TimeUnit.SECONDS) } catch (_: Exception) {}
            killStaleWine()
        }
        reader.join(2000)
        val text = out.toString().trim()
        val exit = if (done) p.exitValue() else -1
        val ok = done && !crashed.get() && exit == 0 && (okSeen.get() || text.contains(SNOW_OK_MARK))
        return SnowRun(exit, ok, !done, crashed.get(), text)
    }

    // Debug-only probe: call sites in wineserver's req_init_first_thread.
    // In snow-wine.zip, file offsets equal virtual addresses for the .text segment.
    private val PROBE_CALLS = listOf(
        "skip sched_getaffinity" to 0x6c0a0,
        "skip sched_setaffinity" to 0x6c270,
        "skip set_thread_base_priority" to 0x6c149,
    )

    /**
     * Debug-only: patches the extracted wineserver to skip one call at a time
     * in req_init_first_thread, and runs the SNOW test with each patched server.
     * Restores the clean wineserver before it returns.
     */
    private fun runWineserverProbes(ctx: Context, lib: File, exe: File, prefix: File): String {
        val home = rootDir(ctx)
        val server = File(wineDir(ctx), "bin/wineserver")
        if (!server.isFile) return "--- wineserver probe: wineserver is missing ---"
        val clean = File(server.parentFile, ".wineserver-clean")
        try {
            val current = server.readBytes()
            if (!clean.isFile || !clean.readBytes().contentEquals(current)) clean.writeBytes(current)
        } catch (e: Exception) {
            return "--- wineserver probe: could not keep a clean copy: ${e.message ?: e.javaClass.simpleName} ---"
        }
        val env = snowEnv(ctx, debug = true)
        val wine = File(wineDir(ctx), "bin/wine")
        val lines = ArrayList<String>()
        lines.add("--- wineserver probe: skip one call at a time ---")
        try {
            for ((name, offset) in PROBE_CALLS) {
                try {
                    clean.copyTo(server, overwrite = true)
                    server.setReadable(true, false)
                    server.setExecutable(true, false)
                    val bytes = clean.readBytes()
                    if (offset + 5 > bytes.size || bytes[offset] != 0xE8.toByte()) {
                        lines.add("$name: not patched (no call opcode at 0x${offset.toString(16)})")
                        continue
                    }
                    // 31 c0 = xor eax,eax (report success), then 3 NOPs: skip the 5-byte call.
                    bytes[offset] = 0x31
                    bytes[offset + 1] = 0xC0.toByte()
                    bytes[offset + 2] = 0x90.toByte()
                    bytes[offset + 3] = 0x90.toByte()
                    bytes[offset + 4] = 0x90.toByte()
                    server.writeBytes(bytes)
                    val r = runSnowOnce(lib, wine, exe, prefix, home, env, 180, 30000, stopOnSignal = true)
                    val firstCrash = r.text.lines().firstOrNull { it.contains("Signal 11") }?.trim()?.take(160)
                    val lastWine = r.text.lines().map { it.trim() }
                        .lastOrNull { it.isNotEmpty() && !it.startsWith("[BOX64]") && !it.startsWith("[") && !it.startsWith("EmulatedBT") && !it.startsWith("RAX=") && !it.startsWith("RBP=") && !it.startsWith("R10=") && !it.startsWith("R15=") && !it.startsWith("b CS=") && !it.startsWith("ES=") && !it.startsWith("b ") }
                    val state = when {
                        r.timedOut -> "timed out"
                        r.crashed -> "SIGSEGV"
                        else -> "exit ${r.exit}"
                    }
                    var line = "$name: $state, ok=${r.ok}"
                    if (firstCrash != null) line += "\n  first: $firstCrash"
                    if (!r.crashed && lastWine != null) line += "\n  last: ${lastWine.take(160)}"
                    lines.add(line)
                } catch (e: Exception) {
                    lines.add("$name: error: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        } finally {
            try {
                clean.copyTo(server, overwrite = true)
                server.setReadable(true, false)
                server.setExecutable(true, false)
            } catch (_: Exception) {}
        }
        lines.add("--- end wineserver probe ---")
        return lines.joinToString("\n")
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
            ensureX64Libs(ctx)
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
        // Start the Frost X11 server for the test and show its trace in the result,
        // so we can see if Wine's X11 driver connects to it.
        val x11Trace = java.util.Collections.synchronizedList(ArrayList<String>())
        X11Server.trace = { line -> x11Trace.add(line) }
        val wasRunning = X11Server.running
        if (!wasRunning) {
            X11Server.start(1280, 720)?.let { e ->
                x11Trace.add("X11: server did not start: $e")
            }
        }
        fun x11Section(): String {
            val lines = synchronized(x11Trace) { x11Trace.toList() }
            return "--- X11 server trace (${lines.size} lines) ---\n" +
                (if (lines.isEmpty()) "(no X11 trace)" else lines.joinToString("\n"))
        }
        try {
            // Debug log: run the wineserver call-skip probes first, then the normal run.
            val probe = if (debug) runWineserverProbes(ctx, lib, exe, prefix) + "\n" else ""
            val r = runSnowOnce(lib, wine, exe, prefix, home, snowEnv(ctx, debug), 300, 400000)
            val pageSize = try { android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) } catch (_: Exception) { 0L }
            if (r.timedOut) {
                return@withContext "FAILED: SNOW test timed out after 300 seconds (first start makes the Windows prefix).\n" +
                    probe + snowShowLines(r.text, debug) + "\n" + x11Section()
            }
            val header = when {
                r.ok -> "OK: SNOW runs a Windows program\npage size: $pageSize\nexit ${r.exit}"
                debug -> "FAILED: SNOW test exited with ${r.exit} (page size: $pageSize)"
                else -> "FAILED: SNOW test exited with ${r.exit} (page size: $pageSize)\n" +
                    "Debug log is off. Turn it on below Test SNOW for full logs."
            }
            val body = if (debug) probe + "--- normal run (unpatched wineserver) ---\n" + snowShowLines(r.text, debug)
                else snowShowLines(r.text, debug)
            "$header\n$body\n" + x11Section()
        } catch (e: Exception) {
            "Could not start SNOW: ${e.message ?: e.javaClass.simpleName}\n" + x11Section()
        } finally {
            X11Server.trace = null
            if (!wasRunning) X11Server.stop()
        }
    }
}
