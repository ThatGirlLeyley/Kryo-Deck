package to.kryo.kryodeck

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream
import java.net.URL

/**
 * The browser check for an install. kryo.to sometimes wants Cloudflare's
 * Turnstile check before it makes a download link. Only a browser page can
 * pass it, so this opens kryo.to's game page in a WebView with the account
 * cookie. When the page starts the download, the WebView gives us the signed
 * link from dl.kryo.to (`/d/...`), and install() downloads and unpacks it.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InstallBrowserDialog(
    ctx: Context,
    slug: String,
    title: String,
    pageUrl: String,
    onLink: (String) -> Unit,
    onClose: () -> Unit,
) {
    val token = remember { KryotoAccount.token(ctx) }
    val blockAds = remember { AdBlock.isEnabled(ctx) }
    var status by remember { mutableStateOf("Loading kryo.to...") }
    // True after the window bounced back from an ad page, so the message can be shown.
    var adClosed by remember { mutableStateOf(false) }
    // The page and the download listener can report the same link; send it once.
    val sentLink = remember { booleanArrayOf(false) }
    fun sendLink(u: String) {
        if (!sentLink[0]) {
            sentLink[0] = true
            onLink(u)
        }
    }

    fun isFileLink(url: String): Boolean {
        return try {
            val u = URL(url)
            u.protocol == "https" && (u.host == "kryo.to" || u.host.endsWith(".kryo.to")) && u.path.startsWith("/d/")
        } catch (e: Exception) {
            false
        }
    }

    // Ad links (market://, intent://, ...) must not leave the app.
    fun isWebUrl(url: String): Boolean {
        return try {
            val p = URL(url).protocol
            p == "http" || p == "https"
        } catch (e: Exception) {
            false
        }
    }

    fun isKryotoPage(url: String): Boolean {
        return try {
            val u = URL(url)
            u.protocol == "https" && (u.host == "kryo.to" || u.host.endsWith(".kryo.to"))
        } catch (e: Exception) {
            false
        }
    }

    // An ad page must never stay open: load the kryo.to game page fresh and say so.
    // A fresh load (not goBack) clears any leftover modal or blur from the page.
    fun bounceFromAd(view: WebView?) {
        adClosed = true
        status = "Ad closed. Back on the kryo.to game page. Tap Download again."
        if (view == null) return
        try {
            view.stopLoading()
            view.clearHistory()
            view.loadUrl(pageUrl)
        } catch (_: Exception) {}
    }

    val web = remember {
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setCookie("https://kryo.to", "kryo_session=$token; Path=/; Secure; HttpOnly")
                flush()
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val u = request?.url?.toString()
                    // Block only a main page on a blocked ad host. Page files (frames, scripts,
                    // images) must load: kryo.to's own Download click shows an ad overlay, and
                    // cutting its files leaves the page blurred with no way to close the ad.
                    if (blockAds && u != null && request?.isForMainFrame == true && AdBlock.shouldBlock(ctx, u)) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url?.toString() ?: return false
                    if (isFileLink(u)) {
                        sendLink(u)
                        return true
                    }
                    if (!isWebUrl(u)) return true
                    val mainFrame = request.isForMainFrame
                    if (blockAds && AdBlock.shouldBlock(ctx, u)) {
                        // Blocked ad file: a frame gets an empty answer; the main page goes back.
                        if (mainFrame) bounceFromAd(view)
                        return true
                    }
                    // The main page left kryo.to (an ad page or another site): go back by itself.
                    if (mainFrame && !isKryotoPage(u)) {
                        bounceFromAd(view)
                        return true
                    }
                    return false
                }

                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    if (url == null) return false
                    if (isFileLink(url)) {
                        sendLink(url)
                        return true
                    }
                    if (!isWebUrl(url)) return true
                    if (!isKryotoPage(url)) {
                        bounceFromAd(view)
                        return true
                    }
                    return false
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (isKryotoPage(url ?: "")) {
                        status = if (adClosed) {
                            adClosed = false
                            "Ad closed. Back on the kryo.to game page. Tap Download again."
                        } else {
                            "Tap Download. kryo.to's first click may open an ad: close the ad (Back), then tap Download again."
                        }
                    } else if (url == null || url.startsWith("about:") || url.startsWith("data:")) {
                        // A blank blocked frame, not a page.
                    } else {
                        // Landed on an ad or another page: go back to the game page by itself.
                        bounceFromAd(view)
                    }
                }
            }
            setDownloadListener { url, _, _, _, _ ->
                if (isFileLink(url)) sendLink(url)
            }
            loadUrl(pageUrl)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            try {
                web.stopLoading()
                web.destroy()
            } catch (_: Exception) {}
        }
    }

    Dialog(
        // Back goes back in the page if there is an earlier page. It never
        // closes this window, so a Back tap cannot cancel the install by mistake.
        onDismissRequest = {
            val canGoBack = try { web.canGoBack() } catch (e: Exception) { false }
            if (canGoBack) {
                web.goBack()
            } else {
                status = "No earlier page to go back to. Close the ad on the page, or tap Close at the top to cancel."
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            BlockTabKeysWhileOpen()
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp),
            ) {
                // Close stays at the top, so the phone's bottom bar cannot hide it.
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Download $title",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onClose) { Text("Close") }
                }
                Text(
                    "kryo.to wants a browser check for this download. Tap Download on the page below. " +
                        "kryo.to's first click opens an ad: if an ad page opens, Kryodeck closes it and goes " +
                        "back to the game page by itself. Tap Download again. When the file starts, " +
                        "Kryodeck downloads it, checks it and installs it.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    status,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                )
                AndroidView(factory = { web }, modifier = Modifier.weight(1f).fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(
                    "Game: $slug",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
