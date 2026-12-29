package ua.skhovok.wallet.ui.screens

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import ua.skhovok.wallet.R
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import ua.skhovok.wallet.widget.TileKind

/** The four widgets with a button that puts each on the phone's home screen. */
@Composable
fun TilesScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val say = LocalSay.current; val ctx = LocalContext.current; val s by appState(); val c = MaterialTheme.colorScheme; val m = remember { AppWidgetManager.getInstance(ctx) }; val can = remember { runCatching { m.isRequestPinAppWidgetSupported }.getOrDefault(false) }
    Screen(tr("Віджети", "Widgets"), { nav.back() }) {
        item { Group { switch(tr("Показувати суми", "Show amounts"), if (s.settings.hideBalances) tr("Зараз суми сховано в усьому застосунку", "Amounts are hidden in the whole app now") else tr("Головний екран видно без PIN", "The home screen is seen without the PIN"), if (s.settings.hideOnTiles) R.drawable.h_eye_slash else R.drawable.h_eye, !s.settings.hideOnTiles) { on -> repo.store.settings { it.copy(hideOnTiles = !on) } } } }
        if (!can) item { Note(tr("Затисни порожнє місце на головному екрані телефона, вибери «Віджети» і знайди Сховок.", "Hold an empty spot on the phone's home screen, choose Widgets and find Skhovok.")) }
        TileKind.entries.forEach { k -> item(k.name) { Panel(padding = PaddingValues(16.dp)) {
            Image(painterResource(k.shot), null, Modifier.fillMaxWidth().heightIn(max = 190.dp).padding(vertical = 4.dp), contentScale = ContentScale.Fit)
            Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(tr(k.uk, k.en), style = MaterialTheme.typography.titleMedium); Text(tr(k.ukAbout, k.enAbout), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
                if (can) SmallButton(tr("Додати", "Add"), { if (!runCatching { m.requestPinAppWidget(ComponentName(ctx, k.receiver), null, null) }.getOrDefault(false)) say(tr("Телефон не дав додати. Затисни порожнє місце на головному екрані й вибери «Віджети».", "The phone refused. Hold an empty spot on the home screen and choose Widgets.")) }, icon = R.drawable.h_plus, filled = true)
            }
        } } }
        if (can) item { Text(tr("Розмір міняється, якщо затиснути віджет на головному екрані й потягнути за край.", "To resize a widget, hold it on the home screen and drag its edge."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
    }
}
