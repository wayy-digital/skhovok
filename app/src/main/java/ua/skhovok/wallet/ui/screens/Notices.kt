package ua.skhovok.wallet.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

@Composable
fun NoticesScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val st = s.settings; val ctx = LocalContext.current; var ok by remember { mutableStateOf(Notices.allowed(ctx)) }; var awake by remember { mutableStateOf(Live.awake(ctx)) }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ok = Notices.allowed(ctx); awake = Live.awake(ctx) }
    Screen(tr("Сповіщення", "Notifications"), { nav.back() }) {
        if (!ok) item { Note(tr("Телефон не дозволяє Сховку показувати сповіщення.", "The phone does not let Skhovok show notifications."), Tone.WARN, action = tr("Дозволити", "Allow")) { runCatching { ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) } } }
        if (st.tellMoney) item { Group {
            switch(tr("Одразу", "At once"), tr("Телефон стежить за грошима постійно", "The phone watches your money all the time"), R.drawable.h_bolt, st.live) { on -> repo.store.update { it.copy(liveAsked = true, settings = it.settings.copy(live = on)) }; if (on && ok && !Live.awake(ctx)) Live.allow(ctx) }
        } }
        if (st.live && st.tellMoney && ok && !awake) item { Note(tr("Телефон присипляє Сховок, тому сповіщення можуть запізнюватися. Дозволь йому працювати у фоні.", "The phone puts Skhovok to sleep, so notices may be late. Let it work in the background."), Tone.WARN, action = tr("Дозволити", "Allow")) { Live.allow(ctx) } }
        item { Group {
            switch(tr("Гроші", "Money"), tr("Надходження, перекази та обміни", "Incoming funds, payments and swaps"), R.drawable.h_banknotes, st.tellMoney) { on -> repo.store.settings { it.copy(tellMoney = on) } }
            switch(tr("Цілі", "Goals"), tr("Коли назбиралась уся сума", "When the whole sum is there"), R.drawable.h_flag, st.tellGoals) { on -> repo.store.settings { it.copy(tellGoals = on) } }
            switch(tr("Новини Сховку", "Skhovok news"), if (!BuildConfig.SELF) tr("Попередження від розробника", "Warnings from the developer") else tr("Нові версії й попередження від розробника", "New versions and warnings from the developer"), R.drawable.h_arrow_down_tray, st.tellNews) { on -> repo.store.settings { it.copy(tellNews = on) } }
            row(tr("Ціни монет", "Coin prices"), s.alerts.size.let { if (it == 0) tr("Не стежу за жодною", "Watching none") else tr("Стежу: {0}", "Watching: {0}", it) }, R.drawable.h_bell_alert) { nav.go(AlertsPage) }
        } }
        item { Text(if (st.live && st.tellMoney) tr("З увімкненим екраном Сховок питає мережі кожні 10–15 секунд, а коли телефон спить, раз на пів хвилини чи хвилину. Батарея сідає трохи швидше. Тихий рядок «Сховок стежить» можна сховати: потримай його в шторці.", "With the screen on, Skhovok asks the networks every 10–15 seconds, and while the phone sleeps, every half a minute or minute. The battery runs down a little faster. The quiet line “Skhovok is watching” can be hidden: hold it in the notification shade.") else tr("Перевірка йде приблизно раз на 15 хвилин. Якщо телефон економить батарею, сповіщення може прийти пізніше.", "The app checks about every 15 minutes. If the phone is saving battery, a notice may come later."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Asked once, when there is a wallet and the phone lets Skhovok show notices: whether to watch all the time. */
@Composable
fun LiveSheet() {
    val repo = LocalRepo.current; val s by appState(); val ctx = LocalContext.current
    if (s.liveAsked || s.settings.live || !s.settings.tellMoney || !s.asked) return
    // Not in the very first moment: the home screen should be seen before anything covers it.
    var ready by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { kotlinx.coroutines.delay(2500); ready = Notices.allowed(ctx) }; if (!ready) return
    fun answer(on: Boolean) = repo.store.update { it.copy(liveAsked = true, settings = it.settings.copy(live = on)) }
    Sheet({ answer(false) }, tr("Казати про гроші одразу?", "Tell you about money at once?")) {
        Text(tr("Зараз Сховок перевіряє гаманці раз на 15 хвилин. Телефон може стежити постійно, тоді сповіщення зазвичай приходить за лічені секунди, а коли телефон спить, приблизно за хвилину.", "Skhovok now checks your wallets every 15 minutes. The phone can watch all the time; then a notice usually comes within seconds, or within about a minute while the phone sleeps."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Group {
            row(tr("Твої адреси не дізнається ніхто новий", "Nobody new learns your addresses"), tr("Мережі питає сам телефон, як і зараз", "The phone itself asks the networks, as it does now"), R.drawable.h_shield_check)
            row(tr("У шторці буде тихий рядок", "There will be a quiet line in the shade"), tr("«Сховок стежить». Так вимагає Android", "“Skhovok is watching”. Android requires it"), R.drawable.h_bell)
            row(tr("Батарея сяде трохи швидше", "The battery will run down a little faster"), tr("Вимкнути можна будь-коли в налаштуваннях", "It can be switched off in the settings at any time"), R.drawable.h_bolt)
        }
        BigButton(tr("Так, стежити", "Yes, watch"), { answer(true); if (!Live.awake(ctx)) Live.allow(ctx) }, Modifier.fillMaxWidth())
        BigButton(tr("Не треба", "No, thanks"), { answer(false) }, Modifier.fillMaxWidth(), tonal = true)
    }
}
