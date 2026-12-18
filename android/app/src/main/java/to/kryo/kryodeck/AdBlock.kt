package to.kryo.kryodeck

import android.content.Context
import java.net.URL

/**
 * Small built-in ad blocker for the download WebView window.
 *
 * It blocks requests to a short list of known third-party ad hosts, and
 * nothing else. kryo.to (and its subdomains) and Cloudflare's Turnstile check
 * (challenges.cloudflare.com) are never blocked, so the check and the
 * download still work.
 *
 * Off by default until it is tested on the phone. Settings has the switch.
 */
object AdBlock {
    private const val PREFS = "kryodeck"
    private const val KEY_ENABLED = "adblock_download_window"

    /** Known ad and tracker hosts. A host or any subdomain of it is blocked. */
    private val BLOCKED = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adnxs.com",
        "adsrvr.org",
        "criteo.com",
        "criteo.net",
        "taboola.com",
        "outbrain.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "propellerclick.com",
        "adsterra.com",
        "highperformanceformat.com",
        "exoclick.com",
        "exosrv.com",
        "juicyads.com",
        "trafficjunky.net",
        "adcash.com",
        "a-ads.com",
        "clickadu.com",
        "hilltopads.net",
        "onclkds.com",
        "pushnami.com",
        "adskeeper.com",
        "mgid.com",
        "revcontent.com",
        "bidvertiser.com",
        "zeropark.com",
        "kadam.net",
    )

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** Hosts the blocker must never block: kryo.to and Cloudflare's check. */
    fun isAllowedHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h.isEmpty()) return true
        if (h == "kryo.to" || h.endsWith(".kryo.to")) return true
        if (h == "challenges.cloudflare.com") return true
        return false
    }

    private fun hostOf(url: String): String? = try {
        URL(url).host?.lowercase()?.trimEnd('.')
    } catch (e: Exception) {
        null
    }

    /** True when this URL is on a blocked ad host and is not an allowed host. */
    fun shouldBlock(url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (host.isEmpty() || isAllowedHost(host)) return false
        return BLOCKED.any { host == it || host.endsWith(".$it") }
    }
}
