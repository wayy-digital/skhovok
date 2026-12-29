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
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val st = s.settings; val ctx = LocalContext.current; var ok by remember { mutableStateOf(Notices.allowed(ctx)) }; LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ok = Notices.allowed(ctx) }
    Screen(tr("Сповіщення", "Notifications"), { nav.back() }) {
        if (!ok) item { Note(tr("Телефон не дозволяє Сховку показувати сповіщення.", "The phone does not let Skhovok show notifications."), Tone.WARN, action = tr("Дозволити", "Allow")) { runCatching { ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) } } }
        item { Group {
            switch(tr("Гроші", "Money"), tr("Надходження, перекази та обміни", "Incoming funds, payments and swaps"), R.drawable.h_banknotes, st.tellMoney) { on -> repo.store.settings { it.copy(tellMoney = on) } }
            switch(tr("Цілі", "Goals"), tr("Коли назбиралась уся сума", "When the whole sum is there"), R.drawable.h_flag, st.tellGoals) { on -> repo.store.settings { it.copy(tellGoals = on) } }
            switch(tr("Новини Сховку", "Skhovok news"), if (!BuildConfig.SELF) tr("Попередження від розробника", "Warnings from the developer") else tr("Нові версії й попередження від розробника", "New versions and warnings from the developer"), R.drawable.h_arrow_down_tray, st.tellNews) { on -> repo.store.settings { it.copy(tellNews = on) } }
            row(tr("Ціни монет", "Coin prices"), s.alerts.size.let { if (it == 0) tr("Не стежу за жодною", "Watching none") else tr("Стежу: {0}", "Watching: {0}", it) }, R.drawable.h_bell_alert) { nav.go(AlertsPage) }
        } }
        item { Text(tr("Перевірка йде приблизно раз на 15 хвилин. Якщо телефон економить батарею, сповіщення може прийти пізніше.", "The app checks about every 15 minutes. If the phone is saving battery, a notice may come later."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
