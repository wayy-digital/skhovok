package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

private val icons = listOf(R.drawable.h_flag to ("Прапор" to "Flag"), R.drawable.h_device_phone_mobile to ("Телефон" to "Phone"), R.drawable.h_computer_desktop to ("Комп'ютер" to "Computer"), R.drawable.h_paper_airplane to ("Подорож" to "Trip"),
    R.drawable.h_home to ("Дім" to "Home"), R.drawable.h_gift to ("Подарунок" to "Gift"), R.drawable.h_academic_cap to ("Навчання" to "Studies"), R.drawable.h_heart to ("Мрія" to "Dream"))

/** Round sums read better without the cents. */
private fun sum(v: Double, cur: String) = Fmt.money(v, cur).replace(Regex("[.,]00(?=\\D|$)"), "")
private fun ratio(g: Goal, have: Double?, hide: Boolean) = (if (hide) "••••" else if (have == null) "…" else sum(have, g.currency)) + tr(" із ", " of ") + sum(g.amount, g.currency)
internal fun goalIcon(g: Goal) = icons[g.icon.mod(icons.size)].first
internal fun goalSum(g: Goal) = sum(g.amount, g.currency)
internal fun day(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate().let { "%02d.%02d.%d".format(it.dayOfMonth, it.monthValue, it.year) }

@Composable
internal fun GoalMark(g: Goal, done: Boolean, size: Dp) { val c = MaterialTheme.colorScheme
    Box(Modifier.size(size).clip((if (done) MaterialShapes.Sunny else MaterialShapes.Cookie7Sided).toShape()).background(if (done) c.primary else c.tertiaryContainer), Alignment.Center) { HIcon(if (done) R.drawable.h_trophy else icons[g.icon.mod(icons.size)].first, size = size * .5f, tint = if (done) c.onPrimary else c.onTertiaryContainer) } }

/** The savings button of the home screen: a plain one at first, then with the nearest goal and how far it is. */
@Composable
fun GoalStrip(s: AppState, w: Wallet, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme; val hide = s.settings.hideBalances; val best = s.nearest(w)
    Surface(onClick, modifier.press(), shape = RoundedCornerShape(24.dp), color = c.surfaceContainerHighest) { Row(Modifier.heightIn(min = 58.dp).padding(start = 14.dp, end = 16.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (best == null) { HIcon(R.drawable.h_banknotes, tint = c.primary); Text(tr("Накопичення", "Savings"), Modifier.weight(1f), color = c.onSurface, style = MaterialTheme.typography.titleMedium); if (s.shut(w).isNotEmpty()) HIcon(R.drawable.h_lock_closed, tr("У сейфі є гроші", "There is money in the safe"), size = 18.dp, tint = c.onSurfaceVariant) }
        else { val (g, k) = best
            GoalMark(g, k >= 1, 40.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(7.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(tr("Накопичення", "Savings"), Modifier.alignByBaseline(), color = c.onSurface, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Row(Modifier.weight(1f).alignByBaseline(), Arrangement.End) { Text(g.name, Modifier.weight(1f, false), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!hide) Text(", ${(k * 100).toInt().coerceIn(0, 100)}%", style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant, maxLines = 1) }
                }
                LinearProgressIndicator({ if (hide) 0f else k.toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(6.dp), color = c.primary, trackColor = c.surfaceContainer, drawStopIndicator = {})
            } }
        HIcon(R.drawable.h_chevron_right, size = 18.dp, tint = c.onSurfaceVariant)
    } }
}

@Composable
fun GoalsScreen(add: Boolean) {
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val c = MaterialTheme.colorScheme; val hide = s.settings.hideBalances; val list = s.goalsOf(w)
    var open by remember { mutableStateOf(add && list.isEmpty()) }; var edit by remember { mutableStateOf<Goal?>(null) }; val now = System.currentTimeMillis()
    Screen(tr("Цілі", "Goals"), { nav.back() }, bottom = { BigButton(tr("Нова ціль", "New goal"), { edit = null; open = true }, icon = R.drawable.h_plus) }) {
        if (list.isEmpty()) item("none") { Empty(R.drawable.h_flag, tr("На що збираєш?", "What are you saving for?"), tr("Напиши назву й суму. Сховок рахуватиме, скільки вже є і скільки лишилося.", "Give it a name and a sum. Skhovok will count what is there and what is left.")) }
        list.forEach { g -> item(g.id) { val have = s.saved(g); val k = (have ?: 0.0) / g.amount; val done = have != null && k >= 1; val soft = if (done) c.onPrimaryContainer else c.onSurfaceVariant
            Surface({ edit = g; open = true }, Modifier.fillMaxWidth().animateItem(), shape = RoundedCornerShape(28.dp), color = if (done) c.primaryContainer else c.surfaceBright) { Column(Modifier.padding(18.dp), Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { GoalMark(g, done, 52.dp)
                    Column(Modifier.weight(1f)) { Text(g.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(ratio(g, have, hide), style = MaterialTheme.typography.bodyLarge, color = soft) }
                    if (!hide && have != null) Text("${(k * 100).toInt().coerceIn(0, 100)}%", style = MaterialTheme.typography.headlineSmall) }
                if (!done && !hide) LinearWavyProgressIndicator({ k.toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().semantics { contentDescription = tr("Назбирано {0}%", "{0}% saved", (k * 100).toInt()) })
                Text(when { done -> tr("Ціль досягнуто. Вітаю!", "Goal reached. Well done!"); hide -> tr("Суми сховано", "Amounts are hidden"); have == null -> tr("Чекаю на курс", "Waiting for the rate"); else -> tr("Лишилося ", "Left: ") + sum(g.amount - have, g.currency) + when {
                    g.until == null -> ""; g.until <= now -> tr(". Термін минув {0}", ". The date was {0}", day(g.until)); else -> tr(". До {0} треба по {1} на тиждень", ". By {0} it takes {1} a week", day(g.until), sum(g.weekly(have, now)!!, g.currency)) } }, style = MaterialTheme.typography.bodyMedium, color = soft)
            } } } }
        if (list.isNotEmpty()) item("note") { val shared = list.size > 1 && (list.any { it.symbol == null } || list.distinctBy { it.symbol }.size < list.size)
            Text((if (shared) tr("Кілька цілей можуть рахувати ті самі гроші. ", "Several goals may count the same money. ") else "") + tr("Гроші лишаються в гаманці, їх можна витратити будь-коли. Сума змінюється разом із курсом монет.", "The money stays in the wallet and can be spent at any time. The sum moves with the coins' prices."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
    }
    if (open) key(edit?.id) { GoalEdit(s, w, edit) { open = false } }
}

/** A goal being made or changed. Changing one from the archive starts it anew. */
@Composable
internal fun GoalEdit(s: AppState, w: Wallet, goal: Goal?, onClose: () -> Unit) { val repo = LocalRepo.current
    GoalSheet(s, w, goal, { g -> repo.store.update { st -> st.copy(goals = if (st.goals.any { it.id == g.id }) st.goals.map { if (it.id == g.id) g else it } else st.goals + g, reached = st.reached?.minus(g.id)) }; repo.store.save(); onClose() }, { g -> repo.store.update { st -> st.copy(goals = st.goals.filter { it.id != g.id }) }; onClose() }, onClose)
}

@Composable
private fun GoalSheet(s: AppState, w: Wallet, g: Goal?, save: (Goal) -> Unit, drop: (Goal) -> Unit, onClose: () -> Unit) {
    val haptic = LocalHapticFeedback.current; val c = MaterialTheme.colorScheme; val cur = g?.currency ?: s.settings.currency
    var name by remember { mutableStateOf(g?.name ?: "") }; var text by remember { mutableStateOf(g?.let { BigDecimal(it.amount.toString()).stripTrailingZeros().toPlainString().replace('.', Fmt.decimal) } ?: "") }; var icon by remember { mutableIntStateOf(g?.icon ?: 0) }; var symbol by remember { mutableStateOf(g?.symbol) }
    var months by remember { mutableIntStateOf(if (g?.until != null) -1 else 0) }; val sum = Fmt.parse(text)?.toDouble()?.takeIf { it > 0 && it < 1e12 }; val ready = sum != null && s.saved(Goal("", w.id, "", sum, cur, 0, symbol))?.let { it >= sum } == true
    val coins = (s.holdings(w).filter { it.raw.signum() > 0 && it.value != null }.map { it.asset.symbol } + listOfNotNull(g?.symbol)).distinct().take(6)
    Sheet(onClose, if (g == null) tr("Нова ціль", "New goal") else tr("Змінити ціль", "Edit the goal")) {
        Field(name, { name = it.take(30) }, tr("На що збираєш", "What for"), keyboard = KeyboardOptions(imeAction = ImeAction.Next))
        Field(text, { t -> if (t.length <= 14) text = t }, tr("Скільки треба, {0}", "How much, {0}", Fmt.sign(cur)), keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), error = if (text.isNotEmpty() && sum == null) tr("Введи суму числом", "Enter the sum as a number") else if (ready) tr("Стільки вже є. Постав більшу суму", "You already have that much. Enter a larger sum") else null)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { icons.forEachIndexed { i, (id, t) ->
            FilledTonalIconToggleButton(i == icon, { icon = i; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }, IconButtonDefaults.toggleableShapes(), Modifier.size(40.dp), colors = IconButtonDefaults.filledTonalIconToggleButtonColors(containerColor = c.surfaceContainerHighest, checkedContainerColor = c.primary, checkedContentColor = c.onPrimary)) { HIcon(id, tr(t.first, t.second), size = 20.dp) } } }
        if (coins.isNotEmpty()) { SectionTitle(tr("Що рахувати", "What to count")); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { (listOf<String?>(null) + coins).forEach { k -> Pick(k ?: tr("Увесь гаманець", "The whole wallet"), symbol == k) { symbol = k } } } }
        SectionTitle(tr("До якого часу", "By when"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (g?.until != null) Pick(day(g.until), months == -1) { months = -1 }
            listOf(0 to tr("Без терміну", "No date"), 1 to tr("Місяць", "A month"), 3 to tr("3 місяці", "3 months"), 6 to tr("Пів року", "6 months"), 12 to tr("Рік", "A year")).forEach { (n, t) -> Pick(t, months == n) { months = n } }
        }
        BigButton(tr("Зберегти", "Save"), { val at = System.currentTimeMillis(); haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            val until = when (months) { -1 -> g?.until; 0 -> null; else -> Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).plusMonths(months.toLong()).toInstant().toEpochMilli() }
            save(Goal(g?.id ?: UUID.randomUUID().toString(), w.id, name.trim(), sum!!, cur, icon, symbol, g?.since ?: at, until)) }, enabled = name.isNotBlank() && sum != null && !ready)
        if (g != null) BigButton(tr("Видалити ціль", "Delete the goal"), { drop(g) }, icon = R.drawable.h_trash, tonal = true)
    }
}
@Composable private fun Pick(t: String, on: Boolean, onClick: () -> Unit) = FilterChip(on, onClick, { Text(t) }, leadingIcon = if (on) { { HIcon(R.drawable.h_check, size = 16.dp) } } else null)
