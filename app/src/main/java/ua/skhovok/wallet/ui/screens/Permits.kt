package ua.skhovok.wallet.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import ua.skhovok.wallet.ui.theme.*

/** What the app may ask the phone for. Nothing else is ever asked: no contacts, no files, no place. */
enum class Permit(val icon: Int, val tint: Tint) {
    NOTICES(R.drawable.h_bell, Tint.AMBER), CAMERA(R.drawable.h_camera, Tint.MINT), UPDATES(R.drawable.h_arrow_down_tray, Tint.VIOLET);
    companion object {
        private fun lacks(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) != PackageManager.PERMISSION_GRANTED
        /** Those that this phone knows of and has not given yet. App stores install updates by themselves. */
        fun missing(ctx: Context): List<Permit> = buildList {
            if (Build.VERSION.SDK_INT >= 33 && lacks(ctx, Manifest.permission.POST_NOTIFICATIONS)) add(NOTICES)
            if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) && lacks(ctx, Manifest.permission.CAMERA)) add(CAMERA)
            if (BuildConfig.SELF && runCatching { !ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(false)) add(UPDATES)
        }
    }
}

/** The first page a new person sees: one permission after another, each with its reason. Any of them may be put off, and the app works without them. */
@Composable
fun PermitScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current; val repo = LocalRepo.current; val c = MaterialTheme.colorScheme
    val list = rememberSaveable { ArrayList(Permit.missing(ctx).map { it.name }) }.map { Permit.valueOf(it) }; var at by rememberSaveable { mutableIntStateOf(0) }
    fun next() { if (at < list.lastIndex) at++ else { repo.store.update { it.copy(asked = true) }; onDone() } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { next() }; val visit = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { next() }
    if (list.isEmpty()) { LaunchedEffect(Unit) { next() }; return }
    BackHandler(at > 0) { at-- }
    fun allow(p: Permit) { runCatching { when (p) {
        Permit.NOTICES -> ask.launch(Manifest.permission.POST_NOTIFICATIONS); Permit.CAMERA -> ask.launch(Manifest.permission.CAMERA)
        // Some phones close the app when this switch is turned, so the page has to count as seen before that.
        Permit.UPDATES -> { repo.store.update { it.copy(asked = true) }; visit.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))) }
    } }.onFailure { next() } }
    val step = tr("Крок {0} з {1}", "Step {0} of {1}", at + 1, list.size)
    Column(Modifier.fillMaxSize().background(c.surfaceContainer).systemBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.wide().padding(top = 8.dp, bottom = 20.dp).clearAndSetSemantics { contentDescription = step }, Arrangement.spacedBy(6.dp)) { list.indices.forEach { i -> val full by animateFloatAsState(if (i <= at) 1f else 0f, tween(300), label = "step")
            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(c.surfaceContainerHighest)) { Box(Modifier.fillMaxWidth(full).fillMaxHeight().clip(CircleShape).background(c.primary)) } } }
        AnimatedContent(at, Modifier.weight(1f), transitionSpec = { val d = if (targetState > initialState) 1 else -1; (slideInHorizontally(tween(320)) { d * it / 5 } + fadeIn(tween(240, 60))) togetherWith (slideOutHorizontally(tween(260)) { -d * it / 8 } + fadeOut(tween(140))) }, label = "permit") { i -> val p = list[i]
            Column(Modifier.wide()) {
                Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(44.dp)).background(p.tint.paper), Alignment.Center) { Badge_(p.icon, when (p) { Permit.NOTICES -> MaterialShapes.Pentagon; Permit.CAMERA -> MaterialShapes.Cookie9Sided; Permit.UPDATES -> MaterialShapes.Cookie7Sided }, p.tint.ink, p.tint.paper, 176.dp) }
                Text(when (p) { Permit.NOTICES -> tr("Сповіщення", "Notifications"); Permit.CAMERA -> tr("Камера", "Camera"); Permit.UPDATES -> tr("Оновлення", "Updates") }, Modifier.padding(top = 24.dp, bottom = 8.dp).semantics { heading() }, style = MaterialTheme.typography.displaySmall)
                Text(when (p) { Permit.NOTICES -> tr("Скажу, коли прийдуть гроші, завершиться переказ або вийде оновлення.", "I'll tell you when money comes in, a transfer is done or an update is out.")
                    Permit.CAMERA -> tr("Щоб сканувати QR-коди. Сама камера ніколи не вмикається.", "To scan QR codes. The camera never turns on by itself.")
                    Permit.UPDATES -> tr("Щоб нові версії ставилися просто зі Сховку. Телефон відкриє свої налаштування: увімкни там перемикач і повернись сюди.", "So that new versions install right from Skhovok. The phone will open its settings: turn the switch on there and come back.") }, Modifier.padding(bottom = 24.dp), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
            }
        }
        BigButton(tr("Дозволити", "Allow"), { allow(list[at]) }, Modifier.wide()); TextButton({ next() }, Modifier.padding(top = 4.dp).heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = c.onSurfaceVariant)) { Text(tr("Не зараз", "Not now"), style = MaterialTheme.typography.titleMedium) }
    }
}
