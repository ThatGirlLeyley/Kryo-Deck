package to.kryo.kryodeck

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Box64 (MIT, https://github.com/ptitSeb/box64, commit 14bc474, 18 Dec 2026) runs x86_64 programs
 * on ARM64. It ships inside the APK as lib/arm64-v8a/libbox64.so so Android
 * allows executing it from the native library folder, after extraction
 * (android:extractNativeLibs="true").
 *
 * Milestone 1: run a tiny static x86_64 test program through it.
 */
object Box64 {
    /** Box64 here is built for Android 9 (API 28) and newer. */
    const val MIN_API = 28
    private const val TEST_ASSET = "box64-test.x86_64"
    private const val TEST_NAME = "box64-test.x86_64"

    /** The extracted native library file, or null when it is not in the APK / not extracted. */
    fun libFile(ctx: Context): File? {
        val dir = ctx.applicationInfo.nativeLibraryDir ?: return null
        val f = File(dir, "libbox64.so")
        return if (f.isFile) f else null
    }

    fun isPresent(ctx: Context): Boolean = libFile(ctx) != null

    /**
     * Copies the tiny x86_64 test program out of assets and runs it through
     * Box64. Returns the output text (with the exit code) or a clear error.
     */
    suspend fun runTest(ctx: Context): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < MIN_API) {
            return@withContext "Box64 needs Android 9 (API ${MIN_API}) or newer; this phone is API ${Build.VERSION.SDK_INT}."
        }
        val lib = libFile(ctx)
            ?: return@withContext "libbox64.so is not in the native library folder of this install " +
                "(ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}). The APK only carries arm64-v8a."
        val home = File(ctx.filesDir, "box64-test")
        home.mkdirs()
        val exe = File(home, TEST_NAME)
        try {
            ctx.assets.open(TEST_ASSET).use { input -> exe.outputStream().use { input.copyTo(it) } }
            // Box64 checks that the x86_64 program has the execute bit before it maps it.
            exe.setReadable(true, false)
            exe.setExecutable(true, false)
        } catch (e: Exception) {
            return@withContext "Could not copy the test program out of the APK: ${e.message ?: e.javaClass.simpleName}"
        }
        return@withContext try {
            val pb = ProcessBuilder(lib.absolutePath, exe.absolutePath)
            pb.directory(home)
            pb.redirectErrorStream(true)
            pb.environment()["HOME"] = home.absolutePath
            pb.environment()["TMPDIR"] = ctx.cacheDir.absolutePath
            pb.environment()["BOX64_LOG"] = "0"
            pb.environment()["BOX64_NOBANNER"] = "1"
            val p = pb.start()
            // Read the output on a helper thread so a hang cannot block us.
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
            val done = p.waitFor(20, TimeUnit.SECONDS)
            if (!done) {
                p.destroyForcibly()
                return@withContext "Box64 test timed out after 20 seconds.\n${out.toString().trim()}"
            }
            reader.join(2000)
            val exit = p.exitValue()
            val text = out.toString().trim()
            "exit $exit\n$text"
        } catch (e: Exception) {
            "Could not start Box64: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
