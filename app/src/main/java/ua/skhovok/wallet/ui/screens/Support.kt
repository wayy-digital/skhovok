package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import ua.skhovok.wallet.ui.theme.*
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.roundToInt

/** The plate in the settings. */
@Composable
fun SupportCard(onClick: () -> Unit) = Surface(onClick, Modifier.fillMaxWidth().press(), shape = RoundedCornerShape(32.dp), color = Tint.VIOLET.paper, contentColor = Tint.VIOLET.ink) { Row(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    Badge_(R.drawable.h_heart, MaterialShapes.Cookie9Sided, Tint.VIOLET.ink, Tint.VIOLET.paper); Text(tr("Підтримати розробника", "Support the developer"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); HIcon(R.drawable.h_chevron_right, size = 18.dp)
} }

/** What [usd] dollars come to in this coin, rounded down to four meaningful digits. */
private fun part(s: AppState, a: Asset, usd: Int): BigDecimal? = s.price(a)?.takeIf { it > 0 }?.let { p -> BigDecimal(usd * s.rate / p).round(MathContext(4, RoundingMode.DOWN)).setScale(minOf(a.decimals, 8), RoundingMode.DOWN).stripTrailingZeros() }?.takeIf { it.signum() > 0 }

/** A sum set by the slider, a coin, and one button. The addresses wait in a sheet for those who pay from elsewhere. */
@Composable
fun SupportScreen() {
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val c = MaterialTheme.colorScheme; val haptic = LocalHapticFeedback.current; val v = Tint.VIOLET
    var usd by rememberSaveable { mutableIntStateOf(3) }; var pick by rememberSaveable { mutableStateOf<String?>(null) }; var list by remember { mutableStateOf(false) }
    val coins = Support.coins(s, w, 1.0).take(6); val rich = Support.coins(s, w, usd.toDouble()).map { it.asset.id }.toSet(); val coin = coins.firstOrNull { it.asset.id == pick && it.asset.id in rich } ?: coins.firstOrNull { it.asset.id in rich }; val sum = coin?.let { part(s, it.asset, usd) }
    Screen(tr("Подяка", "Say thanks"), { nav.back() }, bottom = {
        if (w.canSign) BigButton(tr("Подякувати", "Say thanks"), { nav.go(SendPage(coin!!.asset.id, Support.addresses.getValue(coin.asset.net.family), sum!!.toPlainString())) }, icon = R.drawable.h_heart, enabled = sum != null, paint = ButtonDefaults.buttonColors(v.paper, v.ink))
        PlainButton(tr("Скопіювати адресу", "Copy an address"), { list = true }, R.drawable.h_document_duplicate, Modifier.align(Alignment.CenterHorizontally))
    }) {
        item { Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(40.dp), color = v.paper, contentColor = v.ink) { Box {
            HIcon(R.drawable.h_heart, null, Modifier.align(Alignment.TopEnd).offset(34.dp, (-30).dp), 210.dp, v.ink.copy(alpha = .1f))
            if (!w.canSign) Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 110.dp, bottom = 26.dp)) { Text(tr("Дякую, що ти тут", "Thank you for being here"), style = MaterialTheme.typography.headlineMedium) }
            else Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 72.dp, bottom = 20.dp)) { val label = tr("Моя подяка", "My thanks")
                Text(label, style = MaterialTheme.typography.titleMedium); FitText("$usd $", MaterialTheme.typography.displayLarge.copy(fontSize = 84.sp, lineHeight = 92.sp)); Spacer(Modifier.height(10.dp))
                Slider(usd.toFloat(), { x -> val n = x.roundToInt(); if (n != usd) { usd = n; haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) } }, Modifier.semantics { contentDescription = label; stateDescription = "$usd $" }, valueRange = 1f..50f,
                    colors = SliderDefaults.colors(thumbColor = v.ink, activeTrackColor = v.ink, inactiveTrackColor = v.ink.copy(alpha = .22f), inactiveTickColor = v.ink))
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("1 $", style = MaterialTheme.typography.titleSmall); Text("50 $", style = MaterialTheme.typography.titleSmall) } }
        } } }
        if (w.canSign && coins.isNotEmpty()) item { Column { SectionTitle(tr("Чим", "With what")); Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { coins.chunked(3).forEach { l -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
            l.forEach { h -> val on = h.asset.id == coin?.asset?.id; val can = h.asset.id in rich; val name = h.asset.symbol + ", " + h.asset.net.title
                Surface(selected = on, onClick = { pick = h.asset.id; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }, modifier = Modifier.weight(1f).fillMaxHeight().alpha(if (can) 1f else .4f).semantics { contentDescription = name; role = Role.RadioButton }, enabled = can, shape = RoundedCornerShape(28.dp), color = c.surfaceBright, contentColor = c.onSurface, border = if (on) BorderStroke(3.dp, v.paper) else null) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) { AssetLogo(h.asset, 44.dp); Spacer(Modifier.height(8.dp)); FitText(h.asset.symbol, MaterialTheme.typography.titleMedium); FitText(part(s, h.asset, usd)?.let { Fmt.amount(it) } ?: "", MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) } } }
            repeat(3 - l.size) { Spacer(Modifier.weight(1f)) } } } } } }
        if (w.canSign && coin == null) item { Note(tr("У цьому гаманці немає монети на таку суму. Вибери меншу або скопіюй адресу нижче.", "This wallet has no coin worth that much. Choose less or copy an address below.")) }
        item { Text(tr("Сховок безкоштовний і без реклами. Він живе з {0} від обмінів і {1} від проданих тут картинок. Якщо хочеш, подякуй будь-якою сумою.", "Skhovok is free and has no ads. It lives on {0} of swaps and {1} of the pictures sold here. If you like, say thanks with any amount.", Fmt.rate(Cut.percent(Cut.SWAP)), Fmt.rate(Cut.percent(Cut.PICTURE))) + " " + tr("Це добровільно й нічого не змінює в застосунку. Скасувати переказ не можна.", "This is voluntary and changes nothing in the app. A transfer cannot be undone."), Modifier.padding(horizontal = 4.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
    }
    if (list) SupportList { list = false }
}

@Composable
private fun SupportList(onClose: () -> Unit) { val ctx = LocalContext.current; val haptic = LocalHapticFeedback.current; var copied by remember { mutableStateOf<Family?>(null) }
    Sheet(onClose, tr("Скопіювати адресу", "Copy an address")) { Group { Support.addresses.forEach { (f, a) -> val on = copied == f
        row(if (f == Family.EVM) tr("{0} та сумісні мережі", "{0} and compatible networks", main(f).title) else main(f).title, a, leading = { NetLogo(main(f), 36.dp) }, selected = on, trailing = { HIcon(if (on) R.drawable.h_check else R.drawable.h_document_duplicate, if (on) tr("Скопійовано", "Copied") else tr("Копіювати", "Copy"), size = 22.dp) }) { copy(ctx, a); copied = f; haptic.performHapticFeedback(HapticFeedbackType.Confirm) } } } }
}

/** Every language in its own words, with the phone's one first. */
@Composable
fun LangSheet(onClose: () -> Unit) { val repo = LocalRepo.current; val s by appState(); val now = s.settings.tongue
    fun set(l: Lang) { repo.store.settings { it.copy(tongue = l) }; appLang = l.real(); onClose() }
    Sheet(onClose, tr("Мова", "Language")) { androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 560.dp).clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Group { row(tr("Як у телефоні", "Same as the phone"), Lang.AUTO.real().title, R.drawable.h_device_phone_mobile, selected = now == Lang.AUTO, trailing = { RadioButton(now == Lang.AUTO, null) }) { set(Lang.AUTO) } } }
        item { Group { Lang.all.forEach { l -> row(l.title, selected = l == now, trailing = { RadioButton(l == now, null) }) { set(l) } } } }
    } }
}
