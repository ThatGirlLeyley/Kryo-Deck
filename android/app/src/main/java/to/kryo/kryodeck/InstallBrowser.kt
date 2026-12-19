package to.kryo.kryodeck

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream
import java.net.URL
import kotlinx.coroutines.delay
import org.json.JSONTokener

/**
 * Runs inside the kryo.to page. It removes blur that an ad overlay puts on the
 * page, and closes that overlay when the person presses Back.
 * closeAd() returns 'true' (closed or backdrop hidden), 'open' (overlay still
 * there) or 'false' (no ad overlay found).
 */
private const val AD_FIX_JS = """(function(){
  try {
    var big = function(el){
      try {
        var r = el.getBoundingClientRect();
        return r.width > window.innerWidth * 0.6 && r.height > window.innerHeight * 0.35;
      } catch(e){ return false; }
    };
    var overlaySel = '[role="dialog"],[aria-modal="true"],[class*="backdrop-blur"],[style*="blur"],[data-state="open"][class*="fixed"]';
    var unblur = function(){
      var els = document.querySelectorAll('[class*="backdrop-blur"],[style*="blur"]');
      for (var i = 0; i < els.length; i++) {
        var el = els[i];
        var st = getComputedStyle(el);
        var bf = st.backdropFilter || st.webkitBackdropFilter || '';
        if (bf && bf !== 'none' && bf.indexOf('blur') >= 0) {
          if (!el.__kryoOrigBf) el.__kryoOrigBf = bf;
          el.style.setProperty('backdrop-filter', 'none', 'important');
          el.style.setProperty('-webkit-backdrop-filter', 'none', 'important');
        }
        if (st.filter && st.filter.indexOf('blur') >= 0) {
          if (!el.__kryoOrigFilter) el.__kryoOrigFilter = st.filter;
          el.style.setProperty('filter', 'none', 'important');
        }
      }
    };
    var adOpen = function(){
      var els = document.querySelectorAll(overlaySel);
      for (var i = 0; i < els.length; i++) {
        var el = els[i];
        var st = getComputedStyle(el);
        if (st.display !== 'none' && st.visibility !== 'hidden' && big(el)) return true;
      }
      return false;
    };
    var closeAd = function(){
      var open = adOpen();
      unblur();
      var closed = false;
      var btns = document.querySelectorAll('[role="dialog"] button,[aria-modal="true"] button,[class*="backdrop-blur"] button,[style*="blur"] button,[class*="backdrop-blur"] a');
      for (var i = 0; i < btns.length; i++) {
        var b = btns[i];
        var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '')).toLowerCase();
        var text = (b.textContent || '').trim().toLowerCase();
        if (label.indexOf('close') >= 0 || label.indexOf('dismiss') >= 0 ||
            text === 'x' || text === '\u00d7' || text === '\u2715' || text === 'close' ||
            text === 'skip' || text === 'skip ad' || text === 'continue' ||
            text === 'no thanks' || text === 'close ad') {
          b.click();
          closed = true;
          break;
        }
      }
      if (!closed) {
        // No close button: hide the blurring backdrop layer so the page works again.
        var layers = document.querySelectorAll('[class*="backdrop-blur"],[style*="blur"]');
        for (var j = 0; j < layers.length; j++) {
          var o = layers[j];
          var st = getComputedStyle(o);
          var bf = st.backdropFilter || st.webkitBackdropFilter || '';
          if (big(o) && bf && bf.indexOf('blur') >= 0) {
            o.style.setProperty('display', 'none', 'important');
            closed = true;
          }
        }
      }
      if (closed) return 'true';
      return open ? 'open' : 'false';
    };
    window.__kryoAdTool = { unblur: unblur, closeAd: closeAd };
    if (!window.__kryoAdTimer) window.__kryoAdTimer = setInterval(unblur, 700);
    unblur();
  } catch(e){}
})()"""

/**
 * Reports what the WebView page holds: the address, and the elements that blur
 * the page, sit fixed over it, are dialogs, frames or buttons. The download
 * window shows this text so the page and its ad overlay can be seen without
 * guessing. Read-only: it does not change the page.
 */
private const val PROBE_JS = """(function(){
  try {
    var out = [];
    var vw = window.innerWidth, vh = window.innerHeight;
    out.push('URL: ' + location.href);
    out.push('TITLE: ' + (document.title || '').slice(0, 80));
    out.push('VIEW: ' + vw + 'x' + vh + ' state=' + document.readyState + ' vis=' + document.visibilityState);
    var body = document.body;
    if (body) {
      out.push('BODY: class="' + (body.getAttribute('class') || '').slice(0, 100) + '" style="' + (body.getAttribute('style') || '').slice(0, 100) + '"');
      out.push('HTML: class="' + (document.documentElement.getAttribute('class') || '').slice(0, 100) + '" style="' + (document.documentElement.getAttribute('style') || '').slice(0, 100) + '"');
    }
    var all = body ? body.querySelectorAll('*') : [];
    var desc = function(el) {
      var st = getComputedStyle(el);
      var r = el.getBoundingClientRect();
      var cls = (el.getAttribute('class') || '').replace(/\s+/g, ' ').trim().slice(0, 110);
      var id = el.id ? ('#' + el.id) : '';
      var bf = el.__kryoOrigBf || st.backdropFilter || st.webkitBackdropFilter || '';
      var fl = el.__kryoOrigFilter || st.filter || '';
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 40);
      return '<' + el.tagName.toLowerCase() + id + (cls ? ' class="' + cls + '"' : '') + '> pos=' + st.position +
        ' z=' + st.zIndex + ' disp=' + st.display + ' op=' + st.opacity +
        ' bf=' + bf + ' filter=' + fl + ' ' + Math.round(r.width) + 'x' + Math.round(r.height) +
        '@' + Math.round(r.left) + ',' + Math.round(r.top) + (txt ? ' "' + txt + '"' : '');
    };
    var blur = [], fixed = [], dialogs = [], frames = [], btns = [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      var tag = el.tagName;
      var st = getComputedStyle(el);
      var cls = el.getAttribute('class') || '';
      var bf = el.__kryoOrigBf || st.backdropFilter || st.webkitBackdropFilter || '';
      var fl = el.__kryoOrigFilter || st.filter || '';
      var r = el.getBoundingClientRect();
      var area = r.width * r.height;
      if ((bf.indexOf('blur') >= 0 || fl.indexOf('blur') >= 0) && blur.length < 6) blur.push(desc(el));
      else if (/blur|backdrop/i.test(cls) && blur.length < 6) blur.push(desc(el));
      var isOverlay = /dialog|modal|overlay|popup|backdrop|fixed|lightbox/i.test(cls) || el.getAttribute('role') === 'dialog' || el.getAttribute('aria-modal') === 'true';
      if (st.position === 'fixed' && area > vw * vh * 0.05 && fixed.length < 10) fixed.push(desc(el));
      if (isOverlay && st.display !== 'none' && area > vw * vh * 0.05 && dialogs.length < 8) dialogs.push(desc(el));
      if (tag === 'IFRAME' && frames.length < 6) {
        frames.push('<iframe src="' + ((el.getAttribute('src') || '').slice(0, 160)) + '" ' + Math.round(r.width) + 'x' + Math.round(r.height) + '@' + Math.round(r.left) + ',' + Math.round(r.top) + ' disp=' + st.display + '>');
      }
      if ((tag === 'BUTTON' || tag === 'A' || el.getAttribute('role') === 'button') && btns.length < 25) {
        var bt = (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 20);
        var al = (el.getAttribute('aria-label') || '').slice(0, 30);
        if (st.display !== 'none' && r.width > 4 && r.height > 4) {
          btns.push(tag.toLowerCase() + ' "' + bt + '" aria="' + al + '" ' + Math.round(r.width) + 'x' + Math.round(r.height) + '@' + Math.round(r.left) + ',' + Math.round(r.top));
        }
      }
    }
    out.push('--- BLUR (' + blur.length + ')'); out = out.concat(blur);
    out.push('--- FIXED (' + fixed.length + ')'); out = out.concat(fixed);
    out.push('--- DIALOG/OVERLAY (' + dialogs.length + ')'); out = out.concat(dialogs);
    out.push('--- IFRAMES (' + frames.length + ')'); out = out.concat(frames);
    out.push('--- BUTTONS/VISIBLE (' + btns.length + ')'); out = out.concat(btns);
    return out.join('\n');
  } catch (e) { return 'PROBE ERROR: ' + e; }
})()"""

/** Decodes the JSON string that evaluateJavascript hands back. */
private fun jsString(raw: String?): String {
    if (raw == null) return ""
    return try {
        val v = JSONTokener(raw).nextValue()
        if (v is String) v else raw
    } catch (e: Exception) {
        raw
    }
}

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
    // Live page report shown at the bottom of the window (address, overlay, buttons).
    var diag by remember { mutableStateOf("") }
    var consoleLog by remember { mutableStateOf("") }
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
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage?): Boolean {
                    val lvl = m?.messageLevel()
                    if (m != null && (lvl == ConsoleMessage.MessageLevel.ERROR || lvl == ConsoleMessage.MessageLevel.WARNING)) {
                        val line = "\n[" + lvl + "] " + (m.message() ?: "") + " @" + (m.sourceId() ?: "").takeLast(50) + ":" + m.lineNumber()
                        consoleLog = (consoleLog + line).takeLast(800)
                    }
                    return false
                }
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
                        // Keep ad overlays from leaving the page blurred.
                        try { view?.evaluateJavascript(AD_FIX_JS, null) } catch (_: Exception) {}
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
    // Refresh the page report while the window is open, so it shows the ad
    // overlay that appears after a Download tap.
    LaunchedEffect(Unit) {
        while (true) {
            try {
                web.evaluateJavascript(PROBE_JS) { raw ->
                    val s = jsString(raw)
                    if (s.isNotBlank()) diag = s
                }
            } catch (_: Exception) {}
            delay(1500)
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
        // Back closes an open ad first and goes back to the game page. Only
        // when the game page is open with no ad does Back cancel the install.
        onDismissRequest = {
            val current = try { web.url } catch (e: Exception) { null }
            if (current != null && current.startsWith("http") && !isKryotoPage(current)) {
                // An ad page or another site is showing: close it and reload the game page.
                bounceFromAd(web)
            } else {
                val js = "(function(){try{return window.__kryoAdTool ? window.__kryoAdTool.closeAd() : 'false'}catch(e){return 'false'}})()"
                try {
                    web.evaluateJavascript(js) { raw ->
                        val res = raw?.trim('"') ?: "false"
                        if (res == "true" || res == "open") {
                            adClosed = true
                            status = "Ad closed. Back on the kryo.to game page. Tap Download again."
                        } else {
                            val canGoBack = try { web.canGoBack() } catch (e: Exception) { false }
                            if (canGoBack) web.goBack() else onClose()
                        }
                    }
                } catch (e: Exception) {
                    onClose()
                }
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
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Page report (for fixing the ad). It updates while the page changes.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = {
                        try {
                            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Kryodeck page report", diag + consoleLog))
                        } catch (_: Exception) {}
                    }) { Text("Copy report", fontSize = 12.sp) }
                }
                SelectionContainer {
                    Text(
                        (if (diag.isBlank()) "Waiting for the page..." else diag) + consoleLog,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().height(170.dp).verticalScroll(rememberScrollState()),
                    )
                }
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
