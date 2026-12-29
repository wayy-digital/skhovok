package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

/** Everything a person puts money by with: a deposit across the page, the safe and a goal side by side, and what is over in the archive. */
@Composable
fun SavingsScreen() {
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val c = MaterialTheme.colorScheme; val hide = s.settings.hideBalances; val d = rememberDeposits(s, w); val cur = s.settings.currency
    val works = d.mine.sumOf { o -> (s.price(o.asset) ?: 0.0) * o.asset.amount(d.held(o)).toDouble() }; val best = d.offers.maxOfOrNull { it.apy }
    val shut = s.shut(w); val put = shut.sumOf { x -> (s.price(x.asset) ?: 0.0) * x.asset.amount(x.amount).toDouble() }
    val goal = s.nearest(w)
    Screen(tr("Накопичення", "Savings"), { nav.back() }) {
        item("deposit") { Part(R.drawable.h_banknotes, MaterialShapes.Cookie9Sided, tr("Депозит", "Deposit"), when {
            d.mine.isNotEmpty() && hide -> tr("Гроші працюють", "Your money is at work"); works > 0 -> tr("Працює {0}", "At work: {0}", "≈\u00A0" + Fmt.money(works, cur)); d.mine.isNotEmpty() -> tr("Гроші працюють", "Your money is at work")
            best != null -> tr("До {0} на рік, ставка плаває", "Up to {0} a year, the rate floats", Fmt.rate(best)); else -> tr("Монети приносять відсотки", "Coins that earn interest") },
            c.primaryContainer, c.onPrimaryContainer, c.primary, c.onPrimary, Modifier.fillMaxWidth()) { nav.go(EarnPage) } }
        item("two") { Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) { val half = Modifier.weight(1f).fillMaxHeight()
            Part(R.drawable.h_lock_closed, MaterialShapes.Cookie4Sided, tr("Сейф", "Safe"), when {
                shut.isEmpty() -> tr("Відклади суму на термін", "Put a sum away for a time"); hide || put <= 0 -> tr("Відкриється {0}", "Opens {0}", Fmt.dateTime(shut.minOf { it.until })); else -> tr("Закрито {0}", "Locked: {0}", "≈\u00A0" + Fmt.money(put, cur)) },
                c.surfaceBright, c.onSurface, c.tertiaryContainer, c.onTertiaryContainer, half) { nav.go(GoalsPage(safe = true)) }
            Part(goal?.let { goalIcon(it.first) } ?: R.drawable.h_flag, MaterialShapes.Cookie7Sided, tr("Ціль", "Goal"), goal?.let { (g, k) -> if (hide) g.name else "${g.name}, ${(k * 100).toInt().coerceIn(0, 100)}%" } ?: tr("На що збираєш?", "What are you saving for?"),
                c.surfaceBright, c.onSurface, c.secondaryContainer, c.onSecondaryContainer, half) { nav.go(GoalsPage()) } } }
        item("archive") { Box(Modifier.fillMaxWidth().padding(top = 8.dp), Alignment.Center) { SmallButton(tr("Архів", "Archive"), { nav.go(ArchivePage) }, icon = R.drawable.h_archive_box) } }
    }
}

@Composable
private fun Part(icon: Int, shape: androidx.graphics.shapes.RoundedPolygon, title: String, text: String, paper: Color, ink: Color, mark: Color, onMark: Color, modifier: Modifier, onClick: () -> Unit) =
    Surface(onClick, modifier.press(), shape = RoundedCornerShape(32.dp), color = paper, contentColor = ink) { Column(Modifier.padding(20.dp)) {
        Box(Modifier.size(60.dp).clip(shape.toShape()).background(mark), Alignment.Center) { HIcon(icon, size = 28.dp, tint = onMark) }
        Spacer(Modifier.height(28.dp)); FitText(title, MaterialTheme.typography.titleLarge)
        Text(text, Modifier.padding(top = 4.dp), color = ink.copy(alpha = .78f), style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
    } }

/** What is over: goals that were reached, safes that have opened, deposits taken back. */
@Composable
fun ArchiveScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val c = MaterialTheme.colorScheme; val hide = s.settings.hideBalances; var edit by remember { mutableStateOf<Goal?>(null) }
    val now = rememberNow(); val goals = s.goalsDone(w); val safes = s.safesOf(w).filter { !it.shut(now) }.sortedByDescending { it.until }; val back = remember(s.walletData.activity) { s.walletData.activity.filter { it.kind == TxKind.WITHDRAW && it.status == TxStatus.OK }.sortedByDescending { it.time }.take(50) }
    fun sum(a: Asset, v: java.math.BigInteger) = (if (hide) "••••" else Fmt.amount(a.amount(v))) + " " + a.symbol
    Screen(tr("Архів", "Archive"), { nav.back() }) {
        if (goals.isEmpty() && safes.isEmpty() && back.isEmpty()) item("none") { Empty(R.drawable.h_archive_box, tr("Архів порожній", "The archive is empty"), tr("Сюди потраплять досягнуті цілі, відкриті сейфи й зняті депозити.", "Goals you reach, safes that open and deposits you withdraw will come here.")) }
        if (goals.isNotEmpty()) item("goals") { Group(tr("Досягнуті цілі", "Goals reached")) { goals.forEach { g -> row(g.name, (if (hide) "" else goalSum(g) + " · ") + day(g.done!!), leading = { GoalMark(g, true, 42.dp) }) { edit = g } } } }
        if (safes.isNotEmpty()) item("safes") { Group(tr("Відкриті сейфи", "Opened safes")) { safes.forEach { x -> row(sum(x.asset, x.amount), tr("Відкрито {0}", "Opened {0}", day(x.until)), leading = { AssetLogo(x.asset, 42.dp) },
            trailing = { IconButton({ if (Clock.sure) repo.store.update { st -> st.copy(safes = st.safes.filter { it.id != x.id }) } }, enabled = Clock.sure) { HIcon(R.drawable.h_x_mark, tr("Прибрати зі списку", "Remove from the list"), size = 20.dp) } }) } } }
        if (back.isNotEmpty()) item("back") { Group(tr("Зняті депозити", "Withdrawn deposits")) { back.forEach { t -> row(sum(t.asset, t.amount), "${t.net.title} · ${day(t.time)}", leading = { AssetLogo(t.asset, 42.dp) }) { nav.go(TxPage(t.id)) } } } }
    }
    edit?.let { g -> GoalEdit(s, w, g) { edit = null } }
}
