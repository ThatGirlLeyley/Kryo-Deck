package to.kryo.kryodeck

import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** One game on the kryo.to account's library (Playing, Plan to Play, ...). */
data class AccountGame(
    val slug: String,
    val title: String,
    val status: String,
    val statusLabel: String,
    /** Like "1.3 GB" from the game's kryo.to page, or null when not known. */
    val size: String?,
    val kind: GameKind,
)

data class DeviceSignIn(
    val deviceCode: String,
    val userCode: String,
    val verifyUrl: String,
    val intervalSec: Long,
    val expiresInSec: Long,
)

class AccountException(val code: Int, message: String) : Exception(message)

/**
 * kryo.to account on the phone. Uses kryo.to's device sign-in (same as
 * Kryoto Desktop's "Sign in in the browser"): ask for a code, the person
 * approves it on kryo.to/link, then the app polls for its own token.
 * The token is kept in app-private settings.
 */
object KryotoAccount {
    private const val BASE = "https://kryo.to"
    private const val PREFS = "kryodeck"
    private const val KEY_TOKEN = "kryoto_account_token"
    private const val KEY_NAME = "kryoto_account_name"
    private const val TIMEOUT = 10000

    private val STATUS_LABELS = mapOf(
        "playing" to "Playing",
        "plan" to "Plan to Play",
        "completed" to "Completed",
        "onhold" to "On Hold",
        "dropped" to "Dropped",
        "favorite" to "Favorite",
    )

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun token(ctx: Context): String = sp(ctx).getString(KEY_TOKEN, "") ?: ""
    fun name(ctx: Context): String = sp(ctx).getString(KEY_NAME, "") ?: ""
    fun isSignedIn(ctx: Context): Boolean = token(ctx).isNotEmpty()

    fun signOut(ctx: Context) {
        sp(ctx).edit().remove(KEY_TOKEN).remove(KEY_NAME).apply()
        detailCache.clear()
        // Also drop the session cookie the download WebView stored.
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (_: Exception) {}
    }

    private fun deviceName(): String = "Kryodeck (${Build.MANUFACTURER} ${Build.MODEL})".trim()

    private fun netMessage(e: Exception): String =
        if (e is java.net.SocketTimeoutException) "kryo.to did not answer in time."
        else "Can't reach kryo.to. Check your internet connection."

    private fun request(
        method: String,
        url: String,
        token: String? = null,
        body: String? = null,
        cookie: String? = null,
    ): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = TIMEOUT
            c.readTimeout = TIMEOUT
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (cookie != null) c.setRequestProperty("Cookie", "kryo_session=$cookie")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            c.disconnect()
        }
    }

    private fun errorText(text: String, status: Int): String {
        val t = text.trim()
        if (t.isEmpty()) return "kryo.to answered $status."
        return try {
            JSONObject(t).optString("error").ifEmpty { "kryo.to answered $status." }
        } catch (e: Exception) {
            "kryo.to answered $status."
        }
    }

    /** Step 1 of sign-in: ask kryo.to for a code to show the person. */
    suspend fun startSignIn(): Result<DeviceSignIn> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("client", "desktop")
                .put("device_name", deviceName())
                .toString()
            val (status, text) = request("POST", "$BASE/api/auth/device", body = body)
            if (status !in 200..299) {
                return@withContext Result.failure(AccountException(status, errorText(text, status)))
            }
            val j = JSONObject(text)
            val deviceCode = j.optString("device_code")
            val userCode = j.optString("user_code")
            if (deviceCode.isEmpty() || userCode.isEmpty()) {
                return@withContext Result.failure(AccountException(0, "kryo.to sent an unexpected answer."))
            }
            Result.success(
                DeviceSignIn(
                    deviceCode = deviceCode,
                    userCode = userCode,
                    verifyUrl = "$BASE/link?code=" + URLEncoder.encode(userCode, "UTF-8"),
                    intervalSec = j.optLong("interval", 5).coerceIn(1, 10),
                    expiresInSec = j.optLong("expires_in", 900).coerceIn(30, 900),
                )
            )
        } catch (e: Exception) {
            Result.failure(AccountException(0, netMessage(e)))
        }
    }

    /**
     * Step 2: wait until the code is approved on kryo.to/link, then keep the
     * token and return the account name.
     */
    suspend fun waitForSignIn(ctx: Context, start: DeviceSignIn): Result<String> = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + start.expiresInSec * 1000
        var interval = start.intervalSec
        while (System.currentTimeMillis() < deadline) {
            delay(interval * 1000)
            val (status, text) = try {
                request(
                    "POST",
                    "$BASE/api/auth/device/token",
                    body = JSONObject().put("device_code", start.deviceCode).toString(),
                )
            } catch (e: Exception) {
                continue
            }
            if (status !in 200..299) continue
            val p = try { JSONObject(text) } catch (e: Exception) { continue }
            when (p.optString("status")) {
                "ok" -> {
                    val tok = p.optString("token")
                    if (tok.isEmpty()) return@withContext Result.failure(AccountException(0, "kryo.to sent no sign-in token."))
                    val who = try { me(tok) } catch (e: Exception) { "" }
                    sp(ctx).edit().putString(KEY_TOKEN, tok).putString(KEY_NAME, who).apply()
                    return@withContext Result.success(who.ifEmpty { "kryo.to account" })
                }
                "authorization_pending" -> {}
                "slow_down" -> interval = (interval + 1).coerceAtMost(10)
                "access_denied" -> return@withContext Result.failure(AccountException(0, "The sign-in was refused."))
                else -> return@withContext Result.failure(AccountException(0, "The sign-in expired. Try again."))
            }
        }
        Result.failure(AccountException(0, "Nobody approved the sign-in in time. Try again."))
    }

    /** Who the token belongs to, for a friendly name. */
    private fun me(token: String): String {
        val (status, text) = request("GET", "$BASE/api/auth/me", token = token)
        if (status !in 200..299) return ""
        val user = JSONObject(text).optJSONObject("user") ?: return ""
        return listOf("username", "displayName", "display_name", "name")
            .mapNotNull { k -> user.optString(k).takeIf { it.isNotBlank() && it != "null" } }
            .firstOrNull() ?: ""
    }

    // slug -> (size, kind); kept for the session so Refresh does not refetch every page.
    private val detailCache = ConcurrentHashMap<String, Pair<String?, GameKind>>()

    /** The account's saved games, with size and what can play them where kryo.to knows. */
    suspend fun library(ctx: Context): Result<List<AccountGame>> = withContext(Dispatchers.IO) {
        try {
            val tok = token(ctx)
            if (tok.isEmpty()) return@withContext Result.failure(AccountException(401, "Not signed in."))
            val (status, text) = request("GET", "$BASE/api/account/library", token = tok, cookie = tok)
            if (status == 401) {
                return@withContext Result.failure(AccountException(401, "kryo.to sign-in expired. Sign in again."))
            }
            if (status !in 200..299) return@withContext Result.failure(AccountException(status, errorText(text, status)))
            val entries = JSONObject(text).optJSONArray("entries") ?: return@withContext Result.success(emptyList())
            val base = ArrayList<Triple<String, String, String>>() // slug, title, status
            for (i in 0 until entries.length()) {
                val e = entries.optJSONObject(i) ?: continue
                val slug = e.optString("slug")
                val st = e.optString("status")
                if (slug.isEmpty() || st == "notinterested") continue
                base.add(Triple(slug, e.optString("title").ifEmpty { slug }, st))
            }
            val gate = Semaphore(8)
            val games = coroutineScope {
                base.map { (slug, title, st) ->
                    async {
                        val detail = detailCache[slug] ?: gate.withPermit { fetchDetail(slug) }
                        detailCache[slug] = detail
                        AccountGame(
                            slug = slug,
                            title = title,
                            status = st,
                            statusLabel = STATUS_LABELS[st] ?: st,
                            size = detail.first,
                            kind = detail.second,
                        )
                    }
                }.awaitAll()
            }
            // Playing first, then the rest; alphabetical inside a list.
            val order = listOf("playing", "favorite", "plan", "onhold", "completed", "dropped")
            Result.success(games.sortedWith(compareBy({ order.indexOf(it.status).let { i -> if (i < 0) 99 else i } }, { it.title.lowercase() })))
        } catch (e: Exception) {
            Result.failure(AccountException(0, netMessage(e)))
        }
    }

    /** Size and kind from the public game page `/api/games/<slug>`. Null text when unknown. */
    private fun fetchDetail(slug: String): Pair<String?, GameKind> {
        return try {
            val url = "$BASE/api/games/" + URLEncoder.encode(slug, "UTF-8").replace("+", "%20")
            val (status, text) = request("GET", url)
            if (status !in 200..299) return null to GameKind.UNKNOWN
            val g = JSONObject(text).optJSONObject("game") ?: return null to GameKind.UNKNOWN
            val size = listOf("size", "download_size")
                .mapNotNull { k -> g.optString(k).takeIf { it.isNotBlank() && it != "null" } }
                .firstOrNull()
            val exe = g.optString("game_executable_path").lowercase()
            val platforms = g.optJSONArray("platforms")?.let { a -> (0 until a.length()).map { a.optString(it).lowercase() } } ?: emptyList()
            val kind = when {
                exe.endsWith(".exe") || exe.endsWith(".msi") || "windows" in platforms -> GameKind.WINDOWS
                "linux" in platforms || exe.isNotEmpty() -> GameKind.LINUX_ARM
                else -> GameKind.UNKNOWN
            }
            size to kind
        } catch (e: Exception) {
            null to GameKind.UNKNOWN
        }
    }
}
