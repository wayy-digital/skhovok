package ua.skhovok.wallet.data

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import ua.skhovok.wallet.App
import ua.skhovok.wallet.HomeActivity
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.ui.tr

/**
 * When to ask which network. Asking costs battery and traffic, so it depends on what the phone is doing, and networks where
 * the wallet has never had anything are asked less often. Knows nothing of Android, so that tests can turn the clock.
 */
class Beat {
    /** [lit]: the screen is on. [fed]: on a charger. [free]: on Wi-Fi, where traffic costs nothing. [saver]: the person saves the battery. */
    data class Phone(val lit: Boolean, val fed: Boolean = false, val free: Boolean = true, val saver: Boolean = false)
    data class Spot(val wallet: String, val net: Net)
    private class Mark(var at: Long, var fails: Int = 0, var whole: Long = Long.MIN_VALUE / 2)
    private val marks = java.util.concurrent.ConcurrentHashMap<Spot, Mark>()

    fun pause(p: Phone): Long = when { p.lit -> if (p.free) 10_000L else 15_000L; p.fed && p.free -> 20_000L; p.free -> 30_000L; else -> 60_000L } * if (p.saver && !p.fed) 2 else 1
    /** How long a network may wait for its next turn. In a pocket, on paid traffic, the empty ones wait longest. */
    fun rest(net: Net, warm: Boolean, p: Phone): Long { val t = pause(p); return when { !warm -> (t * if (p.lit || p.free) 4 else 10).coerceIn(40_000, 600_000); net.family in SLOW -> t.coerceAtLeast(30_000); else -> t } }
    fun due(all: List<Spot>, now: Long): List<Spot> { marks.keys.retainAll(all.toSet()); return all.filter { s -> marks[s].let { it == null || it.at <= now } } }
    /** A network that does not answer is left alone for longer and longer, ten minutes at most. */
    fun done(s: Spot, ok: Boolean, warm: Boolean, p: Phone, now: Long) { val m = marks.getOrPut(s) { Mark(0) }; m.fails = if (ok) 0 else m.fails + 1; m.at = now + (rest(s.net, warm, p) shl m.fails.coerceAtMost(6)).coerceAtMost(if (ok) Long.MAX_VALUE else 600_000) - SLACK }
    /** Most questions are only about common coins; every few minutes one is about all of them. */
    fun whole(s: Spot, now: Long): Boolean { val m = marks.getOrPut(s) { Mark(0) }; return (now - m.whole > 300_000).also { if (it) m.whole = now } }
    /** What has waited for long is asked at once, say when the screen lights up. */
    fun hurry() { marks.values.forEach { if (it.fails == 0) it.at = 0 } }
    companion object {
        /** Their blocks take minutes, and their open servers are easily tired. */ private val SLOW = setOf(Family.BTC, Family.LTC, Family.DOGE)
        /** So that a turn which falls a moment early is not put off for a whole round. */ private const val SLACK = 1_500L
    }
}

/** Watches the wallets all the time, so that money is told about at once and not when Android next allows a check. The phone itself asks the networks; no address goes anywhere else. */
object Live {
    const val CHANNEL = "live"; const val ID = 90; const val TICK = "ua.skhovok.wallet.TICK"
    private val beat = Beat()
    @Volatile var running = false; internal set
    /** Wakes the watch that is already there. */ internal val poke = Channel<Unit>(Channel.CONFLATED)

    fun wanted(ctx: Context, s: AppState) = s.settings.live && s.settings.tellMoney && s.wallets.isNotEmpty() && Notices.allowed(ctx)
    /** Brings the watch in line with what the person has chosen. Android may refuse to start it from the background; the next check or the next opening of the app tries again. */
    fun sync(ctx: Context) { val c = ctx.applicationContext; val on = wanted(c, App.repo(c).store.now)
        if (on && !running) runCatching { ContextCompat.startForegroundService(c, Intent(c, LiveService::class.java)) }.onFailure { android.util.Log.w("Skhovok", "live", it) }
        else if (!on && running) c.stopService(Intent(c, LiveService::class.java)) }

    /** Whether Android lets Skhovok work while the phone sleeps. */
    fun awake(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    /** The page where that is allowed. Google Play lets only some apps ask directly, so its version opens the list instead. */
    fun allow(ctx: Context) { @android.annotation.SuppressLint("BatteryLife") val one = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${ctx.packageName}")); val all = Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        for (i in if (ua.skhovok.wallet.BuildConfig.PLAY) listOf(all) else listOf(one, all)) if (runCatching { ctx.startActivity(i) }.isSuccess) return }

    fun phone(ctx: Context): Beat.Phone { val p = ctx.getSystemService(PowerManager::class.java); val n = ctx.getSystemService(ConnectivityManager::class.java)
        return Beat.Phone(p.isInteractive, ctx.getSystemService(BatteryManager::class.java).isCharging, n.getNetworkCapabilities(n.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true, p.isPowerSaveMode) }
    fun online(ctx: Context) = ctx.getSystemService(ConnectivityManager::class.java).activeNetwork != null
    fun hurry() = beat.hurry()

    private fun warm(s: AppState, x: Beat.Spot) = s.data[x.wallet]?.let { d -> d.balances.any { (k, v) -> v.signum() > 0 && k.startsWith(x.net.name + ":") } || d.activity.any { it.net == x.net } } == true
    private var priced = 0L

    /** One look at everything whose turn has come. */
    suspend fun look(ctx: Context, repo: Repo, p: Beat.Phone, now: Long = SystemClock.elapsedRealtime()) = withContext(Dispatchers.Default) {
        val s = repo.store.now; val before = s.data.mapValues { it.value.balances }; val gate = Semaphore(4)
        beat.due(s.wallets.flatMap { w -> s.netsFor(w).filter { !it.test }.map { Beat.Spot(w.id, it) } }, now).map { x -> launch { gate.withPermit { val w = s.wallets.first { it.id == x.wallet }; val whole = beat.whole(x, now)
            val got = try { withTimeoutOrNull(20_000) { repo.balances(w, x.net, brief = !whole) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            beat.done(x, got != null, warm(repo.store.now, x), p, now); if (got != null) repo.take(w, x.net, got) } } }.joinAll()
        if (repo.waiting) repo.checkOpen()
        repo.settleGains()
        if (s.alerts.isNotEmpty() && now - priced >= 60_000) { priced = now; try { Herald.alerts(ctx, repo) } catch (e: CancellationException) { throw e } catch (e: Exception) { } }
        if (repo.store.now.data.mapValues { it.value.balances } != before) repo.store.save()
    }
}

class LiveService : Service() {
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default); private var loop: Job? = null
    private val lock by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "skhovok:live").apply { setReferenceCounted(false) } }
    private val screen = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_SCREEN_ON) Live.hurry(); Live.poke.trySend(Unit) } }
    private val wire = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) { Live.hurry(); Live.poke.trySend(Unit) } }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); Live.running = true
        ContextCompat.registerReceiver(this, screen, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_POWER_CONNECTED) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(wire) } }
    override fun onDestroy() { Live.running = false; work.cancel(); runCatching { unregisterReceiver(screen) }; runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wire) }; getSystemService(AlarmManager::class.java).cancel(bell()); if (lock.isHeld) lock.release(); super.onDestroy() }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        // Android expects the line within seconds of every start, even when there is nothing to watch.
        try { ServiceCompat.startForeground(this, Live.ID, line(), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) } catch (e: Exception) { android.util.Log.w("Skhovok", "live", e); stopSelf(); return START_NOT_STICKY }
        if (!Live.wanted(this, App.repo(this).store.now)) { stopSelf(); return START_NOT_STICKY }
        if (loop?.isActive != true) loop = work.launch { watch() }; Live.poke.trySend(Unit); return START_STICKY
    }

    private suspend fun watch() { val repo = App.repo(this)
        while (currentCoroutineContext().isActive) {
            if (!Live.wanted(this, repo.store.now)) { stopSelf(); return }
            val p = Live.phone(this); lock.acquire(60_000)
            try { shut(repo); if (Live.online(this)) Live.look(this, repo, p) } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Skhovok", "live", e) }
            // Without a network there is nothing to ask; its return wakes the watch.
            val wait = if (Live.online(this)) Beat().pause(Live.phone(this)) else 900_000L
            // A sleeping phone stops all clocks but the alarm.
            val dark = !getSystemService(PowerManager::class.java).isInteractive; if (dark) alarm(wait); if (lock.isHeld) lock.release()
            withTimeoutOrNull(wait) { Live.poke.receive() }
        }
    }

    /** With the watch on, the app lives on after it is put away, and the key to the phrase must not lie open in memory all that time. */
    private suspend fun shut(repo: Repo) { val limit = repo.store.now.settings.autoLockSeconds
        if (limit >= 0 && Herald.left > 0 && !Herald.visible() && repo.working.get() == 0 && repo.vault.unlocked.value && SystemClock.elapsedRealtime() - Herald.left > limit * 1000L) withContext(Dispatchers.Main) { if (!Herald.visible()) repo.vault.lock() } }

    private fun bell() = PendingIntent.getBroadcast(this, 0, Intent(this, LiveReceiver::class.java).setAction(Live.TICK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun alarm(after: Long) { val m = getSystemService(AlarmManager::class.java); val t = SystemClock.elapsedRealtime() + after
        // To the second only for an app that is let work in its sleep; Android moves the others' alarms as it sees fit.
        try { m.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, t, bell()) } catch (e: SecurityException) { m.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, t, bell()) } }

    private fun line(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(Live.CHANNEL, tr("Постійне стеження", "Constant watch"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false); lockscreenVisibility = Notification.VISIBILITY_SECRET })
        return NotificationCompat.Builder(this, Live.CHANNEL).setSmallIcon(R.drawable.ic_notice).setContentTitle(tr("Сховок стежить", "Skhovok is watching")).setContentText(tr("Скаже, щойно прийдуть гроші", "It will tell you as soon as money comes"))
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setOngoing(true).setSilent(true).setShowWhen(false).setVisibility(NotificationCompat.VISIBILITY_SECRET).setPriority(NotificationCompat.PRIORITY_LOW).setCategory(NotificationCompat.CATEGORY_SERVICE).build()
    }
}

/** The phone has started, the app has been updated, or it is time for the next look while the phone sleeps. */
class LiveReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) { when (i.action) {
        // The phone may fall asleep again before the service gets to work, so it is held awake for a moment.
        Live.TICK -> { runCatching { ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "skhovok:tick").acquire(5_000) }; if (Live.running) Live.poke.trySend(Unit) else Live.sync(ctx) }
        Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Live.sync(ctx)
    } }
}
