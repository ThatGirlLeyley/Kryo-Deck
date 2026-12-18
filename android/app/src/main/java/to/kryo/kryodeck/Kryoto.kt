package to.kryo.kryodeck

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class KryotoGame(
    val id: String,
    val title: String,
    val playtimeSeconds: Long,
    val lastPlayed: Long?,
)

data class KryotoSnapshot(
    val name: String,
    val version: String,
    val games: List<KryotoGame>,
    val running: List<String>,
)

/**
 * Talks to Kryoto Desktop on the same network (Settings > Devices > Phone >
 * "On this network"). Same protocol as Kryoto Mobile: pair with a 6-digit code,
 * keep the bearer token, then read the snapshot and start or stop games.
 */
object Kryoto {
    private const val PREFS = "kryodeck"
    private const val KEY_ADDRESS = "kryoto_address"
    private const val KEY_TOKEN = "kryoto_token"
    private const val KEY_NAME = "kryoto_pc_name"
    private const val DEFAULT_PORT = 47821
    private const val TIMEOUT = 8000

    class KryotoException(val status: Int, message: String) : Exception(message)

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun address(ctx: Context): String = sp(ctx).getString(KEY_ADDRESS, "") ?: ""
    fun token(ctx: Context): String = sp(ctx).getString(KEY_TOKEN, "") ?: ""
    fun pcName(ctx: Context): String = sp(ctx).getString(KEY_NAME, "") ?: ""
    fun isPaired(ctx: Context): Boolean = address(ctx).isNotEmpty() && token(ctx).isNotEmpty()

    fun forget(ctx: Context) {
        sp(ctx).edit().remove(KEY_ADDRESS).remove(KEY_TOKEN).remove(KEY_NAME).apply()
    }

    /** "192.168.1.5", "192.168.1.5:47821" or "http://..." all become "host:port". */
    fun cleanAddress(input: String): String {
        var a = input.trim()
        a = a.removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (a.isEmpty()) return ""
        // An IPv6 literal or host without a port gets the first port Kryoto tries.
        val colons = a.count { it == ':' }
        val hasPort = if (a.startsWith("[")) a.contains("]:") else colons == 1
        // A bare IPv6 address needs brackets before a port is added.
        val host = if (!a.startsWith("[") && colons > 1) "[$a]" else a
        return if (hasPort) a else "$host:$DEFAULT_PORT"
    }

    data class PairQr(val code: String, val hosts: List<String>)

    /**
     * Reads the QR code that Kryoto Desktop shows:
     * `kryoto://pair?c=042517&h=192.168.1.5:47821&h=10.0.0.2:47822&i=10af...`
     * "c" is the 6-digit code, each "h" is an address of the PC.
     */
    fun parsePairQr(text: String): PairQr? {
        val u = try {
            Uri.parse(text.trim())
        } catch (e: Exception) {
            return null
        }
        if (!u.scheme.equals("kryoto", ignoreCase = true) || !u.host.equals("pair", ignoreCase = true)) return null
        val code = u.getQueryParameter("c")?.trim() ?: return null
        if (code.length != 6 || !code.all { it.isDigit() }) return null
        val hosts = u.getQueryParameters("h").orEmpty()
            .map { cleanAddress(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        return PairQr(code, hosts)
    }

    private fun deviceName(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "Android" }

    private fun message(text: String, status: Int): String {
        val t = text.trim()
        if (t.isEmpty()) return "Request failed ($status)."
        // The PC answers errors as plain text or {"error": "..."}.
        return try {
            val j = JSONObject(t)
            (j.optString("error").ifEmpty { j.optString("message") }).ifEmpty { "Request failed ($status)." }
        } catch (e: Exception) {
            t.take(160)
        }
    }

    private fun networkError(e: Exception): String {
        val m = e.message ?: ""
        return if (e is java.net.SocketTimeoutException) "Kryoto Desktop did not answer in time."
        else if (m.contains("ECONNREFUSED") || m.contains("Connection refused")) "Kryoto Desktop refused the connection. Is \"On this network\" on?"
        else "Can't reach Kryoto Desktop. Check the address and that this phone is on the same Wi-Fi."
    }

    private fun request(method: String, url: String, token: String?, body: String?): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = TIMEOUT
            c.readTimeout = TIMEOUT
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            c.disconnect()
        }
    }

    suspend fun pair(ctx: Context, input: String, code: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val addr = cleanAddress(input)
            if (addr.isEmpty()) return@withContext Result.failure(KryotoException(0, "Type the PC address first."))
            val c = code.trim()
            if (c.length != 6 || !c.all { it.isDigit() }) {
                return@withContext Result.failure(KryotoException(0, "The code is 6 digits."))
            }
            val body = JSONObject().put("code", c).put("deviceName", deviceName()).toString()
            val (status, text) = request("POST", "http://$addr/v1/pair", null, body)
            if (status != 200) {
                val msg = when (status) {
                    401 -> "Wrong code. Check the code on the PC."
                    429 -> message(text, status)
                    else -> message(text, status)
                }
                return@withContext Result.failure(KryotoException(status, msg))
            }
            val json = JSONObject(text)
            val token = json.optString("token")
            if (token.isEmpty()) return@withContext Result.failure(KryotoException(0, "The PC sent no token."))
            val name = json.optString("name").ifEmpty { "Kryoto Desktop" }
            sp(ctx).edit()
                .putString(KEY_ADDRESS, addr)
                .putString(KEY_TOKEN, token)
                .putString(KEY_NAME, name)
                .apply()
            Result.success(name)
        } catch (e: Exception) {
            Result.failure(KryotoException(0, networkError(e)))
        }
    }

    /** Games on this PC, newest data from the PC. 401 means pair again. */
    suspend fun snapshot(ctx: Context): Result<KryotoSnapshot> = withContext(Dispatchers.IO) {
        try {
            val addr = address(ctx)
            val token = token(ctx)
            if (addr.isEmpty() || token.isEmpty()) {
                return@withContext Result.failure(KryotoException(401, "Not paired yet."))
            }
            val (status, text) = request("GET", "http://$addr/v1/snapshot", token, null)
            if (status == 401) {
                return@withContext Result.failure(KryotoException(401, "This phone is no longer paired. Pair again."))
            }
            if (status != 200) return@withContext Result.failure(KryotoException(status, message(text, status)))
            val json = JSONObject(text)
            val games = ArrayList<KryotoGame>()
            val arr = json.optJSONArray("games")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i) ?: continue
                    if (g.optBoolean("hidden", false)) continue
                    val id = g.optString("id")
                    if (id.isEmpty()) continue
                    games.add(
                        KryotoGame(
                            id = id,
                            title = g.optString("title").ifEmpty { "Untitled" },
                            playtimeSeconds = g.optLong("playtimeSeconds"),
                            lastPlayed = if (g.isNull("lastPlayed")) null else g.optLong("lastPlayed"),
                        )
                    )
                }
            }
            val running = ArrayList<String>()
            val runArr = json.optJSONArray("running")
            if (runArr != null) {
                for (i in 0 until runArr.length()) {
                    val id = runArr.optString(i)
                    if (id.isNotEmpty()) running.add(id)
                }
            }
            Result.success(
                KryotoSnapshot(
                    name = json.optString("name").ifEmpty { pcName(ctx) },
                    version = json.optString("version"),
                    games = games,
                    running = running,
                )
            )
        } catch (e: Exception) {
            Result.failure(KryotoException(0, networkError(e)))
        }
    }

    suspend fun play(ctx: Context, id: String): Result<Unit> = control(ctx, "/v1/play", id)

    suspend fun stop(ctx: Context, id: String): Result<Unit> = control(ctx, "/v1/stop", id)

    private suspend fun control(ctx: Context, path: String, id: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val (status, text) = request("POST", "http://${address(ctx)}$path", token(ctx), JSONObject().put("id", id).toString())
            if (status == 401) return@withContext Result.failure(KryotoException(401, "This phone is no longer paired. Pair again."))
            if (status != 200) return@withContext Result.failure(KryotoException(status, message(text, status)))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(KryotoException(0, networkError(e)))
        }
    }
}
