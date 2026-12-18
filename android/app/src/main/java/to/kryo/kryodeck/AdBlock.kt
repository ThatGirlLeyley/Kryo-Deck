package to.kryo.kryodeck

import android.content.Context
import java.net.URL

/**
 * Built-in ad blocker for the download WebView window.
 *
 * It blocks requests to ad hosts and nothing else. The main list is the same
 * one the desktop app's browser uses (assets/adblock-hosts.txt, made from the
 * lists bundled with uBlock Origin), plus a small built-in fallback list.
 * kryo.to (and its subdomains) and Cloudflare's Turnstile check
 * (challenges.cloudflare.com) are never blocked, so the check and the
 * download still work.
 *
 * On by default. Settings has a switch to turn it off.
 */
object AdBlock {
    private const val PREFS = "kryodeck"
    private const val KEY_ENABLED = "adblock_download_window"
    private const val HOSTS_ASSET = "adblock-hosts.txt"

    /** Small fallback list, used if the asset list cannot be read. */
    private val FALLBACK = listOf(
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

    private class Hosts(val block: HashSet<String>, val allow: HashSet<String>)

    @Volatile
    private var loaded: Hosts? = null

    private fun hosts(ctx: Context): Hosts {
        loaded?.let { return it }
        synchronized(this) {
            loaded?.let { return it }
            val block = HashSet<String>(FALLBACK)
            val allow = HashSet<String>()
            try {
                ctx.applicationContext.assets.open(HOSTS_ASSET).bufferedReader().useLines { lines ->
                    for (raw in lines) {
                        val line = raw.trim()
                        if (line.isEmpty() || line.startsWith("#")) continue
                        when {
                            line.startsWith("@@") -> allow.add(line.substring(2))
                            line.endsWith(" 3p") -> block.add(line.dropLast(3))
                            else -> block.add(line)
                        }
                    }
                }
            } catch (_: Exception) {
                // Keep the fallback list.
            }
            val h = Hosts(block, allow)
            loaded = h
            return h
        }
    }

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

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

    /** The host and every parent domain: a.b.com, b.com, com. */
    private fun suffixes(host: String): Sequence<String> = sequence {
        yield(host)
        var i = host.indexOf('.')
        while (i >= 0) {
            yield(host.substring(i + 1))
            i = host.indexOf('.', i + 1)
        }
    }

    /** True when this URL is on a blocked ad host and is not an allowed host. */
    fun shouldBlock(ctx: Context, url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (host.isEmpty() || isAllowedHost(host)) return false
        val h = hosts(ctx)
        val parts = suffixes(host).toList()
        if (parts.any { it in h.allow }) return false
        return parts.any { it in h.block }
    }
}
