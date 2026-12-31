package ua.skhovok.wallet.widget

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.*
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.glance.*
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.color.ColorProvider
import androidx.glance.color.ColorProviders
import androidx.glance.layout.*
import androidx.glance.material3.ColorProviders
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.work.*
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ua.skhovok.wallet.App
import ua.skhovok.wallet.HomeActivity
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.Fmt
import ua.skhovok.wallet.ui.screens.*
import ua.skhovok.wallet.ui.theme.*
import ua.skhovok.wallet.ui.tr

// ---------------------------------------------------------------- what they share

/** Opens a place in the app. The PIN is asked for as usual. */
internal fun open(c: Context, place: String): Action = actionStartActivity(Intent(c, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Notices.OPEN, "go:$place").putExtra("key", Notices.key(c)))

private fun colors(s: AppState): ColorProviders? {
    val p = s.settings.palette; if (p == Palette.SYSTEM && Build.VERSION.SDK_INT >= 31 && s.settings.theme == ThemeMode.SYSTEM) return null
    val light = scheme(p, false); val dark = scheme(p, true)
    return when (s.settings.theme) { ThemeMode.SYSTEM -> ColorProviders(light, dark); ThemeMode.LIGHT -> ColorProviders(light, light); ThemeMode.DARK -> ColorProviders(dark, dark) }
}
@Composable
internal fun Themed(s: AppState, content: @Composable () -> Unit) { val c = remember(s.settings.palette, s.settings.theme) { colors(s) }; if (c == null) GlanceTheme(content = content) else GlanceTheme(c, content) }

/** Green and red for prices, the same as in the app. */
private fun move(s: AppState, up: Boolean): ColorProvider { val l = scheme(Palette.OAK, false); val d = scheme(Palette.OAK, true); fun pick(x: androidx.compose.material3.ColorScheme) = if (up) x.up else x.down
    return when (s.settings.theme) { ThemeMode.SYSTEM -> ColorProvider(pick(l), pick(d)); ThemeMode.LIGHT -> ColorProvider(pick(l), pick(l)); ThemeMode.DARK -> ColorProvider(pick(d), pick(d)) } }

@SuppressLint("RestrictedApi")
private fun GlanceModifier.fill(shape: Int, color: ColorProvider) = background(ImageProvider(shape), colorFilter = ColorFilter.tint(color))
@Composable private fun words(size: Int, color: ColorProvider = GlanceTheme.colors.onSurface, bold: Boolean = false, align: TextAlign = TextAlign.Start) = TextStyle(color, size.sp, if (bold) FontWeight.Medium else FontWeight.Normal, textAlign = align)
@Composable private fun Icon(id: Int, color: ColorProvider, size: Dp = 20.dp, label: String? = null) = Image(ImageProvider(id), label, GlanceModifier.size(size), colorFilter = ColorFilter.tint(color))
/** Text in the app's own typeface. */
@Composable
private fun Flex(t: String, style: androidx.compose.ui.text.TextStyle, color: ColorProvider, max: Dp, modifier: GlanceModifier = GlanceModifier, spoken: String = t) {
    val c = LocalContext.current; val b = remember(t, style, max) { Ink.text(c, t, style, max) }; val d = c.resources.displayMetrics.density
    Image(ImageProvider(b), spoken, modifier.width((b.width / d).dp).height((b.height / d).dp), colorFilter = ColorFilter.tint(color))
}
@Composable
private fun Base(color: ColorProvider, tap: Action, pad: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) = Box(GlanceModifier.fillMaxSize().appWidgetBackground().fill(R.drawable.w_ground, color).clickable(tap)) { Column(GlanceModifier.fillMaxSize().padding(pad), content = content) }

/** Without a wallet there is nothing to show yet. */
@Composable
private fun Nobody() { val c = LocalContext.current; val k = GlanceTheme.colors
    Base(k.primaryContainer, open(c, "wallet")) { Icon(R.drawable.mark, k.onPrimaryContainer, 32.dp); Spacer(GlanceModifier.defaultWeight()); Text(tr("Відкрий Сховок і створи гаманець", "Open Skhovok and create a wallet"), style = words(15, k.onPrimaryContainer, true), maxLines = 3) } }

private fun AppState.shy() = settings.hideBalances || settings.hideOnTiles
/** Prices move all the time, so an old sum says when it was true. */
private fun AppState.old(now: Long = System.currentTimeMillis()) = walletData.updatedAt.takeIf { it > 0 && now - it > 5_400_000 }?.let { tr("Станом на ", "As of ") + if (now - it < 72_000_000) Fmt.time(it) else Fmt.dateTime(it) }

// ---------------------------------------------------------------- balance

@Composable
internal fun BalanceBody(s: AppState) {
    val w = s.wallet ?: return Nobody(); val c = LocalContext.current; val k = GlanceTheme.colors; val size = LocalSize.current; val ink = k.onPrimaryContainer; val hide = s.shy()
    val list = s.holdings(w).filter { !it.asset.net.test }; val total = list.sumOf { it.value ?: 0.0 }; val was = list.dayAgo(); val pct = if (total > 0 && was > 0) (total - was) / was * 100 else null
    val tall = size.height >= 184.dp; val acts = size.height >= 142.dp; val low = size.height < 96.dp; val edge = if (tall) 16.dp else 13.dp; val inner = size.width - edge * 2; val known = s.walletData.updatedAt > 0
    Base(k.primaryContainer, open(c, "wallet"), edge) {
        val eye: @Composable () -> Unit = { Box(GlanceModifier.size(40.dp).clickable(if (hide) open(c, "show") else actionRunCallback<Hide>()), Alignment.CenterEnd) { Icon(if (hide) R.drawable.h_eye_slash else R.drawable.h_eye, ink, 20.dp, if (hide) tr("Показати суму", "Show the amount") else tr("Сховати суму", "Hide the amount")) } }
        val sum: @Composable (Dp) -> Unit = { room -> val t = if (!known) "…" else if (hide) "••••••" else Fmt.money(total, s.settings.currency); Flex(t, flexType.displayLarge.copy(fontSize = if (tall) 46.sp else if (acts) 34.sp else 30.sp), ink, room, spoken = if (!known) tr("Баланс ще невідомий", "Balance not known yet") else if (hide) tr("Суму сховано", "The amount is hidden") else t) }
        if (low) Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) { sum(inner - 40.dp); Spacer(GlanceModifier.defaultWeight()); eye() }
        else {
            // With buttons in a low widget there is no room for a line under the sum, so the day's change goes up beside the name.
            val news: @Composable () -> Unit = { Row(verticalAlignment = Alignment.CenterVertically) { val old = s.old()
                if (!known) Text(tr("Дізнаюся баланс", "Checking the balance"), style = words(13, ink), maxLines = 1)
                else if (hide) Text(tr("Торкнись ока, щоб показати", "Tap the eye to show"), style = words(13, ink), maxLines = 1)
                else if (old != null) Text(old, style = words(13, ink), maxLines = 1)
                else if (pct != null) { Icon(if (pct >= 0) R.drawable.h_arrow_trending_up else R.drawable.h_arrow_trending_down, ink, 16.dp); Spacer(GlanceModifier.width(5.dp)); Text(Fmt.percent(pct) + if (acts && !tall) "" else tr(" за добу", " in 24 h"), style = words(13, ink, true), maxLines = 1) }
            } }
            Row(GlanceModifier.fillMaxWidth().height(if (tall) 32.dp else 28.dp), verticalAlignment = Alignment.CenterVertically) { Text(w.name, GlanceModifier.defaultWeight(), words(14, ink, true), maxLines = 1); if (acts && !tall && !hide) news(); eye() }
            sum(inner); if (tall || !acts) { Spacer(GlanceModifier.height(2.dp)); news() }
            if (acts) { Spacer(GlanceModifier.defaultWeight())
                Row(GlanceModifier.fillMaxWidth().height(if (tall) 48.dp else 44.dp)) {
                    val list = listOfNotNull(if (w.canSign) Triple(R.drawable.h_arrow_up_right, tr("Надіслати", "Send"), "send") else null, Triple(R.drawable.h_arrow_down_left, tr("Отримати", "Receive"), "receive"), Triple(R.drawable.h_qr_code, tr("Сканувати", "Scan"), "scan"))
                    // Long words do without their icons, and where even that is too tight only the icons stay.
                    val cell = ((inner - 8.dp * (list.size - 1)) / list.size).value; val long = list.maxOf { span(c, it.second, 13) }; val icons = long + 23 + 8 <= cell || long + 10 > cell; val labels = inner >= 285.dp && long + 10 <= cell
                    list.forEachIndexed { i, (icon, name, place) -> if (i > 0) Spacer(GlanceModifier.width(8.dp)); val main = i == 0; val on = if (main) k.onPrimary else k.onSurface
                        Row(GlanceModifier.defaultWeight().fillMaxHeight().fill(R.drawable.w_pill, if (main) k.primary else k.surface).clickable(open(c, place)).then(if (labels) GlanceModifier else GlanceModifier.semantics { contentDescription = name }), Alignment.CenterHorizontally, Alignment.CenterVertically) { if (icons || !labels) Icon(icon, on, 18.dp); if (icons && labels) Spacer(GlanceModifier.width(5.dp)); if (labels) Text(name, style = words(13, on, true), maxLines = 1) } }
                } }
        }
    }
}

/** How wide a word of a widget is, in dp and with a little to spare. */
private fun span(c: Context, t: String, sp: Int): Float { val m = c.resources.displayMetrics; return android.graphics.Paint().apply { typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL); textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), m) }.measureText(t) / m.density * 1.04f }

// ---------------------------------------------------------------- card

@Composable
internal fun CardBody(s: AppState, pick: Int) {
    val w = s.wallet ?: return Nobody(); val c = LocalContext.current; val size = LocalSize.current; val look = s.cards[w.id] ?: CardLook(); val k = GlanceTheme.colors; val ink = k.onPrimaryContainer
    val can = listOf(Family.EVM, Family.BTC, Family.SOL, Family.TRON, Family.LTC, Family.DOGE, Family.TON).filter { it in w.addresses }; val f = can[pick.mod(can.size)]; val address = w.addresses.getValue(f); val wide = size.width > size.height * 1.45f; val name = look.name.ifBlank { tr("Мій гаманець", "My wallet") }
    val pad = 12.dp; val label = !wide && size.height > size.width + 24.dp; val side = if (wide) size.height - pad * 2 else minOf(size.width, size.height) - pad * 2; val left = if (wide) size.width - pad - side else (size.width - side) / 2; val top = if (label) pad else (size.height - side) / 2
    val b = remember(look, address, size) { Ink.code(c, look, address, size, DpRect(DpOffset(left, top), DpSize(side, side))) }
    val net: @Composable () -> Unit = { if (can.size > 1) Row(GlanceModifier.height(40.dp).fill(R.drawable.w_pill, k.primary).clickable(actionRunCallback<NextNet>()).padding(horizontal = 14.dp).semantics { contentDescription = tr("Мережа {0}. Торкнись, щоб змінити", "{0} network. Tap to change", title(f)) }, verticalAlignment = Alignment.CenterVertically) { val on = k.onPrimary; Text(title(f), style = words(13, on, true), maxLines = 1); Spacer(GlanceModifier.width(6.dp)); Icon(R.drawable.h_arrow_path, on, 14.dp) } else Text(title(f), style = words(13, ink, true), maxLines = 1) }
    Box(GlanceModifier.fillMaxSize().appWidgetBackground().fill(R.drawable.w_ground, k.primaryContainer).clickable(open(c, "card"))) {
        Image(ImageProvider(b), tr("QR-код картки, мережа {0}", "The card's QR code, {0} network", title(f)), GlanceModifier.fillMaxSize(), ContentScale.FillBounds)
        if (wide) Row(GlanceModifier.fillMaxSize()) { val room = size.width - side - pad * 3
            if (room > 60.dp) Column(GlanceModifier.fillMaxHeight().width(size.width - side - pad * 2).padding(top = pad + 2.dp, bottom = pad, start = pad + 2.dp)) { Flex(name, flexType.headlineSmall, ink, room); Text(Fmt.short(address, 6, 4), style = words(12, ink), maxLines = 1); Spacer(GlanceModifier.defaultWeight()); net() } }
        else if (label && size.height > size.width + 48.dp) Column(GlanceModifier.fillMaxSize().padding(pad), Alignment.Bottom, Alignment.CenterHorizontally) { net() }
    }
}
private fun title(f: Family) = main(f).title

// ---------------------------------------------------------------- goal

@Composable
internal fun GoalBody(s: AppState) {
    val w = s.wallet ?: return Nobody(); val c = LocalContext.current; val k = GlanceTheme.colors; val size = LocalSize.current; val hide = s.shy(); val list = s.goalsOf(w).map { g -> val have = s.saved(g); Triple(g, have, (have ?: 0.0) / g.amount) }; val best = list.filter { it.third < 1 }.maxByOrNull { it.third } ?: list.firstOrNull()
    val inner = size.width - 32.dp; val low = size.height < 100.dp
    if (best == null) return Base(k.tertiaryContainer, open(c, "goal")) { if (!low) { Icon(R.drawable.h_flag, k.onTertiaryContainer, 28.dp); Spacer(GlanceModifier.defaultWeight()) }; Text(tr("На що збираєш?", "What are you saving for?"), style = words(16, k.onTertiaryContainer, true), maxLines = 2); Text(tr("Торкнись, щоб поставити ціль", "Tap to set a goal"), style = words(13, k.onTertiaryContainer), maxLines = 2) }
    val (g, have, share) = best; val done = have != null && share >= 1; val ground = if (done) k.primaryContainer else k.tertiaryContainer; val ink = if (done) k.onPrimaryContainer else k.onTertiaryContainer; val deep = ink; val on = ground
    val pct = if (hide || have == null) null else "${(share * 100).toInt().coerceIn(0, 100)}%"; val sums = if (done) tr("Назбирано!", "Reached!") else (if (hide) "••••" else if (have == null) "…" else Fmt.price(have, g.currency).removeSuffix("\u00A0" + Fmt.sign(g.currency))) + tr(" із ", " of ") + Fmt.price(g.amount, g.currency)
    val part = if (hide) 0f else share.toFloat().coerceIn(0f, 1f)
    val mark: @Composable (Dp) -> Unit = { m -> Box(GlanceModifier.size(m), Alignment.Center) { Image(ImageProvider(remember(done, m) { Ink.badge(c, done, m) }), null, GlanceModifier.size(m), colorFilter = ColorFilter.tint(deep)); Icon(if (done) R.drawable.h_trophy else goalIcon(g), on, m * .5f) } }
    val bar: @Composable (Dp) -> Unit = { m -> Box(GlanceModifier.width(m).height(14.dp)) { Image(ImageProvider(remember(m, part) { Ink.wave(c, m, part, false) }), null, GlanceModifier.fillMaxSize(), colorFilter = ColorFilter.tint(deep)); Image(ImageProvider(remember(m, part) { Ink.wave(c, m, part, true) }), pct?.let { tr("Назбирано {0}", "{0} saved", it) }, GlanceModifier.fillMaxSize(), colorFilter = ColorFilter.tint(deep)) } }
    Base(ground, open(c, "goals"), if (low) 12.dp else 16.dp) {
        if (low) Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) { val m = minOf(44.dp, size.height - 24.dp); mark(m); Spacer(GlanceModifier.width(12.dp)); val room = size.width - 36.dp - m
            Column(GlanceModifier.defaultWeight()) { Row(GlanceModifier.fillMaxWidth()) { Text(g.name, GlanceModifier.defaultWeight(), words(14, ink, true), maxLines = 1); if (pct != null) Text(pct, style = words(14, ink, true), maxLines = 1) }; Spacer(GlanceModifier.height(4.dp)); bar(room) } }
        else {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { mark(44.dp); Spacer(GlanceModifier.defaultWeight()); if (pct != null) Flex(pct, flexType.displaySmall.copy(fontSize = 30.sp), ink, inner - 56.dp) }
            Spacer(GlanceModifier.defaultWeight()); Text(g.name, style = words(15, ink, true), maxLines = if (size.height > 170.dp) 2 else 1); if (size.height >= 132.dp) Text(sums, style = words(12, ink), maxLines = 1); Spacer(GlanceModifier.height(6.dp)); bar(inner)
        }
    }
}

// ---------------------------------------------------------------- prices

/** The person's own and starred coins first, then the best known ones, so that the list is never short. */
internal fun watched(s: AppState): List<String> = (s.wallet?.let { w -> s.holdings(w).filter { (it.value ?: 0.0) > 0 }.mapNotNull { it.asset.cgId } }.orEmpty() + s.favorites + listOf("bitcoin", "ethereum", "solana", "binancecoin", "tron")).distinct()

@Composable
internal fun PricesBody(s: AppState, b: Board?, logos: Map<String, Bitmap>) {
    val c = LocalContext.current; val k = GlanceTheme.colors; val size = LocalSize.current; val head = size.height >= 130.dp; val row = 46.dp; val list = watched(s).mapNotNull { b?.find(it) }; val n = ((size.height - 20.dp - (if (head) 40.dp else 0.dp)) / row).toInt().coerceAtLeast(1)
    Base(k.surface, open(c, "market"), 10.dp) {
        if (head) Row(GlanceModifier.fillMaxWidth().height(40.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Flex(tr("Курси", "Prices"), flexType.titleLarge.copy(fontSize = 19.sp), k.primary, 120.dp); Spacer(GlanceModifier.defaultWeight())
            if (b != null) Text(Fmt.time(b.at), style = words(12, k.onSurfaceVariant), maxLines = 1); Box(GlanceModifier.size(40.dp).clickable(actionRunCallback<Pull>()), Alignment.Center) { Icon(R.drawable.h_arrow_path, k.onSurfaceVariant, 18.dp, tr("Оновити курси", "Refresh the prices")) }
        }
        if (list.isEmpty()) Text(tr("Дізнаюся ціни", "Getting the prices"), GlanceModifier.padding(8.dp), words(14, k.onSurfaceVariant))
        list.take(n).forEach { x -> val up = (x.change24 ?: 0.0) >= 0; val tone = if (x.change24 == null) k.onSurfaceVariant else move(s, up)
            Row(GlanceModifier.fillMaxWidth().height(row).padding(horizontal = 8.dp).clickable(open(c, "coin:${x.id}")), verticalAlignment = Alignment.CenterVertically) {
                val logo = logos[x.id]; if (size.width < 200.dp) Unit else if (logo != null) Image(ImageProvider(logo), null, GlanceModifier.size(28.dp)) else Box(GlanceModifier.size(28.dp).fill(R.drawable.w_dot, k.secondaryContainer), Alignment.Center) { Text(x.symbol.take(1), style = words(13, k.onSecondaryContainer, true)) }
                if (size.width >= 200.dp) Spacer(GlanceModifier.width(10.dp)); Text(x.symbol, GlanceModifier.defaultWeight(), words(15, bold = true), maxLines = 1)
                if (size.width >= 250.dp && x.spark.size > 2) { Image(ImageProvider(remember(x.spark) { Ink.spark(c, x.spark, 56.dp, 24.dp) }), null, GlanceModifier.width(56.dp).height(24.dp), colorFilter = ColorFilter.tint(tone)); Spacer(GlanceModifier.width(12.dp)) }
                Column(horizontalAlignment = Alignment.End) { Text(Fmt.price(x.usd * s.rate, s.settings.currency), style = words(14, bold = true, align = TextAlign.End), maxLines = 1); Text(x.change24?.let { Fmt.percent(it) } ?: "", style = words(12, tone, align = TextAlign.End), maxLines = 1) }
            } }
    }
}

// ---------------------------------------------------------------- the widgets themselves

abstract class Tile : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    @Composable protected abstract fun Body(s: AppState, repo: Repo)
    protected open suspend fun ready(c: Context, repo: Repo) {}
    override suspend fun provideGlance(context: Context, id: GlanceId) { val repo = App.repo(context); ready(context, repo); provideContent { val s by repo.store.state.collectAsState(); Themed(s) { Body(s, repo) } } }
}
class BalanceTile : Tile() { @Composable override fun Body(s: AppState, repo: Repo) = BalanceBody(s) }
class CardTile : Tile() { @Composable override fun Body(s: AppState, repo: Repo) = CardBody(s, currentState(NET) ?: 0); companion object { val NET = intPreferencesKey("net") } }
class GoalTile : Tile() { @Composable override fun Body(s: AppState, repo: Repo) = GoalBody(s) }
class PricesTile : Tile() {
    @Volatile private var logos = emptyMap<String, Bitmap>()
    override suspend fun ready(c: Context, repo: Repo) { logos = logos(c, repo.market.board.value, watched(repo.store.now).take(8)) }
    @Composable override fun Body(s: AppState, repo: Repo) { val b by repo.market.board.collectAsState(); PricesBody(s, b, logos) }
}
internal suspend fun logos(c: Context, b: Board?, ids: List<String>): Map<String, Bitmap> = coroutineScope { ids.mapNotNull { b?.find(it) }.map { x -> async(Dispatchers.IO) { x.image?.let { u -> withTimeoutOrNull(5000) { runCatching {
    (coil3.SingletonImageLoader.get(c).execute(coil3.request.ImageRequest.Builder(c).data(u).size(96).allowHardware(false).build()) as? coil3.request.SuccessResult)?.image?.toBitmap()?.let(::round) }.getOrNull() } }?.let { x.id to it } } }.awaitAll().filterNotNull().toMap() }
private fun round(b: Bitmap): Bitmap { val n = minOf(b.width, b.height); val o = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); android.graphics.Canvas(o).drawCircle(n / 2f, n / 2f, n / 2f, android.graphics.Paint(3).apply { shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) }); return o }

abstract class TileReceiver(final override val glanceAppWidget: Tile) : GlanceAppWidgetReceiver() {
    /** The first one on the home screen should not wait a quarter of an hour for its numbers. */
    override fun onEnabled(context: Context) { super.onEnabled(context); Tiles.pull(context) }
}
class BalanceReceiver : TileReceiver(BalanceTile())
class CardReceiver : TileReceiver(CardTile())
class GoalReceiver : TileReceiver(GoalTile())
class PricesReceiver : TileReceiver(PricesTile())

class Hide : ActionCallback { override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) { val r = App.repo(context); r.store.settings { it.copy(hideOnTiles = true) }; r.store.save(); Tiles.redraw(context) } }
class NextNet : ActionCallback { override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) { updateAppWidgetState(context, glanceId) { it[CardTile.NET] = (it[CardTile.NET] ?: 0) + 1 }; CardTile().update(context, glanceId) } }
class Pull : ActionCallback { override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) { val r = App.repo(context); withTimeoutOrNull(9000) { runCatching { r.market.update(watched(r.store.now)) } }; PricesTile().update(context, glanceId) } }

enum class TileKind(val receiver: Class<out TileReceiver>, val make: () -> Tile, val uk: String, val en: String, val ukAbout: String, val enAbout: String, val shot: Int) {
    BALANCE(BalanceReceiver::class.java, ::BalanceTile, "Баланс", "Balance", "Сума, зміна за добу й кнопки", "The total, the day's change and buttons", R.drawable.w_shot_balance),
    CARD(CardReceiver::class.java, ::CardTile, "Моя картка", "My card", "QR-код, щоб тобі надіслали гроші", "A QR code for others to send you money", R.drawable.w_shot_card),
    GOAL(GoalReceiver::class.java, ::GoalTile, "Ціль", "Goal", "Скільки вже назбирано", "How much is already saved", R.drawable.w_shot_goal),
    PRICES(PricesReceiver::class.java, ::PricesTile, "Курси", "Prices", "Твої та обрані монети", "Your own and starred coins", R.drawable.w_shot_prices),
}

/** Keeps the widgets in step with the app. */
object Tiles {
    suspend fun has(c: Context, k: TileKind) = runCatching { GlanceAppWidgetManager(c).getGlanceIds(k.make().javaClass).isNotEmpty() }.getOrDefault(false)
    suspend fun any(c: Context) = TileKind.entries.any { has(c, it) }
    suspend fun redraw(c: Context) { for (k in TileKind.entries) if (has(c, k)) try { k.make().updateAll(c) } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Skhovok", "widget", e) } }
    fun pull(c: Context) = WorkManager.getInstance(c).enqueueUniqueWork("tiles", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<WatchWorker>().setConstraints(androidx.work.Constraints(requiredNetworkType = NetworkType.CONNECTED)).build())

    /** Everything a widget shows, so that it is drawn again only when something of it has changed. */
    private fun face(s: AppState): List<Any?> { val w = s.wallet; val l = w?.let { s.holdings(it) }.orEmpty()
        return listOf(w?.id, w?.name, w?.addresses, s.settings.copy(autoLockSeconds = 0, biometrics = false, haptics = false), w?.let { s.cards[it.id] }, w?.let { s.goalsOf(it) }.orEmpty().map { it to s.saved(it)?.toLong() }, Fmt.money(l.sumOf { it.value ?: 0.0 }, s.settings.currency), l.filter { it.raw.signum() > 0 }.map { it.asset.id to it.change?.toInt() }, s.favorites, s.walletData.updatedAt > 0) }
    @OptIn(FlowPreview::class)
    fun follow(c: Context, repo: Repo) = repo.scope.launch(Dispatchers.Default) { combine(repo.store.state.map(::face).distinctUntilChanged(), repo.market.board.map { it?.at }.distinctUntilChanged()) { a, b -> a to b }.drop(1).debounce(1200).collect { redraw(c) } }
}
