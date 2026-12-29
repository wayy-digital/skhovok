package ua.skhovok.wallet.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import ua.skhovok.wallet.ui.theme.*

/** The old version crossed out, the new one large, and an arrow up. */
@Composable
private fun UpdateHead(r: Release) { val c = MaterialTheme.colorScheme; val old = tr("У тебе {0}", "You have {0}", BuildConfig.VERSION_NAME)
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(32.dp), color = c.lead, contentColor = c.onLead) { Row(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(BuildConfig.VERSION_NAME, Modifier.clearAndSetSemantics { contentDescription = old }, style = MaterialTheme.typography.titleMedium.copy(textDecoration = TextDecoration.LineThrough), color = c.onLead.copy(alpha = .7f))
            FitText(r.version, MaterialTheme.typography.displayMedium); Text(tr("Вийшло оновлення", "An update is out"), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium) }
        Badge_(R.drawable.h_arrow_up, MaterialShapes.Cookie9Sided, c.onLead, c.lead, 92.dp)
    } }
}

/** What has changed, and the button; [later] stands beside it when there is something to put off. */
@Composable
fun UpdateBody(r: Release, later: (() -> Unit)? = null) {
    val repo = LocalRepo.current; val ctx = LocalContext.current; val st by Updater.state.collectAsState(); val c = MaterialTheme.colorScheme
    // Android may send the person to its settings and never answer; coming back with nothing installed brings the button back.
    val scope = rememberWork(); LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (Updater.state.value == Updater.State.Installing) scope.launch { delay(10_000); Updater.state.compareAndSet(Updater.State.Installing, Updater.State.Idle) } }
    UpdateHead(r); val lines = r.lines(appLang.tag)
    if (lines.isNotEmpty()) Column(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(10.dp)) { Text(tr("Що нового", "What's new"), style = MaterialTheme.typography.titleLarge)
        lines.forEach { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { HIcon(R.drawable.h_check_circle, size = 22.dp, tint = c.primary); Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge) } } }
    when (val x = st) {
        is Updater.State.Loading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(tr("Завантажую: {0}%", "Downloading: {0}%", (x.part * 100).toInt()), style = MaterialTheme.typography.titleSmall); LinearWavyProgressIndicator({ x.part }, Modifier.fillMaxWidth()) }
        Updater.State.Installing -> Text(tr("Встановлюю. Сховок закриється, потім відкрий його знову.", "Installing. Skhovok will close; open it again afterwards."), style = MaterialTheme.typography.titleSmall)
        else -> { if (x is Updater.State.Failed) Note(x.text, Tone.DANGER)
            // Belongs to the app rather than to this screen: leaving must not break the download.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { if (later != null) BigButton(tr("Пізніше", "Later"), later, Modifier.weight(1f), paint = quietPaint())
                BigButton(tr("Оновити", "Update"), { repo.scope.launch { Updater.run(ctx.applicationContext, repo.feed.base, r) } }, Modifier.weight(1f), if (later == null) R.drawable.h_arrow_down_tray else null) }
            if (!remember { ctx.packageManager.canRequestPackageInstalls() }) Text(tr("Уперше телефон попросить дозволити встановлення зі Сховку. Гаманці й налаштування лишаться на місці.", "The first time, the phone will ask to allow installs from Skhovok. Wallets and settings stay in place."), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
    }
}

@Composable
fun UpdateCard(r: Release, modifier: Modifier = Modifier) = Panel(modifier.animateContentSize(), shape = RoundedCornerShape(40.dp), padding = PaddingValues(10.dp)) { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { UpdateBody(r) } }

/** Slides up once for each release; after that the card on the home screen remains. */
@Composable
fun UpdateSheet() {
    val repo = LocalRepo.current; val s by appState(); val r = s.link.newer() ?: return; if (s.link.offered == r.code) return
    fun done() = repo.store.update { it.copy(link = it.link.copy(offered = r.code)) }
    Sheet({ done() }) { UpdateBody(r) { done() } }
}

/** The switch, the check by hand and the permission, on the page about the app. */
@Composable
fun UpdateSettings() {
    val repo = LocalRepo.current; val ctx = LocalContext.current; val say = LocalSay.current; val s by appState(); val scope = rememberWork(); val r = s.link.newer()
    var may by remember { mutableStateOf(ctx.packageManager.canRequestPackageInstalls()) }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { may = ctx.packageManager.canRequestPackageInstalls() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (r != null) UpdateCard(r)
        if (s.settings.autoUpdate && android.os.Build.VERSION.SDK_INT >= 31 && !may) Note(tr("Щоб оновлення ставали самі, один раз дозволь Сховку встановлювати їх.", "For updates to install themselves, allow Skhovok to install them once."), action = tr("Дозволити", "Allow")) { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + ctx.packageName))) } }
        Group(tr("Оновлення", "Updates")) {
            switch(tr("Оновлювати автоматично", "Update automatically"), tr("Нова версія встановлюється сама, коли застосунок закрито", "A new version installs itself while the app is closed"), R.drawable.h_arrow_path, s.settings.autoUpdate) { on -> repo.store.settings { it.copy(autoUpdate = on) } }
            if (r == null) row(tr("Перевірити зараз", "Check now"), icon = R.drawable.h_arrow_down_tray, trailing = {}) { scope.launch { say(try { repo.feed.pull(); if (repo.store.now.link.newer() == null) tr("У тебе найновіша версія", "You have the latest version") else tr("Вийшло оновлення", "An update is out") } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; explain(e) }) } }
        }
    }
}
