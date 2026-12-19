package to.kryo.kryodeck

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
    var roots = function(){
      var out = [document];
      var add = function(root){
        try {
          var els = root.querySelectorAll('*');
          for (var i = 0; i < els.length; i++) {
            if (els[i].shadowRoot) { out.push(els[i].shadowRoot); add(els[i].shadowRoot); }
          }
        } catch(e){}
      };
      add(document);
      return out;
    };
    var each = function(sel, fn){
      var rs = roots();
      for (var k = 0; k < rs.length; k++) {
        var els;
        try { els = rs[k].querySelectorAll(sel); } catch(e){ continue; }
        for (var i = 0; i < els.length; i++) fn(els[i]);
      }
    };
    // kryo.to's own dialog uses .kryo-modal-backdrop (the download box).
    var modalSel = '[class*="kryo-modal"],[class*="backdrop-blur"],[style*="blur"],dialog[open]';
    var overlaySel = '[role="dialog"],[aria-modal="true"],dialog[open],' + modalSel + ',[data-state="open"][class*="fixed"]';
    var unblur = function(){
      each(modalSel, function(el){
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
      });
    };
    var adOpen = function(){
      var open = false;
      each(overlaySel, function(el){
        if (open) return;
        var st = getComputedStyle(el);
        if (st.display !== 'none' && st.visibility !== 'hidden' && big(el)) open = true;
      });
      return open;
    };
    var closeAd = function(){
      var open = adOpen();
      unblur();
      var closed = false;
      each('[role="dialog"] button,[role="dialog"] a,[aria-modal="true"] button,[aria-modal="true"] a,dialog[open] button,dialog[open] a,[class*="kryo-modal"] button,[class*="kryo-modal"] a,[class*="backdrop-blur"] button,[class*="backdrop-blur"] a,[style*="blur"] button,[style*="blur"] a', function(b){
        if (closed) return;
        var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '')).toLowerCase();
        var text = (b.textContent || '').trim().toLowerCase();
        if (label.indexOf('close') >= 0 || label.indexOf('dismiss') >= 0 ||
            text === 'x' || text === '\u00d7' || text === '\u2715' || text === 'close' ||
            text === 'skip' || text === 'skip ad' || text === 'continue' ||
            text === 'no thanks' || text === 'close ad') {
          b.click();
          closed = true;
        }
      });
      if (!closed) {
        // No close button: hide the blurring backdrop layer so the page works again.
        each(modalSel, function(o){
          if (closed) return;
          var st = getComputedStyle(o);
          var bf = o.__kryoOrigBf || st.backdropFilter || st.webkitBackdropFilter || '';
          if (big(o) && bf && bf.indexOf('blur') >= 0) {
            o.style.setProperty('display', 'none', 'important');
            closed = true;
          }
        });
      }
      if (closed) return 'true';
      return open ? 'open' : 'false';
    };
    // kryo.to's download box sets max-height: 90svh. This WebView reports 0 for
    // svh, so the box collapses to its 2 px border. Remove that limit inline
    // (important) so the box gets its full height; the backdrop can scroll.
    var fixPanels = function(){
      var bds = document.querySelectorAll('.kryo-modal-backdrop');
      for (var i = 0; i < bds.length; i++) {
        bds[i].style.setProperty('overflow-y', 'auto', 'important');
      }
      var ps = document.querySelectorAll('.kryo-modal-panel');
      for (var j = 0; j < ps.length; j++) {
        ps[j].style.setProperty('max-height', 'none', 'important');
        ps[j].style.setProperty('height', 'auto', 'important');
        ps[j].style.setProperty('overflow', 'visible', 'important');
      }
      return ps.length;
    };
    fixPanels();
    if (!window.__kryoPanelTimer) window.__kryoPanelTimer = setInterval(fixPanels, 700);
    // No timer and no automatic unblur: the page is left as kryo.to made it.
    // Back calls closeAd(), which unblurs and closes the overlay.
    window.__kryoAdTool = { unblur: unblur, closeAd: closeAd, fixPanels: fixPanels };
  } catch(e){}
})()"""

/**
 * kryo.to's download box (.kryo-modal-panel) limits its height with
 * max-height: 90svh. In this WebView that limit came out as 0: the panel
 * collapsed to its 2 px border, so the box looked like a thin line and its
 * buttons sat below the screen. This style gives the panel a real height
 * limit (vh) and lets the backdrop scroll when the box is taller than the
 * screen.
 */
private const val MODAL_CSS_JS = """(function(){
  try {
    if (document.getElementById('kryo-deck-modal-css')) return;
    var s = document.createElement('style');
    s.id = 'kryo-deck-modal-css';
    s.textContent = '.kryo-modal-panel{max-height:86vh !important;height:auto !important;}' +
      '.kryo-modal-backdrop{overflow-y:auto !important;} ' +
      '.kryo-modal-backdrop > .kryo-modal-panel{flex-shrink:0 !important;}';
    (document.head || document.documentElement).appendChild(s);
  } catch(e){}
})()"""

/**
 * Reports what the WebView page holds: the address, and the elements that blur
 * the page, sit fixed over it, are dialogs, frames or buttons. It also reads
 * open shadow roots (many ad scripts build their overlay there), the elements
 * on top at the screen center, and the last page change that added an element.
 * The download window shows this text so the page and its ad overlay can be
 * seen without guessing. Read-only: it does not change the page.
 */
private const val PROBE_JS = """(function(){
  try {
    var vw = window.innerWidth, vh = window.innerHeight;
    var desc = function(el){
      var st = getComputedStyle(el);
      var r = el.getBoundingClientRect();
      var cls = (el.getAttribute('class') || '').split(/\s+/).join(' ').trim().slice(0, 110);
      var id = el.id ? ('#' + el.id) : '';
      var bf = el.__kryoOrigBf || st.backdropFilter || st.webkitBackdropFilter || '';
      var fl = el.__kryoOrigFilter || st.filter || '';
      var txt = (el.textContent || '').split(/\s+/).join(' ').trim().slice(0, 40);
      return '<' + el.tagName.toLowerCase() + id + (cls ? ' class="' + cls + '"' : '') + '> pos=' + st.position +
        ' z=' + st.zIndex + ' disp=' + st.display + ' op=' + st.opacity +
        ' bf=' + bf + ' filter=' + fl + ' ' + Math.round(r.width) + 'x' + Math.round(r.height) +
        '@' + Math.round(r.left) + ',' + Math.round(r.top) + (txt ? ' "' + txt + '"' : '');
    };
    // Record elements added to the page after this script starts (ad nodes).
    if (!window.__kryoAdded) {
      window.__kryoAdded = [];
      try {
        var mo = new MutationObserver(function(list){
          for (var i = 0; i < list.length; i++) {
            var nodes = list[i].addedNodes;
            for (var j = 0; j < nodes.length; j++) {
              var n = nodes[j];
              if (!n || n.nodeType !== 1) continue;
              var t = n.tagName;
              if (t === 'SCRIPT' || t === 'STYLE' || t === 'LINK' || t === 'META') continue;
              var st = n.getAttribute('style') || '';
              var line = '<' + t.toLowerCase() + (n.id ? '#' + n.id : '') +
                ((n.getAttribute('class') || '').trim() ? ' class="' + (n.getAttribute('class') || '').slice(0, 90) + '"' : '') +
                (st ? ' style="' + st.slice(0, 90) + '"' : '') +
                ' ' + Math.round(n.getBoundingClientRect().width) + 'x' + Math.round(n.getBoundingClientRect().height) +
                ' @' + new Date().toTimeString().slice(0, 8);
              window.__kryoAdded.push(line);
              if (window.__kryoAdded.length > 14) window.__kryoAdded.shift();
            }
          }
        });
        mo.observe(document.documentElement, { childList: true, subtree: true });
      } catch(e){}
    }
    var all = [];
    var collect = function(root){
      try {
        var els = root.querySelectorAll('*');
        for (var i = 0; i < els.length; i++) {
          var e = els[i];
          all.push(e);
          if (e.shadowRoot) collect(e.shadowRoot);
        }
      } catch(e){}
    };
    if (document.body) { all.push(document.body); collect(document.body); }
    var out = [];
    out.push('URL: ' + location.href);
    out.push('TITLE: ' + (document.title || '').slice(0, 80));
    out.push('VIEW: ' + vw + 'x' + vh + ' state=' + document.readyState + ' vis=' + document.visibilityState + ' scrollY=' + Math.round(window.scrollY));
    try {
      var svhT = document.createElement('div');
      svhT.style.cssText = 'position:absolute;visibility:hidden;height:90svh;width:1px';
      (document.body || document.documentElement).appendChild(svhT);
      out.push('SVH90: ' + getComputedStyle(svhT).height);
      svhT.parentNode.removeChild(svhT);
    } catch(e){ out.push('SVH90 error: ' + e); }
    var body = document.body;
    if (body) {
      out.push('BODY: class="' + (body.getAttribute('class') || '').slice(0, 100) + '" style="' + (body.getAttribute('style') || '').slice(0, 100) + '"');
      out.push('HTML: class="' + (document.documentElement.getAttribute('class') || '').slice(0, 100) + '" style="' + (document.documentElement.getAttribute('style') || '').slice(0, 100) + '"');
    }
    var blur = [], fixed = [], dialogs = [], frames = [], btns = [];
    var overlayOn = false;
    for (var k = 0; k < all.length; k++) {
      var el = all[k];
      var tag = el.tagName;
      if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'META' || tag === 'LINK' || tag === 'HEAD') continue;
      var st = getComputedStyle(el);
      var cls = el.getAttribute('class') || '';
      var bf = el.__kryoOrigBf || st.backdropFilter || st.webkitBackdropFilter || '';
      var fl = el.__kryoOrigFilter || st.filter || '';
      var r = el.getBoundingClientRect();
      var area = r.width * r.height;
      var shown = st.display !== 'none' && st.visibility !== 'hidden' && st.opacity !== '0';
      var inShadow = !!el.getRootNode && el.getRootNode() !== document && el.getRootNode().host !== undefined;
      if ((bf.indexOf('blur') >= 0 || fl.indexOf('blur') >= 0) && blur.length < 6) blur.push((inShadow ? '[shadow] ' : '') + desc(el));
      else if (/blur|backdrop/i.test(cls) && blur.length < 6 && !inShadow) { /* skip normal page pills unless computed blur differs */ }
      var isOverlay = /dialog|modal|overlay|popup|backdrop|fixed|lightbox|interstitial|promo|upsell|advert/i.test(cls) || el.getAttribute('role') === 'dialog' || el.getAttribute('aria-modal') === 'true' || tag === 'DIALOG';
      var zi = parseInt(st.zIndex, 10);
      if (st.position === 'fixed' && shown && area > vw * vh * 0.05) {
        if (fixed.length < 14) fixed.push(desc(el));
        if (zi >= 100 && area > vw * vh * 0.5 && !inShadow) overlayOn = true;
      }
      if (inShadow && shown && area > vw * vh * 0.25 && (st.position === 'fixed' || st.position === 'absolute')) {
        if (fixed.length < 14) fixed.push('[shadow] ' + desc(el));
        overlayOn = true;
      }
      if (isOverlay && shown && area > vw * vh * 0.05 && dialogs.length < 10) {
        dialogs.push((inShadow ? '[shadow] ' : '') + desc(el));
        if (tag === 'DIALOG' || zi >= 100) overlayOn = true;
      }
      if (tag === 'IFRAME' && frames.length < 6) {
        frames.push('<iframe src="' + ((el.getAttribute('src') || '').slice(0, 160)) + '" ' + Math.round(r.width) + 'x' + Math.round(r.height) + '@' + Math.round(r.left) + ',' + Math.round(r.top) + ' disp=' + st.display + '>');
        if (shown && area > vw * vh * 0.3) overlayOn = true;
      }
      if ((tag === 'BUTTON' || tag === 'A' || el.getAttribute('role') === 'button') && btns.length < 60) {
        var bt = (el.textContent || '').split(/\s+/).join(' ').trim().slice(0, 20);
        var al = (el.getAttribute('aria-label') || '').slice(0, 30);
        if (shown && r.width > 4 && r.height > 4) {
          btns.push((inShadow ? '[shadow] ' : '') + tag.toLowerCase() + ' "' + bt + '" aria="' + al + '" ' + Math.round(r.width) + 'x' + Math.round(r.height) + '@' + Math.round(r.left) + ',' + Math.round(r.top));
        }
      }
    }
    out.push('--- KRYO MODAL');
    var mods = document.querySelectorAll('[class*="kryo-modal"]');
    if (mods.length === 0) out.push('(none)');
    for (var m = 0; m < mods.length && m < 4; m++) {
      var mo = mods[m];
      var mr = mo.getBoundingClientRect();
      var mst = getComputedStyle(mo);
      out.push('MODAL ' + m + ': ' + desc(mo) + ' maxH=' + mst.maxHeight + ' h=' + mst.height + ' overflow=' + mst.overflowY);
      out.push('  TEXT: ' + (mo.textContent || '').split(/\s+/).join(' ').trim().slice(0, 300));
      var inner = mo.querySelectorAll('*');
      for (var q = 0; q < inner.length && q < 80; q++) {
        var ie = inner[q];
        var ir = ie.getBoundingClientRect();
        var ist = getComputedStyle(ie);
        var isClick = ie.tagName === 'BUTTON' || ie.tagName === 'A' || ie.getAttribute('role') === 'button' || ie.tagName === 'INPUT';
        if (isClick || ir.height < 3 && ir.width < 3) {
          out.push('  ' + desc(ie) + (ie.tagName === 'A' ? ' href=' + (ie.getAttribute('href') || '').slice(0, 80) : '') +
            ' aria-hidden=' + ie.getAttribute('aria-hidden') + ' overflow=' + ist.overflow + ' childH=' + (ie.scrollHeight || 0));
        }
      }
    }
    out.push('--- ON TOP AT CENTER');
    try {
      var top = document.elementsFromPoint(Math.round(vw / 2), Math.round(vh / 2));
      for (var t = 0; t < top.length && t < 5; t++) out.push((t === 0 ? '> ' : '  ') + desc(top[t]));
      if (top.length && getComputedStyle(top[0]).position === 'fixed' && top[0].getBoundingClientRect().height > vh * 0.6) overlayOn = true;
    } catch(e){ out.push('center error: ' + e); }
    out.push('--- BLUR (' + blur.length + ')'); out = out.concat(blur);
    out.push('--- FIXED (' + fixed.length + ')'); out = out.concat(fixed);
    out.push('--- DIALOG/OVERLAY (' + dialogs.length + ')'); out = out.concat(dialogs);
    out.push('--- IFRAMES (' + frames.length + ')'); out = out.concat(frames);
    out.push('--- BUTTONS/VISIBLE (' + btns.length + ')'); out = out.concat(btns);
    out.push('--- ADDED NODES (' + window.__kryoAdded.length + ')'); out = out.concat(window.__kryoAdded);
    var cur = out.join('\n');
    if (window.__kryoSnap && window.__kryoSnap.on) cur += '\n\n=== LAST SNAPSHOT WITH OVERLAY ===\n' + window.__kryoSnap.text;
    if (overlayOn && cur !== (window.__kryoSnap ? window.__kryoSnap.text : '')) {
      window.__kryoSnap = { on: true, text: out.join('\n') };
    }
    return cur;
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
    // True after Back closed an ad overlay, so the message can be shown.
    var adClosed by remember { mutableStateOf(false) }
    // Set after an ad was sent to the phone's browser, so the message can be shown.
    var adInBrowser by remember { mutableStateOf(false) }
    // The page and the download listener can report the same link; send it once.
    val sentLink = remember { booleanArrayOf(false) }
    // Live page report, shown when "Report" is tapped. The WebView keeps its
    // full size while the report is closed, so the page layout is normal.
    var diag by remember { mutableStateOf("") }
    var consoleLog by remember { mutableStateOf("") }
    var showReport by remember { mutableStateOf(false) }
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

    // Opens an ad or other site in the phone's own browser. The kryo.to game
    // page stays open in this window, so its state and download click are kept.
    fun openExternal(url: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(i)
            adInBrowser = true
            status = "Ad opened in your browser. Come back to Kryodeck and tap Download again."
        } catch (e: Exception) {
            status = "No browser could open the ad. Tap Download again."
        }
    }

    // A main page that leaves kryo.to is an ad or another site. It never loads
    // here: it goes to the phone's browser, and this window stays on kryo.to.
    fun handleNavigation(url: String): Boolean {
        if (isFileLink(url)) {
            sendLink(url)
            return true
        }
        if (!isWebUrl(url)) return true
        if (!isKryotoPage(url)) {
            openExternal(url)
            return true
        }
        return false
    }

    val web = remember {
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.setSupportMultipleWindows(false)
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setCookie("https://kryo.to", "kryo_session=$token; Path=/; Secure; HttpOnly")
                flush()
            }
            webChromeClient = object : WebChromeClient() {
                // Never open an ad in a second WebView window.
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                    return false
                }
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
                    // Only page files are blocked here. A main-page navigation to an ad
                    // host is handled in shouldOverrideUrlLoading and goes to the browser.
                    val u = request?.url?.toString()
                    if (blockAds && u != null && request?.isForMainFrame != true && AdBlock.shouldBlock(ctx, u)) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url?.toString() ?: return false
                    return handleNavigation(u)
                }

                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    if (url == null) return false
                    return handleNavigation(url)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (isKryotoPage(url ?: "")) {
                        // Fix the download box height and install the Back helper.
                        try { view?.evaluateJavascript(MODAL_CSS_JS, null) } catch (_: Exception) {}
                        try { view?.evaluateJavascript(AD_FIX_JS, null) } catch (_: Exception) {}
                        status = when {
                            adInBrowser -> "Ad opened in your browser. Come back to Kryodeck and tap Download again."
                            adClosed -> {
                                adClosed = false
                                "Back on the kryo.to game page. Tap Download again."
                            }
                            else ->                             "Tap Download, then tap Download in kryo.to's download box. An ad opens in your browser, not here. Close it and come back. Press Back to close the box."
                        }
                    } else if (url == null || url.startsWith("about:") || url.startsWith("data:")) {
                        // A blank page, not a site page.
                    } else {
                        // A redirect that bypassed handleNavigation: send it to the browser.
                        openExternal(url)
                        try {
                            view?.stopLoading()
                            view?.clearHistory()
                            view?.loadUrl(pageUrl)
                        } catch (_: Exception) {}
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

    val reportText = (if (diag.isBlank()) "Waiting for the page..." else diag) + consoleLog

    Dialog(
        // Back closes an open ad first and goes back to the game page. Only
        // when the game page is open with no ad does Back cancel the install.
        onDismissRequest = {
            if (showReport) {
                showReport = false
            } else {
                val current = try { web.url } catch (e: Exception) { null }
                if (current != null && current.startsWith("http") && !isKryotoPage(current)) {
                    // A redirect let an ad page load: send it to the browser and reload the game page.
                    openExternal(current)
                    try {
                        web.stopLoading()
                        web.clearHistory()
                        web.loadUrl(pageUrl)
                    } catch (_: Exception) {}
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
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            BlockTabKeysWhileOpen()
            Box(Modifier.fillMaxSize()) {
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
                        OutlinedButton(onClick = { showReport = true }) { Text("Report") }
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(onClick = onClose) { Text("Close") }
                    }
                    Text(
                        "kryo.to wants a browser check for this download. The page is the desktop site, " +
                            "shrunk to fit. Tap Download on the page, then tap Download in kryo.to's download " +
                            "box. An ad opens in your web browser, not here. Close the browser and come back " +
                            "to Kryodeck, then tap Download again. When the file starts, " +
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
                    Text(
                        "Game: $slug",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (showReport) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        Column(
                            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Page report",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(onClick = {
                                    try {
                                        val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cb.setPrimaryClip(ClipData.newPlainText("Kryodeck page report", reportText))
                                    } catch (_: Exception) {}
                                }) { Text("Copy") }
                                Spacer(Modifier.width(6.dp))
                                OutlinedButton(onClick = { showReport = false }) { Text("Back to page") }
                            }
                            Text(
                                "Use Copy while the ad is on screen. It also keeps the last report that had an overlay.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                            )
                            SelectionContainer {
                                Text(
                                    reportText,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
