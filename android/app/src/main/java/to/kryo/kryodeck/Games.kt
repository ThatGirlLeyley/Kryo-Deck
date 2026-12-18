package to.kryo.kryodeck

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What kind of game a folder holds, and which player could run it. */
enum class GameKind(val label: String, val canPlay: String) {
    /** Windows .exe / .msi files. */
    WINDOWS("Windows game", "GameNative add-on (not installed)"),
    /** An Android .apk sitting in the folder. */
    ANDROID("Android app", "Android installer"),
    /** A Linux ARM64 binary, .sh script or .AppImage. */
    LINUX_ARM("Linux ARM game", "Kryoto player (not built yet)"),
    /** Files we do not know how to run yet. */
    UNKNOWN("Unknown", "Nothing yet"),
}

data class DeviceGame(
    val key: String,
    val title: String,
    val sizeBytes: Long,
    val kind: GameKind,
    val turnip: Boolean,
)

/**
 * The Games folder on the phone: `Android/data/to.kryo.kryodeck/files/Games`
 * (app-specific external storage, so no storage permission is needed).
 * Each direct child folder is one game.
 */
object Games {
    private const val PREFS = "kryodeck"
    private const val KEY_TURNIP = "turnip_"

    fun folder(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val dir = File(base, "Games")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun isTurnip(ctx: Context, key: String): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_TURNIP + key, false)

    fun setTurnip(ctx: Context, key: String, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_TURNIP + key, on).apply()
    }

    /** Scans the Games folder. Each top-level folder is one game. */
    suspend fun scan(ctx: Context): List<DeviceGame> = withContext(Dispatchers.IO) {
        val root = folder(ctx)
        val children = root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") } ?: emptyList()
        children.sortedBy { it.name.lowercase() }.map { dir ->
            val top = dir.listFiles()?.filter { !it.name.startsWith(".") } ?: emptyList()
            val kind = detectKind(top)
            DeviceGame(
                key = dir.name,
                title = dir.name,
                sizeBytes = sizeOf(dir),
                kind = kind,
                turnip = isTurnip(ctx, dir.name),
            )
        }
    }

    private fun detectKind(top: List<File>): GameKind {
        val names = top.map { it.name.lowercase() }
        if (names.any { it.endsWith(".apk") }) return GameKind.ANDROID
        if (names.any { it.endsWith(".exe") || it.endsWith(".msi") }) return GameKind.WINDOWS
        val scriptsOrImages = top.any { f ->
            val n = f.name.lowercase()
            n.endsWith(".sh") || n.endsWith(".appimage") || n.endsWith(".x86_64") ||
                (!f.extension.contains('.') && isArmElf(f))
        }
        if (scriptsOrImages || top.any { it.isFile && isArmElf(it) }) return GameKind.LINUX_ARM
        // A Windows game with a launcher in a subfolder still counts as Windows.
        if (hasFileNamed(dirOf(top), ".exe")) return GameKind.WINDOWS
        return GameKind.UNKNOWN
    }

    private fun dirOf(top: List<File>): File? = top.firstOrNull()?.parentFile

    private fun hasFileNamed(dir: File?, ext: String): Boolean {
        if (dir == null) return false
        var found = false
        var checked = 0
        dir.walkTopDown().forEach { f ->
            if (!found && checked < 400) {
                checked++
                if (f.isFile && f.name.lowercase().endsWith(ext)) found = true
            }
        }
        return found
    }

    /** True for a 64-bit little-endian ARM executable (ELF, machine 183). */
    private fun isArmElf(f: File): Boolean {
        return try {
            if (!f.isFile || f.length() < 20) return false
            val b = ByteArray(20)
            f.inputStream().use { it.read(b) }
            b[0].toInt() == 0x7F && b[1].toInt() == 'E'.code && b[2].toInt() == 'L'.code && b[3].toInt() == 'F'.code &&
                b[4].toInt() == 2 && b[5].toInt() == 1 &&
                (b[18].toInt() and 0xFF) == 183 && b[19].toInt() == 0
        } catch (e: Exception) {
            false
        }
    }

    private fun sizeOf(dir: File): Long {
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }
}

/** "1.2 GB", "340 MB", "12 KB". */
fun formatBytes(bytes: Long): String {
    val kb = 1024.0
    if (bytes < kb) return "$bytes B"
    val mb = bytes / kb
    if (mb < 1024) return String.format("%.0f KB", mb)
    val gb = mb / 1024
    if (gb < 1024) return if (gb >= 100) String.format("%.0f MB", mb) else String.format("%.1f MB", mb)
    return String.format("%.2f GB", gb)
}
