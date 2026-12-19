package to.kryo.kryodeck

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.zip.UnsupportedZipFeatureException
import org.apache.commons.compress.archivers.zip.ZipFile
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/**
 * Install on the phone: takes a game from the kryo.to account and puts it in
 * the Games folder.
 *
 * Steps (same as Kryoto Desktop does on the PC):
 *   1. Ask kryo.to for the game's download list: /api/games/<slug>/downloads.
 *   2. Pick the current release (`primary`, not archived). Only the link of
 *      kryo.to's own file server (/api/download/v/<id>) is used; games that
 *      are only on other hosting sites must be downloaded on the PC.
 *   3. Ask kryo.to to make the link: POST /api/download/v/<id> with the
 *      account cookie and this phone's install id. If kryo.to asks for a
 *      proof of work (pow_required / pow_invalid), get a challenge from
 *      /api/download/challenge and solve it.
 *   4. Download the file, then check it against the release's `hashes`
 *      entry in the listing: its byte size and its SHA-256 when kryo.to has
 *      one. A file with no size and no SHA-256 in the listing is refused.
 *   5. Unpack it (.zip or .7z) into a hidden Games/.<name>.part folder. Only
 *      after the whole unpack succeeds does it replace Games/<name>/. The old
 *      folder is kept until the new one is in place, and put back if the
 *      swap fails, so a broken install never touches the working game.
 */
object Installer {
    /**
     * kryo.to wants a browser check (Cloudflare Turnstile) before it makes
     * the download link for [slug]. The Games tab opens kryo.to's game page
     * in a WebView, where the person can pass the check, and hands the link
     * it starts back to install().
     */
    class BrowserCheckNeeded(val slug: String, val pageUrl: String) :
        Exception("kryo.to wants a browser check before this download.")

    data class Progress(val stage: String, val done: Long, val total: Long) {
        fun text(): String = when {
            stage == "download" && total > 0 -> "Downloading ${formatBytes(done)} / ${formatBytes(total)}"
            stage == "download" -> "Downloading ${formatBytes(done)}"
            stage == "check" && total > 0 -> "Checking ${formatBytes(done)} / ${formatBytes(total)}"
            else -> stage
        }
    }

    private const val BASE = "https://kryo.to"
    private const val PREFS = "kryodeck"
    private const val KEY_INSTALL = "kryo_install_id"
    private const val UA = "Mozilla/5.0 (Linux; Android) Kryodeck/0.1.0"
    private const val API_TIMEOUT = 15000
    private const val READ_TIMEOUT = 30000
    private const val DOWNLOAD_TIMEOUT = 60000

    /** Set by the Cancel button. Reset when an install starts. */
    @Volatile
    private var cancelled = false

    /** The connection in use, so Cancel can cut a blocked network read at once. */
    @Volatile
    private var active: HttpURLConnection? = null

    fun cancel() {
        cancelled = true
        val c = active
        active = null
        try {
            c?.disconnect()
        } catch (_: Exception) {}
    }

    private fun checkCancel() {
        if (cancelled || Thread.currentThread().isInterrupted) {
            throw CancellationException("Install cancelled.")
        }
    }

    private fun installId(ctx: Context): String {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var id = sp.getString(KEY_INSTALL, "") ?: ""
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString()
            sp.edit().putString(KEY_INSTALL, id).apply()
        }
        return id
    }

    private fun authHeaders(ctx: Context): MutableMap<String, String> {
        val tok = KryotoAccount.token(ctx)
        return mutableMapOf(
            "Cookie" to "kryo_session=$tok",
            "Authorization" to "Bearer $tok",
        )
    }

    private fun open(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
        readTimeout: Int = READ_TIMEOUT,
    ): HttpURLConnection {
        var current = url
        var hdrs = headers
        var hops = 0
        while (true) {
            val c = URL(current).openConnection() as HttpURLConnection
            active = c
            c.requestMethod = method
            c.connectTimeout = API_TIMEOUT
            c.readTimeout = readTimeout
            c.setRequestProperty("Accept", "*/*")
            c.setRequestProperty("User-Agent", UA)
            for ((k, v) in hdrs) c.setRequestProperty(k, v)
            if (body != null) {
                // API calls keep the default redirect behavior.
                c.instanceFollowRedirects = true
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                return c
            }
            // GET: follow redirects by hand, only to https, and drop auth headers
            // when the host changes (so a cookie or token never goes to another site).
            c.instanceFollowRedirects = false
            val code = c.responseCode
            if (code in 300..399 && code != 304) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (hops >= 5) throw Exception("kryo.to redirected too many times.")
                if (loc.isNullOrEmpty()) throw Exception("kryo.to sent a redirect with no address.")
                val from = URL(current)
                val next = URL(from, loc)
                if (next.protocol != "https") throw Exception("kryo.to redirected to an unsafe address.")
                if (next.host != from.host) {
                    hdrs = hdrs.filterKeys {
                        !it.equals("Cookie", true) && !it.equals("Authorization", true) &&
                            !it.equals("x-kryo-install", true) && !it.equals("x-kryo-pow", true)
                    }
                }
                current = next.toString()
                hops++
                continue
            }
            return c
        }
    }

    private class Answer(val code: Int, val text: String)

    private fun readAnswer(c: HttpURLConnection): Answer {
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Answer(code, text)
        } finally {
            if (active === c) active = null
            c.disconnect()
        }
    }

    private fun parseJson(text: String): JSONObject? = try {
        JSONObject(text)
    } catch (e: Exception) {
        null
    }

    private fun jsonString(j: JSONObject?, key: String): String {
        val v = j?.optString(key) ?: ""
        return if (v == "null") "" else v
    }

    private fun listing(ctx: Context, slug: String): JSONObject {
        val url = "$BASE/api/games/" + URLEncoder.encode(slug, "UTF-8").replace("+", "%20") + "/downloads"
        val a = readAnswer(open("GET", url, null, authHeaders(ctx)))
        if (a.code == 401) throw Exception("kryo.to sign-in expired. Sign in again.")
        if (a.code !in 200..299) {
            val j = parseJson(a.text)
            val msg = jsonString(j, "error").ifEmpty { jsonString(j, "message") }
            throw Exception(msg.ifEmpty { "kryo.to answered ${a.code} for the download list." })
        }
        return parseJson(a.text) ?: throw Exception("kryo.to sent a download list this app cannot read.")
    }

    /** The current build: the non-archived release marked primary, else the first non-archived one. */
    private fun pickRelease(listing: JSONObject): JSONObject? {
        val arr = listing.optJSONArray("releases") ?: return null
        val releases = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { !it.optBoolean("archived", false) }
        return releases.firstOrNull { it.optBoolean("primary", false) } ?: releases.firstOrNull()
    }

    /** The release's own kryo.to link (/api/download/v/<id>), or null when it only has mirror pages. */
    private fun ownDownloadLink(release: JSONObject): String? {
        val arr = release.optJSONArray("links") ?: return null
        for (i in 0 until arr.length()) {
            val u = arr.optJSONObject(i)?.optString("url") ?: ""
            if (u.startsWith("/api/download/v/")) return u
        }
        return null
    }

    private fun mintError(code: Int, error: String, message: String, attested: String): String = when {
        code == 401 -> "kryo.to sign-in expired. Sign in again."
        code == 403 && error == "supporter_required" ->
            message.ifEmpty { "kryo.to has turned off direct downloads for now." }
        code == 403 && (error == "challenge_failed" || error == "challenge_required") && attested == "no_session" ->
            "kryo.to does not know this sign-in. Sign in again."
        code == 403 && (error == "challenge_failed" || error == "challenge_required") ->
            "kryo.to asked for a browser check this app cannot pass. Try again later."
        code == 403 && (error == "pow_required" || error == "pow_invalid") ->
            "kryo.to did not take this phone's download proof. Try again."
        code == 429 -> "Too many downloads started. Wait a moment."
        code == 404 -> "This build is no longer on kryo.to's file server."
        error.isNotEmpty() -> message.ifEmpty { "kryo.to refused the download link ($error)." }
        else -> message.ifEmpty { "kryo.to answered $code." }
    }

    /** POST /api/download/v/<id>: asks kryo.to for a signed link, solving a proof of work when asked. */
    private fun mint(ctx: Context, slug: String, releaseId: String): String {
        val install = installId(ctx)
        val headers = authHeaders(ctx)
        headers["x-kryo-install"] = install
        var ans = readAnswer(open("POST", "$BASE/api/download/v/$releaseId", "{}", headers))
        var json = parseJson(ans.text)
        var tries = 0
        while (ans.code == 403 && tries < 2) {
            val err = jsonString(json, "error")
            if (err != "pow_required" && err != "pow_invalid") break
            tries++
            checkCancel()
            val challenge = readAnswer(open("GET", "$BASE/api/download/challenge", null, headers))
            val cj = parseJson(challenge.text)
            val nonce = jsonString(cj, "nonce")
            val bits = cj?.optInt("bits", -1) ?: -1
            if (challenge.code !in 200..299 || nonce.isEmpty() || bits < 0 || bits > 32) {
                throw Exception("kryo.to sent a download check this app cannot answer.")
            }
            val proof = solveProof(nonce, bits)
                ?: throw Exception("kryo.to sent a download check this app cannot answer.")
            val h2 = HashMap(headers)
            h2["x-kryo-pow"] = proof
            ans = readAnswer(open("POST", "$BASE/api/download/v/$releaseId", "{}", h2))
            json = parseJson(ans.text)
        }
        if (ans.code !in 200..299) {
            val err = jsonString(json, "error")
            val attested = jsonString(json, "attested")
            // Cloudflare's check is the one only a browser window can pass.
            // A check that says no_session is a sign-in problem instead.
            val browserCheck = ans.code == 403 && attested != "no_session" &&
                (err == "challenge_failed" || err == "challenge_required" || err == "cf_challenge" || (err.isEmpty() && json == null))
            if (browserCheck) {
                val page = "$BASE/game/" + URLEncoder.encode(slug, "UTF-8").replace("+", "%20")
                throw BrowserCheckNeeded(slug, page)
            }
            throw Exception(
                mintError(ans.code, err, jsonString(json, "message"), attested)
            )
        }
        val link = jsonString(json, "url")
        val u = try {
            URL(link)
        } catch (e: Exception) {
            throw Exception("kryo.to did not send a download link.")
        }
        if (u.protocol != "https" || (u.host != "kryo.to" && !u.host.endsWith(".kryo.to"))) {
            throw Exception("kryo.to sent a link that is not from Kryoto.")
        }
        return link
    }

    /** `<nonce>.<counter>` whose SHA-256 starts with `bits` zero bits. */
    private fun solveProof(nonce: String, bits: Int): String? {
        val md = MessageDigest.getInstance("SHA-256")
        var counter = 0L
        while (counter < (1L shl 36)) {
            if ((counter and 0xFFFFL) == 0L) checkCancel()
            val candidate = "$nonce.$counter"
            md.reset()
            val hash = md.digest(candidate.toByteArray(Charsets.UTF_8))
            var zeros = 0
            for (b in hash) {
                zeros += Integer.numberOfLeadingZeros(b.toInt() and 0xFF) - 24
                if (b.toInt() != 0) break
            }
            if (zeros >= bits) return candidate
            counter++
        }
        return null
    }

    /** The file name inside a dl.kryo.to /d/<token> link: the token is base64url JSON with "n". */
    private fun nameFromLink(link: String): String? {
        return try {
            val path = URL(link).path.split('/').filter { it.isNotEmpty() }
            val i = path.indexOf("d")
            if (i < 0 || i + 1 >= path.size) return null
            val body = path[i + 1].substringBefore('.')
            val json = JSONObject(String(Base64.getUrlDecoder().decode(body), Charsets.UTF_8))
            json.optString("n").trim().takeIf { it.isNotEmpty() && it.length <= 255 }
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun download(
        link: String,
        dest: File,
        report: suspend (Progress) -> Unit,
    ) {
        val c = open("GET", link, null, emptyMap(), DOWNLOAD_TIMEOUT)
        try {
            checkCancel()
            val code = c.responseCode
            if (code !in 200..299) {
                val err = c.errorStream?.bufferedReader()?.use { it.readText() }?.trim()?.take(200).orEmpty()
                throw Exception("The download from Kryoto failed ($code)." + if (err.isNotEmpty()) " $err" else "")
            }
            val total = c.contentLengthLong
            val free = dest.parentFile?.usableSpace ?: Long.MAX_VALUE
            if (total > 0 && free < total) {
                throw Exception("Not enough free space: the file needs ${formatBytes(total)}.")
            }
            var done = 0L
            var lastReport = 0L
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        checkCancel()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 250) {
                            lastReport = now
                            report(Progress("download", done, total))
                        }
                    }
                }
            }
            if (total > 0 && done != total) {
                throw Exception("The download stopped early (${formatBytes(done)} of ${formatBytes(total)}).")
            }
            report(Progress("download", done, if (total > 0) total else done))
        } finally {
            if (active === c) active = null
            c.disconnect()
        }
    }

    private fun safeChild(dest: File, name: String): File {
        val clean = name.replace('\\', '/').trimStart('/')
        val root = dest.canonicalFile
        val f = File(root, clean).canonicalFile
        if (f != root && !f.path.startsWith(root.path + File.separator)) {
            throw Exception("The archive has an unsafe file name: $name")
        }
        return f
    }

    private suspend fun unzip(archive: File, dest: File) {
        val root = dest.canonicalFile
        // Read the zip from its central directory (commons-compress), not as a
        // stream. Android's ZipInputStream lost its place on this game's zip
        // (zip64/data descriptors) and reported a bogus "compression method [10]".
        // This reader handles zip64, data descriptors and more methods
        // (stored, deflate, deflate64, bzip2, LZMA, XZ).
        try {
            ZipFile.builder().setFile(archive).get().use { zip ->
                val entries = zip.entries
                while (entries.hasMoreElements()) {
                    checkCancel()
                    val e = entries.nextElement()
                    val out = safeChild(dest, e.name)
                    if (out == root) continue
                    if (e.isDirectory) {
                        out.mkdirs()
                    } else {
                        if (e.size > 0 && e.size > dest.usableSpace) {
                            throw Exception("Not enough free space to unpack ${e.name}.")
                        }
                        out.parentFile?.mkdirs()
                        zip.getInputStream(e).use { input ->
                            out.outputStream().use { o -> input.copyTo(o, 64 * 1024) }
                        }
                    }
                }
            }
        } catch (e: UnsupportedZipFeatureException) {
            val entry = try { e.entry?.name ?: "?" } catch (_: Exception) { "?" }
            throw Exception("This .zip uses a compression method Kryodeck cannot unpack yet (${e.feature} in $entry). Download it in Kryoto Desktop.")
        }
    }

    /**
     * Adds the 7-Zip ARM64 branch filter (method ID 0x0A) to commons-compress,
     * which does not know it yet. kryo.to's 9 Kings .7z uses this filter, and
     * SevenZFile failed with "Unsupported compression method [10] used in ...".
     * The decoder is in XZ for Java (ARM64Options), which is already in the app.
     * Done by reflection on our own library: an unused filter enum slot (IA64)
     * is re-pointed to ID 0x0A, and its decoder in CODER_MAP is set to the
     * ARM64 filter. Runs once per process; safe to call again.
     */
    private fun enableArm64Filter() {
        if (arm64FilterReady) return
        try {
            val methodClass = Class.forName("org.apache.commons.compress.archivers.sevenz.SevenZMethod")
            val constants: Array<*> = methodClass.enumConstants ?: return
            val slot = constants.firstOrNull { (it as? Enum<*>)?.name == "BCJ_IA64_FILTER" } ?: return
            val idField = methodClass.getDeclaredField("id")
            idField.isAccessible = true
            idField.set(slot, byteArrayOf(0x0A))
            val coders = Class.forName("org.apache.commons.compress.archivers.sevenz.Coders")
            val mapField = coders.getDeclaredField("CODER_MAP")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val map = mapField.get(null) as MutableMap<Any, Any>
            val bcj = Class.forName("org.apache.commons.compress.archivers.sevenz.Coders\$BCJDecoder")
            val ctor = bcj.getDeclaredConstructor(org.tukaani.xz.FilterOptions::class.java)
            ctor.isAccessible = true
            map[slot] = ctor.newInstance(org.tukaani.xz.ARM64Options())
            arm64FilterReady = true
        } catch (e: Exception) {
            // Leave it off; SevenZFile then gives its normal unsupported error.
        }
    }

    private suspend fun unzip7z(archive: File, dest: File) {
        val root = dest.canonicalFile
        enableArm64Filter()
        SevenZFile(archive).use { sz ->
            var entry = sz.nextEntry
            while (entry != null) {
                checkCancel()
                val out = safeChild(dest, entry.name)
                if (out == root) {
                    entry = sz.nextEntry
                    continue
                }
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    if (entry.size > 0 && entry.size > dest.usableSpace) {
                        throw Exception("Not enough free space to unpack ${entry.name}.")
                    }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = sz.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                        }
                    }
                }
                entry = sz.nextEntry
            }
        }
    }

    // True after the 7-Zip ARM64 filter (0x0A) was added to commons-compress.
    @Volatile
    private var arm64FilterReady = false

    private fun safeName(s: String): String =
        s.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim('.').take(80)

    /** What kryo.to's listing says the file must be: SHA-256 (hex, empty when not known) and byte size (0 when not known). */
    private class Expected(val sha256: String, val bytes: Long)

    /**
     * Looks up the downloaded file in the release's `hashes` by name (the
     * link's file name), else uses the only entry when the release has one.
     */
    private fun expectedFile(release: JSONObject, fileName: String): Expected {
        val arr = release.optJSONArray("hashes") ?: return Expected("", 0)
        val entries = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        fun norm(s: String) = s.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").lowercase()
        val want = norm(fileName)
        val match = entries.firstOrNull { norm(it.optString("name")) == want } ?: entries.singleOrNull()
            ?: return Expected("", 0)
        val sha = match.optString("sha256").trim().lowercase()
        val bytes = match.optLong("bytes", 0L)
        return Expected(
            if (sha.length == 64 && sha.all { it in "0123456789abcdef" }) sha else "",
            if (bytes > 0) bytes else 0L,
        )
    }

    /**
     * Checks the downloaded file against the listing before anything is
     * unpacked. Refuses a size or SHA-256 that does not match, and a listing
     * that gives neither.
     */
    private suspend fun verifyArchive(
        archive: File,
        expected: Expected,
        report: suspend (Progress) -> Unit,
    ) {
        if (expected.sha256.isEmpty() && expected.bytes == 0L) {
            throw Exception("kryo.to's download list has no size or SHA-256 for this file, so it cannot be checked. Try again later.")
        }
        val len = archive.length()
        if (expected.bytes > 0 && len != expected.bytes) {
            throw Exception(
                "The download size (${formatBytes(len)}) does not match kryo.to's listing (${formatBytes(expected.bytes)})."
            )
        }
        if (expected.sha256.isEmpty()) return
        report(Progress("check", 0, len))
        val md = MessageDigest.getInstance("SHA-256")
        var done = 0L
        var last = 0L
        archive.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                checkCancel()
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                done += n
                val now = System.currentTimeMillis()
                if (now - last >= 250) {
                    last = now
                    report(Progress("check", done, len))
                }
            }
        }
        val got = md.digest().joinToString("") { "%02x".format(it) }
        if (got != expected.sha256) {
            throw Exception("The download does not match kryo.to's SHA-256 checksum. Download it again.")
        }
    }

    private suspend fun firstMagic(file: File): String {
        val b = ByteArray(6)
        val n = try {
            file.inputStream().use { it.read(b) }
        } catch (e: Exception) {
            -1
        }
        if (n < 4) return ""
        val hex = (0 until n).joinToString(" ") { "%02X".format(b[it]) }
        return when {
            hex.startsWith("50 4B 03 04") || hex.startsWith("50 4B 05 06") -> "zip"
            hex.startsWith("37 7A BC AF 27 1C") -> "7z"
            else -> ""
        }
    }

    /**
     * Downloads and unpacks one game into Games/<name>/.
     * [link] is a signed dl.kryo.to link from the WebView browser check;
     * null means ask kryo.to for the link here.
     * Returns the folder name, or throws with a short message.
     */
    suspend fun install(
        ctx: Context,
        slug: String,
        title: String,
        link: String? = null,
        onProgress: (Progress) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        cancelled = false
        val report: suspend (Progress) -> Unit = { p ->
            withContext(Dispatchers.Main) { onProgress(p) }
        }
        val cacheDir = File(ctx.cacheDir, "install")
        cacheDir.mkdirs()
        val partArchive = File(cacheDir, "download.part")
        val gamesDir = Games.folder(ctx)
        val folderName = safeName(title).ifEmpty { safeName(slug) }.ifEmpty { "game" }
        val partDir = File(gamesDir, ".$folderName.part")
        try {
            report(Progress("Checking kryo.to...", 0, 0))
            val list = listing(ctx, slug)
            val release = pickRelease(list)
                ?: throw Exception("This game has no download on kryo.to right now.")
            val url: String = link ?: run {
                val own = ownDownloadLink(release)
                    ?: throw Exception("This game is only on other hosting sites. Download it in Kryoto Desktop.")
                val rid = release.optString("id").trim()
                if (rid.isEmpty() || !rid.all { it.isDigit() }) {
                    throw Exception("kryo.to sent a release without an ID.")
                }
                report(Progress("Getting the download link...", 0, 0))
                val made = mint(ctx, slug, rid)
                val u = try { URL(made) } catch (e: Exception) { null }
                if (u == null || u.protocol != "https" || (u.host != "kryo.to" && !u.host.endsWith(".kryo.to"))) {
                    throw Exception("The browser gave a link that is not from Kryoto.")
                }
                made
            }
            if (link != null) {
                // A link from the WebView must still point at a kryo.to download.
                val lu = try { URL(url) } catch (e: Exception) { null }
                if (lu == null || lu.protocol != "https" ||
                    (lu.host != "kryo.to" && !lu.host.endsWith(".kryo.to")) || !lu.path.startsWith("/d/")
                ) {
                    throw Exception("The browser gave a link that is not from Kryoto.")
                }
            }
            val name = nameFromLink(url) ?: "$folderName.zip"
            if (partArchive.exists()) partArchive.delete()
            download(url, partArchive, report)
            report(Progress("Checking the download...", 0, 0))
            verifyArchive(partArchive, expectedFile(release, name), report)
            val kind = firstMagic(partArchive)
            val lower = name.lowercase()
            report(Progress("Unpacking $name...", 0, 0))
            if (partDir.exists()) partDir.deleteRecursively()
            partDir.mkdirs()
            when (kind) {
                "zip" -> unzip(partArchive, partDir)
                "7z" -> unzip7z(partArchive, partDir)
                else -> {
                    val why = when {
                        lower.endsWith(".rar") -> "RAR is not supported yet. Download it in Kryoto Desktop."
                        lower.endsWith(".zip") || lower.endsWith(".7z") -> "The download is not a valid ${lower.substringAfterLast('.')} file."
                        else -> "Only .zip and .7z files can be unpacked. This file is $name."
                    }
                    throw Exception(why)
                }
            }
            // Swap the fresh unpack into place. The existing folder stays
            // as it was until now, and is put back if the swap fails.
            val target = File(gamesDir, folderName)
            val old = File(gamesDir, ".$folderName.old")
            if (old.exists()) {
                if (!target.exists()) {
                    // Left over from an interrupted swap: put it back before we go on.
                    if (!old.renameTo(target)) {
                        throw Exception("An older copy of Games/$folderName is at Games/.$folderName.old. Move it back first.")
                    }
                } else {
                    old.deleteRecursively()
                }
            }
            if (target.exists() && !target.renameTo(old)) {
                throw Exception("Could not replace the existing Games/$folderName folder.")
            }
            if (!partDir.renameTo(target)) {
                val restored = !old.exists() || target.exists() || old.renameTo(target)
                throw Exception(
                    if (restored) "Could not move the unpacked game into the Games folder."
                    else "Could not move the unpacked game into place. Your old copy is at Games/.$folderName.old.",
                )
            }
            if (old.exists()) old.deleteRecursively()
            report(Progress("Installed as Games/$folderName", 0, 0))
            folderName
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Cancel disconnects the connection, which shows up as a network error.
            if (cancelled) throw CancellationException("Install cancelled.")
            throw e
        } finally {
            try {
                if (partArchive.exists()) partArchive.delete()
            } catch (_: Exception) {}
            try {
                if (partDir.exists()) partDir.deleteRecursively()
            } catch (_: Exception) {}
        }
    }
}
