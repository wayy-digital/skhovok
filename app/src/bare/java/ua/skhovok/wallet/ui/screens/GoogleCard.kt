package ua.skhovok.wallet.ui.screens

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ua.skhovok.wallet.data.CardLook
import ua.skhovok.wallet.data.Wallet

/** F-Droid takes only free code, and Google's library is not free: here the card for Google Wallet is simply missing. */
object GoogleCard { fun heard(code: Int, result: Int, data: Intent?) {} }
@Composable fun GoogleCardButton(w: Wallet, look: CardLook, modifier: Modifier = Modifier) {}
