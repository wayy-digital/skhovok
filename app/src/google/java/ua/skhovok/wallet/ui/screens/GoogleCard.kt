package ua.skhovok.wallet.ui.screens

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.android.gms.pay.Pay
import com.google.android.gms.pay.PayApiAvailabilityStatus
import com.google.android.gms.pay.PayClient
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import kotlin.coroutines.resume

/** Puts the visiting card into Google Wallet. Google knows the app by its signature, so there is no secret here and nothing goes through a server of Skhovok. */
object GoogleCard {
    private const val CODE = 4711
    /** Null for a card that was added, otherwise what went wrong. Closing Google's window is not a mistake and says nothing. */
    val answers = MutableSharedFlow<String?>(extraBufferCapacity = 1)
    /** Not every phone has Google Wallet, and not every country. */
    suspend fun ready(ctx: Context): Boolean = BuildConfig.GOOGLE_ISSUER.isNotEmpty() && suspendCancellableCoroutine { c ->
        runCatching { Pay.getClient(ctx).getPayApiAvailabilityStatus(PayClient.RequestType.SAVE_PASSES).addOnCompleteListener { if (c.isActive) c.resume(it.isSuccessful && it.result == PayApiAvailabilityStatus.AVAILABLE) } }.onFailure { if (c.isActive) c.resume(false) }
    }
    fun save(a: Activity, pass: String) { runCatching { Pay.getClient(a).savePasses(pass, a, CODE) }.onFailure { answers.tryEmit(it.message.orEmpty()) } }
    fun heard(code: Int, result: Int, data: Intent?) { if (code == CODE && result != Activity.RESULT_CANCELED) answers.tryEmit(if (result == Activity.RESULT_OK) null else data?.getStringExtra(PayClient.EXTRA_API_ERROR_MESSAGE) ?: "$result") }
}

/** Google's own button, drawn as its rules ask: the same shape, colors and words. */
@Composable
fun GoogleCardButton(w: Wallet, look: CardLook, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current; val activity = LocalActivity.current ?: return; val say = LocalSay.current
    val ready by produceState(false) { value = GoogleCard.ready(ctx.applicationContext) }; if (!ready) return
    LaunchedEffect(Unit) { GoogleCard.answers.collect { say(if (it == null) tr("Картку додано в Google Гаманець", "The card is in Google Wallet") else tr("Google не додав картку. {0}", "Google did not add the card. {0}", it)) } }
    Column(modifier, Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(Color(0xFF1F1F1F)).border(1.dp, Color(0xFF747775), CircleShape).clickable(role = Role.Button) {
            GoogleCard.save(activity, GooglePass.json(BuildConfig.GOOGLE_ISSUER, BuildConfig.GOOGLE_MAIL, look.name.ifBlank { unnamed() }, CardCode.link(look, w.addresses)))
        }.semantics { contentDescription = "Add to Google Wallet" }, Alignment.Center) { Image(painterResource(R.drawable.add_to_google_wallet_button_foreground), null, Modifier.size(227.dp, 26.dp)) }
        Text(tr("Картка з ім'ям і QR-кодом для всіх мереж. Google зберігатиме ім'я й адреси в себе.", "A card with your name and one QR code for all networks. Google will keep the name and the addresses."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
