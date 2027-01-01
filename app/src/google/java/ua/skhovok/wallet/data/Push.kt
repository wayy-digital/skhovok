package ua.skhovok.wallet.data

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import ua.skhovok.wallet.App
import ua.skhovok.wallet.BuildConfig

/**
 * Google's push service, used only as a doorbell: "look at the site". Google learns that Skhovok is on this phone, and nothing of wallets, sums or what the author says.
 * Nothing starts until there is a wallet, and with the news switched off the phone signs out again.
 */
object Push {
    private val lock = Mutex()
    private fun book(ctx: Context) = ctx.getSharedPreferences("push", Context.MODE_PRIVATE)
    /** Tells the library whose project it is. Nothing is sent by this. */
    fun ready(ctx: Context) { if (BuildConfig.PUSH_APP.isEmpty()) return
        runCatching { if (FirebaseApp.getApps(ctx).isEmpty()) FirebaseApp.initializeApp(ctx, FirebaseOptions.Builder().setApplicationId(BuildConfig.PUSH_APP).setProjectId(BuildConfig.PUSH_PROJECT).setGcmSenderId(BuildConfig.PUSH_APP.split(":")[1]).setApiKey(BuildConfig.PUSH_KEY).build()) }.onFailure { android.util.Log.w("Skhovok", "push", it) } }
    private suspend fun com.google.android.gms.tasks.Task<*>.done(): Boolean = suspendCancellableCoroutine { c -> addOnCompleteListener { if (c.isActive) c.resume(it.isSuccessful) { _, _, _ -> } } }

    /** Signs up for exactly [doors] and for nothing else. What did not work out is tried again the next time the app is open. */
    suspend fun sync(ctx: Context, doors: Set<String>) = lock.withLock { if (BuildConfig.PUSH_APP.isEmpty()) return@withLock
        val have = book(ctx).getStringSet("doors", null).orEmpty().toSet(); if (have == doors) return@withLock
        runCatching { val m = FirebaseMessaging.getInstance(); var now = have
            if (doors.isEmpty()) { if (m.deleteToken().done()) now = emptySet() }
            else { for (d in have - doors) if (m.unsubscribeFromTopic(d).done()) now = now - d; for (d in doors - have) if (m.subscribeToTopic(d).done()) now = now + d }
            book(ctx).edit().putStringSet("doors", now).apply() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; android.util.Log.w("Skhovok", "push", it) }; Unit }
    /** With a new token the phone has to sign up anew. */
    internal fun anew(ctx: Context) = book(ctx).edit().remove("doors").apply()
}

class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) { val first = getSharedPreferences("push", MODE_PRIVATE).getString("token", null); val mark = token.hashCode().toString(); if (first != mark) { getSharedPreferences("push", MODE_PRIVATE).edit().putString("token", mark).apply(); if (first != null) { Push.anew(this); runBlocking { withTimeoutOrNull(15_000) { Push.sync(applicationContext, Owner.doors(App.repo(this@PushService).store.now)) } } } } }
    override fun onMessageReceived(m: RemoteMessage) {
        val at = m.data["at"]?.toLongOrNull() ?: 0; val wait = at - System.currentTimeMillis()
        // Something the author has planned: the knock comes at once, the look is taken when its hour comes.
        if (wait > 0) { if (wait < 91 * 86_400_000L) WatchWorker.once(applicationContext, wait + 20_000); return }
        runBlocking { withTimeoutOrNull(18_000) { try { Herald.knock(applicationContext, App.repo(this@PushService), m.data["k"] == "mine") } catch (e: java.io.IOException) { WatchWorker.once(applicationContext) } catch (e: kotlinx.serialization.SerializationException) { } } }
    }
}
