package to.kryo.kryodeck

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private const val STORE_URL = "https://kryo.to"
private const val STORE_PREFS = "kryodeck"
private const val KEY_LAST_URL = "store_last_url"

/** True for https links on kryo.to or a kryo.to subdomain. */
private fun isKryotoPage(url: String): Boolean {
    return try {
        val u = java.net.URL(url)
        val h = u.host?.lowercase() ?: return false
        u.protocol == "https" && (h == "kryo.to" || h.endsWith(".kryo.to"))
    } catch (e: Exception) {
        false
    }
}

/** The last kryo.to page that was open, or kryo.to itself. */
private fun savedStoreUrl(ctx: android.content.Context): String {
    val v = ctx.getSharedPreferences(STORE_PREFS, android.content.Context.MODE_PRIVATE)
        .getString(KEY_LAST_URL, null)
    return if (v != null && isKryotoPage(v)) v else STORE_URL
}

private fun saveStoreUrl(ctx: android.content.Context, url: String) {
    if (isKryotoPage(url)) {
        ctx.getSharedPreferences(STORE_PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST_URL, url).apply()
    }
}

/** The kryo.to store, shown inside the app. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StoreScreen(ctx: Context) {
    var view by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Reopen the page that was on screen last time, not always the home page.
    val startUrl = remember { savedStoreUrl(ctx) }
    var currentUrl by remember { mutableStateOf(startUrl) }

    BackHandler(enabled = canGoBack) { view?.goBack() }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            // Keep the web view inside its own clipped layer so it cannot draw
            // over the header and tab row above the pager.
            modifier = Modifier.fillMaxSize().graphicsLayer { clip = true },
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(v: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            // Ignore WebView's own error page (about:, data:); it must not hide the message.
                            if (url?.startsWith("http") == true) failed = false
                        }

                        override fun onReceivedError(
                            v: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            // Only the page itself matters; ignore failed images or scripts.
                            if (request?.isForMainFrame == true) failed = true
                        }

                        override fun doUpdateVisitedHistory(v: WebView?, url: String?, isReload: Boolean) {
                            canGoBack = v?.canGoBack() == true
                            if (url != null) {
                                currentUrl = url
                                saveStoreUrl(ctx, url)
                            }
                        }

                        override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                            return open(v, request?.url?.toString() ?: return false)
                        }

                        @Deprecated("Deprecated in Java")
                        override fun shouldOverrideUrlLoading(v: WebView?, url: String?): Boolean {
                            return open(v, url ?: return false)
                        }

                        // Web pages stay in the app; other links (mailto:, intent:, ...) go to the system.
                        private fun open(v: WebView?, url: String): Boolean {
                            if (url.startsWith("http://") || url.startsWith("https://")) return false
                            return try {
                                v?.context?.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                true
                            } catch (e: Exception) {
                                true
                            }
                        }
                    }
                    loadUrl(startUrl)
                    view = this
                }
            },
        )

        if (failed) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "Can't load the store",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Check your internet connection and try again.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
                )
                Button(onClick = {
                    failed = false
                    // Try the page that failed (a store page), not always the home page.
                    view?.loadUrl(currentUrl)
                }) {
                    Text("Retry")
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            view?.destroy()
            view = null
        }
    }
}
