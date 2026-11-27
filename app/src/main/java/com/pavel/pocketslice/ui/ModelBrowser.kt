package com.pavel.pocketslice.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.ui.theme.BambuColors
import java.net.HttpURLConnection
import java.net.URL

/** Model sites the app can browse; downloads from them land on the plate. */
data class ModelSite(val name: String, val url: String, val tagline: String, val color: Color)

val modelSites = listOf(
    ModelSite("MakerWorld", "https://makerworld.com/en", "Bambu Lab's library, with print profiles", Color(0xFF00AE42)),
    ModelSite("Printables", "https://www.printables.com", "Prusa's community library", Color(0xFFFA6831)),
    ModelSite("Thingiverse", "https://www.thingiverse.com", "The original model library", Color(0xFF248BFB)),
)

/** Home-screen panel with the three model libraries. */
@Composable
fun ModelSitesPanel(vm: AppViewModel) {
    Panel("Find models") {
        modelSites.forEach { site ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp).background(BambuColors.PanelRaised, RoundedCornerShape(8.dp))
                    .clickable { vm.openModelSite(site.url) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(32.dp).background(site.color, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                    Text(site.name.take(1), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(site.name, fontSize = 15.sp)
                    Text(site.tagline, fontSize = 11.sp, color = BambuColors.TextDim)
                }
            }
        }
        Text("Tap Download on any model and it opens here, ready to slice. ZIP downloads are unpacked automatically.",
            fontSize = 11.sp, color = BambuColors.TextDim, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Full-screen browser for the model libraries. Downloads of STL / 3MF / ZIP go straight to the plate. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ModelBrowser(state: UiState, vm: AppViewModel) {
    val start = state.browserUrl ?: return
    var web by remember { mutableStateOf<WebView?>(null) }
    var title by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    // MakerWorld's phone site only offers the raw STL files; its desktop page has "Download 3MF" with the
    // print-ready model and the designer's settings. So MakerWorld opens as the desktop site by default.
    var desktop by remember { mutableStateOf(start.contains("makerworld", true)) }
    var mobileUa by remember { mutableStateOf<String?>(null) }
    val uri = LocalUriHandler.current
    fun applyUa(w: WebView) {
        val phone = mobileUa ?: w.settings.userAgentString.replace("; wv", "").replace(Regex("Version/\\S+ "), "").also { mobileUa = it }
        w.settings.userAgentString = if (desktop) DESKTOP_UA else phone
        w.settings.loadWithOverviewMode = true
        w.settings.useWideViewPort = true
    }

    Dialog(onDismissRequest = vm::closeModelSite, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { if (web?.canGoBack() == true) web?.goBack() else vm.closeModelSite() }
        Column(Modifier.fillMaxSize().background(BambuColors.Background).safeDrawingPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().background(BambuColors.Panel).padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::closeModelSite) { Icon(Icons.Default.Close, "Close") }
                IconButton(onClick = { web?.goBack() }, enabled = canBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text(title.ifEmpty { "Loading…" }, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                IconButton(onClick = { web?.let { desktop = !desktop; applyUa(it); it.reload() } }) {
                    Icon(if (desktop) Icons.Default.Computer else Icons.Default.PhoneAndroid,
                        if (desktop) "Desktop site (tap for phone site)" else "Phone site (tap for desktop site)",
                        tint = if (desktop) BambuColors.Green else BambuColors.TextDim)
                }
                IconButton(onClick = { web?.reload() }) { Icon(Icons.Default.Refresh, "Reload") }
                IconButton(onClick = { web?.url?.let { uri.openUri(it) } }) { Icon(Icons.Default.OpenInBrowser, "Open in browser") }
            }
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp),
                color = BambuColors.Green)
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.setSupportMultipleWindows(false)
                    // Look like normal Chrome: some sites (Google sign-in prompts, consent tools) break
                    // or hide their pop-ups when they see the WebView marker "; wv".
                    applyUa(this)
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)   // site logins (MakerWorld, Printables)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val u = request.url.toString()
                            // direct links to model files: import instead of navigating
                            if (Regex("\\.(stl|3mf|zip)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(u)) {
                                download(vm, u, null, view.settings.userAgentString, siteName(view.url)); return true
                            }
                            // "Open in Bambu Studio" (bambustudioopen://...): the link carries the 3MF's address - import it here
                            if (u.startsWith("bambustudio", true) || u.startsWith("orcaslicer", true)) {
                                val inner = java.net.URLDecoder.decode(u, "UTF-8").let { d -> d.substring(d.indexOf("http").coerceAtLeast(0)) }
                                if (inner.startsWith("http")) download(vm, inner, null, view.settings.userAgentString, siteName(view.url))
                                return true
                            }
                            return !(u.startsWith("http://") || u.startsWith("https://"))
                        }
                        override fun onPageFinished(view: WebView, url: String) {
                            canBack = view.canGoBack(); title = view.title.orEmpty()
                            view.evaluateJavascript(UNBLOCK_JS, null)
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, p: Int) { progress = p }
                        override fun onReceivedTitle(view: WebView, t: String?) { title = t.orEmpty() }
                    }
                    setDownloadListener { url, userAgent, contentDisposition, mime, _ ->
                        download(vm, url, URLUtil.guessFileName(url, contentDisposition, mime), userAgent, siteName(this.url))
                    }
                    loadUrl(start)
                    web = this
                }
            }, onRelease = { it.destroy() })
        }
    }
}

/** Fetches a file with the browser's cookies (needed for logged-in downloads) and imports it. */
private fun download(vm: AppViewModel, url: String, guessedName: String?, userAgent: String, source: String) {
    var name = guessedName ?: url.substringBefore('?').substringAfterLast('/').ifEmpty { "model.stl" }
    name = java.net.URLDecoder.decode(name, "UTF-8").replace(Regex("[^A-Za-z0-9._ -]"), "_")
    vm.importDownload(name, source) {
        var target = url
        repeat(5) {   // follow redirects (CDNs, signed URLs)
            val c = (URL(target).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000; readTimeout = 60000
                setRequestProperty("User-Agent", userAgent)
                CookieManager.getInstance().getCookie(target)?.let { setRequestProperty("Cookie", it) }
            }
            try {
                val code = c.responseCode
                if (code in 300..399) { target = URL(URL(target), c.getHeaderField("Location")).toString(); return@repeat }
                if (code !in 200..299) throw java.io.IOException("the site answered HTTP $code - try logging in first")
                if (c.contentLengthLong > 300L * 1024 * 1024) throw java.io.IOException("file is larger than 300 MB")
                return@importDownload c.inputStream.use { it.readBytes() }
            } finally { c.disconnect() }
        }
        throw java.io.IOException("too many redirects")
    }
}

/**
 * Removes page overlays that dim the page but show nothing and swallow every tap - what
 * Google's "Sign in with Google" prompt and some cookie tools leave behind inside a WebView
 * (Printables). Real dialogs with text or buttons are kept. Runs for a while after each page
 * load because the overlays arrive late.
 */
private const val UNBLOCK_JS = """
(function () {
  if (window.__psUnblock) return; window.__psUnblock = true;
  var css = document.createElement('style');
  css.textContent = '#credential_picker_container,#credential_picker_iframe,iframe[src*="accounts.google.com/gsi"]{display:none!important}';
  (document.head || document.documentElement).appendChild(css);
  function visibleContent(el) {
    if ((el.innerText || '').trim().length > 2) return true;
    var kids = el.querySelectorAll('iframe,img,input,button,a,svg,video,canvas');
    for (var i = 0; i < kids.length; i++) { var r = kids[i].getBoundingClientRect(); if (r.width > 8 && r.height > 8) return true; }
    return false;
  }
  function sweep() {
    var W = window.innerWidth, H = window.innerHeight;
    document.querySelectorAll('dialog[open]').forEach(function (d) {
      var r = d.getBoundingClientRect(); if (r.width < 2 || r.height < 2 || !visibleContent(d)) { try { d.close(); } catch (e) {} }
    });
    var all = document.body ? document.body.querySelectorAll('*') : [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i], st = getComputedStyle(el);
      if (st.position !== 'fixed' || st.display === 'none' || st.pointerEvents === 'none') continue;
      var r = el.getBoundingClientRect();
      if (r.width < W * 0.9 || r.height < H * 0.9) continue;
      if (!visibleContent(el)) el.style.setProperty('display', 'none', 'important');
    }
    if (document.body && getComputedStyle(document.body).overflow === 'hidden' &&
        !document.querySelector('dialog[open]')) document.body.style.overflow = '';
  }
  var n = 0, t = setInterval(function () { sweep(); if (++n > 20) clearInterval(t); }, 1000);
  sweep();
})();
"""

/** "makerworld.com" → "MakerWorld", for the history on the Home tab. */
private fun siteName(pageUrl: String?): String {
    val host = runCatching { java.net.URI(pageUrl ?: "").host }.getOrNull().orEmpty().removePrefix("www.")
    return when {
        host.contains("makerworld") -> "MakerWorld"
        host.contains("printables") -> "Printables"
        host.contains("thingiverse") -> "Thingiverse"
        else -> host.ifEmpty { "Web" }
    }
}

/** Desktop Chrome, so sites show their full download options (MakerWorld: "Download 3MF"). */
private const val DESKTOP_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
