package ua.skhovok.wallet

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import ua.skhovok.wallet.core.PaymentLink
import ua.skhovok.wallet.data.CardCode
import ua.skhovok.wallet.data.Code
import ua.skhovok.wallet.data.Herald
import ua.skhovok.wallet.data.Live
import ua.skhovok.wallet.data.Notices
import ua.skhovok.wallet.data.Owner
import ua.skhovok.wallet.data.People
import ua.skhovok.wallet.data.Push
import ua.skhovok.wallet.data.SettleWorker
import ua.skhovok.wallet.data.WalletConnect
import ua.skhovok.wallet.data.WatchWorker
import ua.skhovok.wallet.ui.Browser
import ua.skhovok.wallet.ui.Root
import ua.skhovok.wallet.ui.theme.isDark
import ua.skhovok.wallet.ui.tr
import javax.crypto.Cipher
import kotlin.coroutines.resume

/** Fingerprint and face checks. Tests use a version without them. */
interface Biometrics {
    val available: Boolean
    /** Returns the unlocked cipher, or null when the user cancelled or failed. */
    suspend fun check(cipher: Cipher, reason: String): Cipher?
}

class HomeActivity : FragmentActivity(), Biometrics {
    private val repo get() = App.repo(this)
    private var leftAt = 0L
    var link by mutableStateOf<PaymentLink?>(null)
    /** A card that a camera or a page has opened. */ private var card by mutableStateOf<Code?>(null)
    private var connect by mutableStateOf<String?>(null)
    /** The operation whose notice was tapped. */ private var page by mutableStateOf<String?>(null)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    /** Set when a browser on this phone opened the wallet, so that the answer leads back to it. */
    private var goBack = false

    override fun onCreate(saved: Bundle?) {
        // The lock screen takes the logo over from Android's page and brings it to life.
        installSplashScreen().setOnExitAnimationListener { it.remove() }; ua.skhovok.wallet.ui.components.Door.fresh = true; super.onCreate(saved?.takeIf { b -> runCatching { b.getInt("version") == BuildConfig.VERSION_CODE }.getOrDefault(false) }); enableEdgeToEdge(); read(intent)
        // Nothing may be drawn over the wallet: a window on top could show one address and let another be confirmed.
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        ua.skhovok.wallet.ui.components.Glass.watch(this)
        setContent {
            val s by repo.store.state.collectAsState(); val dark = isDark(s.settings.theme)
            LaunchedEffect(dark) { val st = SystemBarStyle.auto(0, 0) { dark }; enableEdgeToEdge(st, st) }
            Root(repo, this, link, { link = null }, ::secure, connect = connect, onConnect = { connect = null }, page = page, onPage = { page = null }, card = card, onCard = { card = null })
        }
        Browser.onOwn = { take(it) }
        WatchWorker.schedule(applicationContext)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { repo.store.state.map { Owner.doors(it) }.distinctUntilChanged().collectLatest { delay(2_000); Push.sync(applicationContext, it) } } }
        // The watch starts and stops with the switch, with the first wallet and with the last one.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { repo.store.state.collectLatest { s -> if (Live.running != Live.wanted(applicationContext, s)) { delay(300); Live.sync(applicationContext) } } } }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) {
            try { repo.feed.pull(); Herald.word(applicationContext, repo); Herald.poll(applicationContext, repo); if (!BuildConfig.DEBUG) Owner.hello(repo); Herald.falls(applicationContext, repo); Herald.letters(applicationContext, repo); People.tick(repo, filesDir) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (BuildConfig.DEBUG) android.util.Log.w("Skhovok", "version", e) }
            delay(600_000)
        } } }
        // Asked once, when there is a wallet to tell about.
        if (Build.VERSION.SDK_INT >= 33) lifecycleScope.launch { combine(repo.vault.unlocked, repo.store.state) { open, s -> open && s.wallets.isNotEmpty() && !s.asked }.distinctUntilChanged().collectLatest { if (it) { delay(1500); repo.store.update { s -> s.copy(asked = true) }; if (!Notices.allowed(this@HomeActivity)) ask.launch(Manifest.permission.POST_NOTIFICATIONS) } } }
        repo.track()
        repo.wc.onRequest = { who -> Notices.show(applicationContext, 77, Notices.SITES, tr("{0} чекає на відповідь", "{0} is waiting", who), tr("Відкрий Сховок, щоб переглянути запит", "Open Skhovok to see the request")) }
        lifecycleScope.launch { repo.wc.answered.collect { if (goBack) { goBack = false; moveTaskToBack(true) } } }
    }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("version", BuildConfig.VERSION_CODE) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); read(intent) }
    private fun read(i: Intent?) {
        i?.getStringExtra(Notices.OPEN)?.let { Browser.fold(); if (it != "go:show" || i.getStringExtra("key") == Notices.key(this)) page = it; return }
        val t = i?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return
        Browser.fold(); goBack = false; if (take(t)) goBack = true
    }
    /** Opens what a link holds; true when an answer is due to a browser outside. */
    private fun take(t: String): Boolean {
        CardCode.open(t)?.let { card = it; return false }
        People.ticket(t)?.let { k -> lifecycleScope.launch { People.enter(repo, filesDir, k) }; return false }
        val wc = WalletConnect.link(t)
        if (wc != null) { if (wc.isNotEmpty()) connect = wc; return true }
        if (!t.startsWith("http")) link = PaymentLink.parse(t); return false
    }

    /** The pages live in this window and cannot outlast it. */
    override fun onDestroy() { Browser.close(); super.onDestroy() }

    override fun onStop() {
        super.onStop(); repo.wc.foreground(false); goBack = false; leftAt = SystemClock.elapsedRealtime(); lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.NonCancellable) { repo.store.save() }; Herald.left = SystemClock.elapsedRealtime(); if (repo.waiting) SettleWorker.start(applicationContext)
        // Not when the app itself opened something over it, and not when the screen merely went dark: the person will be back in a moment.
        if (!outside && getSystemService(android.os.PowerManager::class.java).isInteractive) runCatching { ua.skhovok.wallet.data.AppIcon.apply(applicationContext) }
    }
    /** The app has opened a gallery, a share sheet or a page of its own accord. */ private var outside = false
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") override fun startActivityForResult(intent: Intent, code: Int, options: Bundle?) { outside = true; super.startActivityForResult(intent, code, options) }
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") override fun onActivityResult(code: Int, result: Int, data: Intent?) { super.onActivityResult(code, result, data); ua.skhovok.wallet.ui.screens.GoogleCard.heard(code, result, data) }
    override fun onResume() { super.onResume(); outside = false }
    override fun onStart() {
        super.onStart(); repo.wc.foreground(true)
        val limit = repo.store.now.settings.autoLockSeconds
        if (leftAt > 0 && limit >= 0 && SystemClock.elapsedRealtime() - leftAt > limit * 1000L) repo.vault.lock()
    }

    /** Recovery phrases must not end up in screenshots, recordings or the list of recent apps. */
    private fun secure(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!on)
    }

    override val available get() = BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    override suspend fun check(cipher: Cipher, reason: String): Cipher? = suspendCancellableCoroutine { c ->
        val p = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { if (c.isActive) c.resume(r.cryptoObject?.cipher) }
            override fun onAuthenticationError(code: Int, msg: CharSequence) { if (c.isActive) c.resume(null) }
        })
        p.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(reason).setNegativeButtonText(tr("Ввести PIN", "Use PIN")).setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build(), BiometricPrompt.CryptoObject(cipher))
        c.invokeOnCancellation { p.cancelAuthentication() }
    }
}
