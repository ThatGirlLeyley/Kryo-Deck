package to.kryo.kryodeck

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates come from the "kryodeck-beta" release on this fork's GitHub page.
 * The release body holds "versionCode=N" (the workflow run number, used by
 * Android for the install) and the two channel build numbers "deckard=K"
 * and "garden=K". The release carries two APKs: kryodeck.apk (DECKARD) and
 * kryodeck-Garden.apk (Garden). A build only offers its own codename and
 * compares its own channel build number: DECKARD updates from kryodeck.apk,
 * Garden from kryodeck-Garden.apk. Both can install over the standard build
 * (same app id, same signing key, data stays), and over each other.
 * Android always asks the user to confirm the install; an app without root
 * cannot install silently. If the prompt cannot be opened, the downloaded APK
 * is handed to the system installer instead, and the reason is kept in lastError.
 */
object Updater {
    private const val RELEASE = "https://api.github.com/repos/ThatGirlLeyley/Kryo-Deck/releases/tags/kryodeck-beta"

    /** Build number of this channel and APK of a newer release, plus the newest changelog entry. */
    data class Info(val buildNumber: Int, val apkUrl: String, val notes: String = "")

    /** Last update error, shown in Settings. Cleared when a new update starts. */
    @Volatile
    var lastError: String? = null

    /** The APK downloaded by the last update attempt, if any. */
    @Volatile
    var downloaded: File? = null

    /** Update download progress from 0 to 1, or -1 when no download is running. */
    @Volatile
    var downloadProgress: Float = -1f
        private set

    /** Bytes received so far in the running update download. */
    @Volatile
    var downloadDone: Long = 0L
        private set

    /** Total bytes of the running update download, or -1 if the server did not say. */
    @Volatile
    var downloadTotal: Long = -1L
        private set

    suspend fun check(ctx: Context): Info? = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(RELEASE).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Kryodeck")
            }
            if (conn.responseCode != 200) return@withContext null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val body = json.optString("body")
            // Each channel has its own build number in the release body.
            val channel = if (BuildConfig.DRIVER_ID == "deckard") "deckard" else "garden"
            val newest = Regex("(?<![A-Za-z0-9])$channel=(\\d+)").find(body)
                ?.groupValues?.get(1)?.toIntOrNull() ?: return@withContext null
            val installed = BuildConfig.BUILD_NUMBER
            if (newest <= installed) return@withContext null

            val assets = json.optJSONArray("assets") ?: return@withContext null
            val wanted = if (channel == "deckard") "kryodeck.apk" else "kryodeck-Garden.apk"
            var url: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name") == wanted) url = a.optString("browser_download_url")
            }
            url?.let { Info(newest, it, notesSince(body, installed)) }
        } catch (e: Exception) {
            null
        }
    }

    /** Newest changelog entry from the release body, if it is newer than [installed]. */
    private fun notesSince(body: String, installed: Int): String {
        val start = body.indexOf("# Kryodeck Android changelog")
        if (start < 0) return ""
        val lines = body.substring(start).lines().drop(1)
        val at = lines.indexOfFirst { it.startsWith("## ") }
        if (at < 0) return ""
        val heading = lines[at].trim()
        val build = Regex("^## Build (\\d+)").find(heading)
        if (build != null) {
            if ((build.groupValues[1].toIntOrNull() ?: 0) <= installed) return ""
        } else if (Regex("(?<![A-Za-z0-9])\\d+(?![A-Za-z0-9])").containsMatchIn(heading.removePrefix("## "))) {
            return ""
        }
        val out = ArrayList<String>()
        for (line in lines.drop(at + 1)) {
            if (line.startsWith("## ") || line.startsWith("# ")) break
            out.add(line)
        }
        return out.joinToString("\n").trim()
    }

    suspend fun downloadAndInstall(ctx: Context, info: Info): String = withContext(Dispatchers.IO) {
        downloadProgress = -1f
        downloadDone = 0L
        downloadTotal = -1L
        try {
            downloadAndInstallInner(ctx, info)
        } finally {
            downloadProgress = -1f
        }
    }

    private fun downloadAndInstallInner(ctx: Context, info: Info): String {
        lastError = null
        val apk = File(ctx.cacheDir, "kryodeck-update.apk")
        try {
            val lu = URL(info.apkUrl)
            val lh = lu.host?.lowercase() ?: ""
            if (lu.protocol != "https" || !(lh == "github.com" || lh.endsWith(".github.com") ||
                    lh == "githubusercontent.com" || lh.endsWith(".githubusercontent.com"))
            ) {
                val msg = "Download failed: the update link is not from GitHub."
                lastError = msg
                return msg
            }
            val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
                setRequestProperty("User-Agent", "Kryodeck")
            }
            val total = conn.contentLengthLong
            downloadTotal = total
            downloadProgress = if (total > 0) 0f else -1f
            val msg = if (conn.responseCode != 200) "Download failed: HTTP ${conn.responseCode}" else null
            if (msg != null) {
                lastError = msg
                return msg
            }
            conn.inputStream.use { input ->
                apk.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        downloadDone = done
                        if (total > 0) downloadProgress = (done.toFloat() / total).coerceIn(0f, 1f)
                    }
                }
            }
            if (total > 0) downloadProgress = 1f
        } catch (e: Exception) {
            val msg = "Download failed: ${e.message ?: e.javaClass.simpleName}"
            lastError = msg
            return msg
        }
        downloaded = apk

        return try {
            val pi = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setSize(apk.length())
            val id = pi.createSession(params)
            var committed = false
            try {
            pi.openSession(id).use { session ->
                session.openWrite("kryodeck.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(ctx, InstallReceiver::class.java).setAction(InstallReceiver.ACTION)
                val pending = PendingIntent.getBroadcast(
                    ctx, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pending.intentSender)
                committed = true
            }
            } finally {
                if (!committed) try { pi.abandonSession(id) } catch (_: Exception) {}
            }
            "Install prompt opened"
        } catch (e: Exception) {
            val msg = "Install session failed: ${e.message ?: e.javaClass.simpleName}"
            lastError = msg
            val fallback = openSystemInstaller(ctx, apk)
            if (fallback == null) "$msg. Opened the system installer instead." else "$msg. $fallback"
        }
    }

    /** Opens the downloaded APK with Android's own installer. Returns an error text, or null on success. */
    fun openSystemInstaller(ctx: Context, apk: File): String? {
        return try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
            val open = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(open)
            null
        } catch (e: Exception) {
            "Could not open the system installer: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION = "to.kryo.kryodeck.INSTALL_RESULT"
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android hands the installer's confirm screen back to us; open it.
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                var reason: String? = null
                if (confirm != null) {
                    try {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(confirm)
                        return
                    } catch (e: Exception) {
                        reason = "Could not open the install prompt: ${e.message ?: e.javaClass.simpleName}"
                    }
                } else {
                    reason = "Install prompt missing (Android gave no prompt intent)"
                }
                // Fallback: hand the downloaded APK to the system installer.
                val apk = Updater.downloaded
                val fallback = if (apk != null && apk.exists()) Updater.openSystemInstaller(ctx, apk) else "No downloaded APK to open"
                Updater.lastError = listOfNotNull(reason, fallback).joinToString(". ")
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Updater.lastError = null
                Toast.makeText(ctx, "Kryodeck updated", Toast.LENGTH_LONG).show()
            }
            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                val msg = "Install failed (status $status)" + if (detail.isNullOrBlank()) "" else ": $detail"
                Updater.lastError = msg
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
}
