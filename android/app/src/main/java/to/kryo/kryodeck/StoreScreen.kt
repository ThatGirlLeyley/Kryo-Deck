package to.kryo.kryodeck

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** The kryo.to store, shown inside the app. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StoreScreen() {
    var view by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }

    BackHandler(enabled = canGoBack) { view?.goBack() }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun doUpdateVisitedHistory(v: WebView?, url: String?, isReload: Boolean) {
                        canGoBack = v?.canGoBack() == true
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
                loadUrl("https://kryo.to")
                view = this
            }
        },
    )

    DisposableEffect(Unit) {
        onDispose {
            view?.destroy()
            view = null
        }
    }
}
