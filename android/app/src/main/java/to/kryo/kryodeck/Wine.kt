package to.kryo.kryodeck

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Frost runtime work toward SNOW (milestone 2). SNOW = Software Not On Windows,
 * the Frost name for its Wine layer.
 *
 * Wine is a set of dynamic x86_64 Linux programs: they need the x86_64 glibc
 * (ld-linux-x86-64.so.2 and libc.so.6) and its other shared libraries. Before
 * bundling Wine we check that Box64 can run such a dynamic x86_64 program on
 * the phone with an x86_64 glibc that we ship in the APK assets.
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
                env["BOX64_LD_LIBRARY_PATH"] = libDirFile(home).absolutePath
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

    private fun libDirFile(home: File): File = File(home.parentFile, "lib")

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
        // runOnce uses home.parentFile/"lib" for the glibc folder.
        val emulated = runOnce(lib, exe, home, true)
        val wrapped = runOnce(lib, exe, home, false)
        val ok = emulated.contains(OK_MARK)
        val header = if (ok) "OK: x86_64 glibc runs under Box64\n" else "FAILED: x86_64 glibc did not run\n"
        "$header" +
            "--- with shipped x86_64 glibc (SNOW style) ---\n$emulated\n" +
            "--- with phone libc wrapped ---\n$wrapped"
    }
}
