package ua.skhovok.wallet.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import ua.skhovok.wallet.App
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.HomeActivity
import ua.skhovok.wallet.R
import ua.skhovok.wallet.ui.Fmt
import ua.skhovok.wallet.ui.screens.txTitle
import ua.skhovok.wallet.ui.tr
import ua.skhovok.wallet.widget.TileKind
import ua.skhovok.wallet.widget.Tiles
import ua.skhovok.wallet.widget.watched
import java.util.concurrent.TimeUnit

/**
 * Runs about every 15 minutes, needs no keys and so works while locked: a newer version, price alerts, money in and out,
 * goals. Each part minds its own failure, so that one silent service does not hide the rest.
 */
class WatchWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    private suspend fun part(f: suspend () -> Unit) = try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Skhovok", "check", e); Unit }

    override suspend fun doWork(): Result {
        val ctx = applicationContext; val repo = App.repo(ctx); val s = repo.store.now
        // Android may have stopped the constant watch.
        part { Live.sync(ctx) }
        part { repo.feed.pull(); Herald.word(ctx, repo); Herald.poll(ctx, repo) }
        part { Herald.reward(ctx, repo) }
        part { Herald.own(ctx, repo) }
        part { Herald.letters(ctx, repo) }
        part { Herald.falls(ctx, repo) }
        part { Herald.alerts(ctx, repo) }
        part { Herald.safes(ctx, repo) }
        if (s.wallets.isNotEmpty()) {
            part { repo.checkOpen() }
            if (s.settings.tellMoney || s.settings.tellGoals && s.goals.isNotEmpty() || Tiles.any(ctx)) {
                part { repo.refreshPrices(s.wallets.flatMap { w -> s.holdings(w).map { it.asset } }.distinctBy { it.id }) }
                for (w in s.wallets) for (net in s.netsFor(w)) part { repo.take(w, net, repo.balances(w, net)) }
                repo.settleGains(); Herald.goals(ctx, repo)
            }
        }
        if (Tiles.has(ctx, TileKind.PRICES)) part { if (repo.store.now.fx.size < 2) repo.refreshPrices(emptyList()); repo.market.update(watched(repo.store.now)) }
        repo.store.save(); part { Tiles.redraw(ctx) }
        if (BuildConfig.SELF) part { Herald.update(ctx, repo) }
        repo.store.save()
        return Result.success()
    }

    companion object {
        /** One check out of turn: now, or when a planned word from the author is due. */
        fun once(ctx: Context, after: Long = 0) = WorkManager.getInstance(ctx).enqueueUniqueWork(if (after > 0) "due" else "now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<WatchWorker>().setInitialDelay(after, TimeUnit.MILLISECONDS).setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build())
        fun schedule(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("watch", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WatchWorker>(15, TimeUnit.MINUTES).setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build())
    }
}

/** Stays with a payment after the app is closed, until the network has confirmed it. */
class SettleWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result { val repo = App.repo(applicationContext); withTimeoutOrNull(480_000) { while (repo.waiting) { repo.checkOpen(); delay(6000) } }; repo.store.save(); return Result.success() }
    companion object { fun start(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniqueWork("settle", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SettleWorker>().setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build()) }
}

/** Turns what has happened into notices. Everything here is told once. */
object Herald {
    /** When the app was last put away. Right after that the person may well come back, and replacing the app then looks like a crash. */ @Volatile var left = 0L
    internal fun quiet() = !visible() && (left == 0L || android.os.SystemClock.elapsedRealtime() - left > 600_000)
    fun visible() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    fun attach(ctx: Context, repo: Repo) {
        repo.onGain = { g -> val s = repo.store.now; if (s.settings.tellMoney) { val hide = s.settings.hideBalances; val v = s.price(g.asset)?.times(g.asset.amount(g.amount).toDouble())
            Notices.show(ctx, (g.wallet.id + g.asset.id + System.currentTimeMillis()).hashCode(), Notices.MONEY, if (hide) tr("Надійшли {0}", "Received {0}", g.asset.symbol) else tr("Надійшло {0} {1}", "Received {0} {1}", Fmt.amount(g.asset.amount(g.amount)), g.asset.symbol),
                (if (v != null && !hide) "≈ " + Fmt.money(v, s.settings.currency) + " · " else "") + "${g.wallet.name} · ${g.asset.net.title}") } }
        repo.onSettled = { t -> settled(ctx, repo.store.now, t) }
        repo.onPrices = { goals(ctx, repo); safes(ctx, repo) }
    }

    private fun settled(ctx: Context, s: AppState, t: Tx) {
        if (!s.settings.tellMoney || t.kind == TxKind.APPROVE) return
        val sum = if (s.settings.hideBalances || t.kind == TxKind.NFT || t.amount.signum() == 0) (t.note?.takeIf { t.kind == TxKind.NFT } ?: t.asset.symbol) else "${Fmt.amount(t.asset.amount(t.amount))} ${t.asset.symbol}"
        val who = s.contacts.firstOrNull { it.address.equals(t.other, true) }?.name ?: s.wallets.firstOrNull { w -> w.addresses.values.any { it.equals(t.other, true) } }?.name ?: Fmt.short(t.other)
        if (t.status == TxStatus.OK) Notices.show(ctx, t.id.hashCode(), Notices.MONEY, when (t.kind) { TxKind.SEND, TxKind.NFT -> tr("Надіслано ", "Sent ") + sum; TxKind.SWAP -> tr("Обмін виконано", "Swap done"); else -> txTitle(t) },
            when (t.kind) { TxKind.SEND, TxKind.NFT -> tr("Кому: {0}. Квитанція готова", "To {0}. The receipt is ready", who); TxKind.SWAP -> "$sum → ${t.toAsset?.symbol}. " + tr("Квитанція готова", "The receipt is ready"); else -> if (t.kind == TxKind.CONTRACT) t.net.title else "$sum · ${t.net.title}" }, t.id)
        else Notices.show(ctx, t.id.hashCode(), Notices.MONEY, tr("Операцію не виконано", "The transaction failed"), tr("{0} лишилися в тебе. Мережа могла списати комісію.", "{0} stayed with you. The network may have taken its fee.", sum), t.id)
    }

    /** The author's warning: told once, and not to somebody who is looking at it already. */
    fun word(ctx: Context, repo: Repo) { val s = repo.store.now; val n = s.voice.notice ?: return; if (n.id == s.voice.told) return
        if (n.push && s.settings.tellNews && n.live(Clock.now()) && s.wallets.isNotEmpty() && !visible()) { val t = n.said(); Notices.show(ctx, 79, Notices.NEWS, t.title, t.text, "go:notices") }
        repo.store.update { it.copy(voice = it.voice.copy(told = n.id)) } }
    /** A question from the author, told once as well. */
    fun poll(ctx: Context, repo: Repo) { val s = repo.store.now; val p = s.voice.poll ?: return; if (s.voice.vote.id == p.id && s.voice.vote.told) return
        if (p.push && s.settings.tellNews && p.live(Clock.now()) && s.wallets.isNotEmpty() && !visible()) Notices.show(ctx, 81, Notices.NEWS, tr("Розробник питає", "A question from the developer"), p.said().q, "go:notices")
        repo.store.update { it.copy(voice = it.voice.copy(vote = if (it.voice.vote.id == p.id) it.voice.vote.copy(told = true) else Vote(p.id, told = true))) } }
    /**
     * The site has something new: a word to everybody, or an answer to this very person. The knock that came through Google is empty;
     * what there is to say the app asks the site for itself. Phones do not all ask in the same second, and a copy near the user may lag for a moment.
     */
    suspend fun knock(ctx: Context, repo: Repo, mine: Boolean) { if (mine) { letters(ctx, repo, true); reward(ctx, repo, true); own(ctx, repo, true); if (repo.store.now.me.google) People.look(repo, ctx.filesDir); repo.store.save(); return }
        fun seen() = repo.store.now.let { Triple(it.voice.notice?.id, it.voice.poll?.id, it.link.release?.code) }
        val was = seen(); delay(kotlin.random.Random.nextLong(3_000)); for (i in 0..2) { repo.feed.pull(); if (seen() != was) break; delay(4_000) }
        word(ctx, repo); poll(ctx, repo); repo.store.save(); if (repo.store.now.link.newer() != null) WatchWorker.once(ctx) }

    /** Looks for an answer to a letter a few times a day, for two weeks. */
    suspend fun letters(ctx: Context, repo: Repo, atOnce: Boolean = false) { val now = System.currentTimeMillis(); val v = repo.store.now.voice; if (!atOnce && now - v.lettersAsked < 4 * 3600_000L || v.letters.none { it.reply.isEmpty() && now - it.at < 14 * 86_400_000L }) return
        Owner.write(repo); val l = repo.store.now.voice.letters.filter { it.reply.isNotEmpty() && it.done > v.heard }; if (l.isEmpty()) return; repo.store.update { it.copy(voice = it.voice.copy(heard = l.maxOf { x -> x.done })) }
        Notices.show(ctx, 82, Notices.NEWS, tr("Розробник відповів", "The developer has answered"), l.first().reply) }
    suspend fun falls(ctx: Context, repo: Repo) { if (BuildConfig.DEBUG) return; if (repo.store.now.settings.tellCrash) Owner.falls(repo, Crash.untold(ctx)); Crash.told(ctx) }

    /** What has become of pictures that were sent to be looked at, and of those on sale. */
    suspend fun own(ctx: Context, repo: Repo, atOnce: Boolean = false) { val st = repo.store.now.studio; val now = System.currentTimeMillis(); val pause = if (st.list.any { it.state == "new" }) 3600_000L else 6 * 3600_000L; if (st.list.none { it.state == "new" || it.state == "live" } || !atOnce && now - st.asked < pause) return
        Atelier.refresh(repo); val l = repo.store.now.studio.list.filter { it.state != it.told && it.state in setOf("ok", "no", "sold") }; repo.store.update { s -> s.copy(studio = s.studio.copy(list = s.studio.list.map { it.copy(told = it.state) })) }
        l.forEach { x -> Notices.show(ctx, x.id.hashCode(), Notices.NEWS, when (x.state) { "ok" -> tr("Картинку схвалено", "Your picture is accepted"); "sold" -> tr("Твою картинку купили", "Your picture has been bought"); else -> tr("Картинку не прийнято", "Your picture was not accepted") }, when (x.state) { "ok" -> tr("«{0}» можна виставляти на продаж.", "“{0}” can be put on sale.", x.name); "sold" -> "«${x.name}» · " + Fmt.money(x.cents / 100.0, "USD"); else -> x.reply.ifBlank { x.name } }) } }

    /** Looks for an answer to a request for a reward a few times a day. */
    suspend fun reward(ctx: Context, repo: Repo, atOnce: Boolean = false) { val r = repo.store.now.voice.reward; if (r.state != "new" && r.state != "ok" || !atOnce && System.currentTimeMillis() - r.asked < 4 * 3600_000L) return
        val x = Owner.reward(repo); if (x.told || x.state == "new") return; repo.store.update { it.copy(voice = it.voice.copy(reward = it.voice.reward.copy(told = true))) }
        Notices.show(ctx, 80, Notices.NEWS, when (x.state) { "ok" -> tr("Винагороду схвалено", "Your reward is approved"); "paid" -> tr("Винагороду надіслано", "Your reward is sent"); else -> tr("Є відповідь на твою заявку", "Your request has an answer") }, if (x.sum > 0) Fmt.amount(java.math.BigDecimal(x.sum.toString())) + " USDC" else x.reply.ifBlank { tr("Торкнись, щоб відкрити Сховок", "Tap to open Skhovok") }) }

    /** Coins whose price has got to where the person wanted to know. Two checks may come together; only the first tells. */
    suspend fun alerts(ctx: Context, repo: Repo) { val s = repo.store.now; if (s.alerts.isEmpty()) return
        val prices = repo.market.prices(s.alerts.map { "coingecko:${it.cgId}" }); val fx = runCatching { repo.market.rates() }.getOrDefault(s.fx)
        val hit = s.alerts.filter { a -> prices["coingecko:${a.cgId}"]?.let { p -> val v = p.usd * (fx[a.currency] ?: return@let false); if (a.above) v >= a.price else v <= a.price } == true }
        val told = synchronized(this) { val l = hit.filter { it in repo.store.now.alerts }; if (l.isNotEmpty()) repo.store.update { st -> st.copy(alerts = st.alerts - l.toSet()) }; l }
        told.forEach { a ->
            Notices.show(ctx, a.id.hashCode(), Notices.PRICES, tr("{0}: ціль досягнуто", "{0}: target reached", a.symbol),
                if (a.above) tr("Ціна вже вища за {0}", "The price is above {0}", Fmt.money(a.price, a.currency)) else tr("Ціна вже нижча за {0}", "The price is below {0}", Fmt.money(a.price, a.currency)))
        }
    }

    fun safes(ctx: Context, repo: Repo) { if (!Clock.sure) return
        var news = emptyList<Safe>(); repo.store.update { s -> val (n, l) = s.opened(); news = l; n }
        news.forEach { x -> Notices.show(ctx, x.id.hashCode(), Notices.MONEY, tr("Сейф відкрито", "The safe is open"), tr("{0} знову можна витратити.", "{0} can be spent again.", if (repo.store.now.settings.hideBalances) x.asset.symbol else "${Fmt.amount(x.asset.amount(x.amount))} ${x.asset.symbol}")) }
    }

    fun goals(ctx: Context, repo: Repo) {
        var news = emptyList<Goal>(); repo.store.update { s -> val (n, l) = s.goalNews(); news = l; n }
        if (repo.store.now.settings.tellGoals) news.forEach { g -> Notices.show(ctx, g.id.hashCode(), Notices.GOALS, tr("Ціль назбиралась: {0}", "Goal reached: {0}", g.name), if (repo.store.now.settings.hideBalances) tr("Вітаю!", "Well done!") else tr("Є вся сума: {0}", "The whole sum is there: {0}", Fmt.money(g.amount, g.currency))) }
    }
}

object Notices {
    const val PRICES = "prices"; const val MONEY = "money"; const val GOALS = "goals"; const val NEWS = "news"; const val SITES = "sites"; const val UPDATE_ID = 78; const val OPEN = "open"
    /** Known to this app only. Another app can open Skhovok too, but it cannot make it show hidden sums. */
    fun key(ctx: Context): String = ctx.getSharedPreferences("key", Context.MODE_PRIVATE).let { p -> p.getString("open", null) ?: ua.skhovok.wallet.core.WcCrypto.random(16).joinToString("") { "%02x".format(it) }.also { p.edit().putString("open", it).apply() } }
    fun allowed(ctx: Context) = (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) && NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    /** [open] is the operation to show when the notice is tapped; [tap] replaces opening the app altogether. */
    fun show(ctx: Context, id: Int, channel: String, title: String, text: String, open: String? = null, tap: PendingIntent? = null) {
        if (!allowed(ctx)) return
        val m = ctx.getSystemService(NotificationManager::class.java)
        fun make(id: String, name: String, high: Boolean) = m.createNotificationChannel(NotificationChannel(id, name, if (high) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT))
        make(MONEY, tr("Надходження й перекази", "Money in and out"), true); make(NEWS, tr("Оновлення", "Updates"), true); make(GOALS, tr("Цілі", "Goals"), false); make(PRICES, tr("Ціни", "Prices"), false); make(SITES, tr("Запити сайтів", "Site requests"), true)
        m.deleteNotificationChannel("incoming")
        val go = tap ?: PendingIntent.getActivity(ctx, if (open == null) 0 else id, Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).apply { if (open != null) putExtra(OPEN, open) }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(ctx).notify(id, NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_notice).setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(go).setAutoCancel(true)
            .setPriority(if (channel == PRICES || channel == GOALS) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH).build())
    }
}
