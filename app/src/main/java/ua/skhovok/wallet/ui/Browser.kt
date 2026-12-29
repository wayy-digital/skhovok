package ua.skhovok.wallet.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.*
import androidx.compose.runtime.*
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import ua.skhovok.wallet.data.CardCode
import ua.skhovok.wallet.data.WalletConnect

/**
 * The app's own browser. The page belongs to the app and not to a screen: it can be folded into a strip at the bottom and unfolded
 * again just as it was, with everything typed in it.
 *
 * A site here is a stranger. It gets no bridge to the app's code, no files, no location, and the camera only after a question.
 */
object Browser {
    class Page internal constructor(val view: WebView) {
        var url by mutableStateOf(""); internal set
        var title by mutableStateOf(""); internal set
        var icon by mutableStateOf<Bitmap?>(null); internal set
        /** From 0 to 100; 100 is done. */ var progress by mutableIntStateOf(0); internal set
        var failed by mutableStateOf(false)
        /** The site's process has died; the page can only be loaded anew. */ internal var dead = false
        val host get() = Uri.parse(url).host?.removePrefix("www.") ?: ""
        val name get() = title.ifBlank { host }
    }
    class CameraAsk(val host: String, private val request: PermissionRequest) {
        fun answer(yes: Boolean) { ask = null; runCatching { if (yes) request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else request.deny() } }
        internal fun of(r: PermissionRequest?) = r === request
    }
    class FileAsk(val params: WebChromeClient.FileChooserParams, private val back: ValueCallback<Array<Uri>>) { fun answer(l: Array<Uri>?) { if (file === this) file = null; back.onReceiveValue(l) } }

    /** The page and the windows it has opened; the last one is on top. */
    val pages = mutableStateListOf<Page>()
    val top get() = pages.lastOrNull()
    var open by mutableStateOf(false); private set
    /** How high on the right edge the folded page waits, from 0 to 1. */ var spot by mutableFloatStateOf(.15f)
    var ask by mutableStateOf<CameraAsk?>(null); private set
    var file by mutableStateOf<FileAsk?>(null); private set
    /** Links that are meant for the wallet itself. */ var onOwn: (String) -> Unit = {}
    private var began = ""

    /** Shows the page. The one that is already here is not loaded again. */
    fun go(ctx: Context, url: String): Boolean {
        val a = ctx.activity() ?: return false; if (!url.startsWith("https://")) return false
        if (pages.isNotEmpty() && began == url) { open = true; return true }
        return try { close(); val p = page(a); pages += p; began = url; p.url = url; open = true; p.view.loadUrl(url); true }
        // The system part that shows sites may be missing, turned off or in the middle of its own update.
        catch (e: Exception) { pages.clear(); open = false; false }
    }
    fun fold() { open = false }
    fun unfold() { if (pages.isNotEmpty()) open = true }
    /** One step back: within the site, then out of an extra window, then fold. */
    fun back() { val p = top; when { p == null -> open = false; !p.dead && p.view.canGoBack() -> { p.failed = false; p.view.goBack() }; pages.size > 1 -> drop(p); else -> fold() } }
    fun reload() { val p = top ?: return; val u = p.url
        if (p.dead) { val a = p.view.context.activity(); val i = pages.indexOf(p); if (a != null && i >= 0) { pages[i] = page(a).also { it.url = u; it.view.loadUrl(u) }; free(p) } } else { p.failed = false; if (p.view.url == null) p.view.loadUrl(u) else p.view.reload() } }
    fun close() { open = false; val l = pages.toList(); pages.clear(); began = ""; ask?.answer(false); file?.answer(null); l.forEach { free(it) } }
    /** Everything sites have left on this phone. */
    fun forget() { close(); runCatching { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush(); WebStorage.getInstance().deleteAllData() } }
    private fun drop(p: Page) { pages.remove(p); free(p) }
    // The strip or the page may still be sliding away with this view inside.
    private fun free(p: Page) { Handler(Looper.getMainLooper()).postDelayed({ runCatching { (p.view.parent as? ViewGroup)?.removeView(p.view); p.view.destroy() } }, 700) }

    @SuppressLint("SetJavaScriptEnabled")
    private fun page(a: Activity): Page { val v = WebView(a); val p = Page(v)
        v.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; setSupportMultipleWindows(true); javaScriptCanOpenWindowsAutomatically = false; mediaPlaybackRequiresUserGesture = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false
            allowFileAccess = false; allowContentAccess = false; setGeolocationEnabled(false); mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW; safeBrowsingEnabled = true
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) WebSettingsCompat.setPaymentRequestEnabled(this, true)
        }
        // A bank's page for confirming a payment opens inside the shop's page and keeps cookies of its own.
        CookieManager.getInstance().setAcceptThirdPartyCookies(v, true)
        v.setDownloadListener { url, _, _, _, _ -> outside(a, url) }
        v.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean { val u = r.url.toString()
                if (!r.isForMainFrame && r.url.scheme in web) return false
                return when { WalletConnect.link(u) != null || CardCode.open(u) != null -> { fold(); onOwn(u); true }
                    r.url.scheme == "https" || u == "about:blank" -> false
                    r.url.scheme == "http" -> { view.loadUrl("https" + u.drop(4)); true }
                    // A bank's app, a letter, a call: another app's business, and only after a tap.
                    else -> { if (r.hasGesture() || r.isRedirect) app(a, u); true } } }
            override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) { p.failed = false; p.url = url; p.title = ""; p.icon = null }
            override fun doUpdateVisitedHistory(view: WebView, url: String, again: Boolean) { p.url = url }
            override fun onPageFinished(view: WebView, url: String) { p.progress = 100 }
            override fun onReceivedError(view: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) { p.failed = true; p.progress = 100 } }
            override fun onReceivedSslError(view: WebView, h: SslErrorHandler, e: android.net.http.SslError) { h.cancel(); if (e.url == view.url || e.url == p.url) { p.failed = true; p.progress = 100 } }
            override fun onRenderProcessGone(view: WebView, d: RenderProcessGoneDetail): Boolean { p.dead = true; p.failed = true; p.progress = 100; return true }
        }
        v.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, n: Int) { p.progress = n }
            override fun onReceivedTitle(view: WebView, t: String?) { p.title = t?.takeIf { !it.startsWith("http") }?.take(80) ?: "" }
            override fun onReceivedIcon(view: WebView, i: Bitmap?) { p.icon = i }
            override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, m: Message): Boolean { if (!gesture || pages.size > 5) return false; val n = page(a); pages += n; (m.obj as WebView.WebViewTransport).webView = n.view; m.sendToTarget(); return true }
            override fun onCloseWindow(w: WebView) { pages.firstOrNull { it.view === w }?.let { if (pages.size > 1) drop(it) else close() } }
            override fun onPermissionRequest(r: PermissionRequest) { if (PermissionRequest.RESOURCE_VIDEO_CAPTURE !in r.resources || r.origin.scheme != "https" || !open) r.deny() else { ask?.answer(false); ask = CameraAsk(r.origin.host ?: "", r) } }
            override fun onPermissionRequestCanceled(r: PermissionRequest) { if (ask?.of(r) == true) ask = null }
            override fun onShowFileChooser(view: WebView, back: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean { file?.answer(null); file = FileAsk(params, back); return true }
        }
        return p }

    private val web = setOf("https", "http", "about", "data", "blob")
    private fun app(a: Activity, u: String) { runCatching {
        val i = if (u.startsWith("intent:")) Intent.parseUri(u, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(u))
        if (i.data?.scheme in setOf("file", "content", "javascript")) return
        // Only what an app offers to browsers, and never one of its inner parts by name.
        i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null; i.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        try { a.startActivity(i) } catch (e: android.content.ActivityNotFoundException) { i.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("https://") }?.let { top?.view?.loadUrl(it) } } } }
}

fun Context.activity(): Activity? { var c: Context? = this; while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }; return null }
/** The phone's ordinary browser. */
fun outside(ctx: Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { android.widget.Toast.makeText(ctx, tr("Немає браузера, щоб відкрити сторінку", "No browser to open the page"), android.widget.Toast.LENGTH_LONG).show() } }
