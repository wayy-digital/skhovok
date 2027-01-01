package ua.skhovok.wallet

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.data.*
import java.io.File
import java.nio.file.Files

/** Version 1.36.0 was tried on a phone and taken back. Whatever it has written down must not cost anybody the wallets. */
class TrialTest {
    @Test fun whatTheTrialVersionWroteIsStillRead() { val f = File(Files.createTempDirectory("t").toFile(), "state.json"); val usdc = Catalog.tokens.first { it.net == Net.ARBITRUM && it.symbol == "USDC" }
        val w = Wallet("w1", "Основний", WalletKind.entries.first(), mapOf(ua.skhovok.wallet.core.Family.EVM to "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045")); val tx = Tx("0x1", Net.ARBITRUM, TxKind.CONTRACT, usdc, java.math.BigInteger.TEN, "0x2", 1, TxStatus.OK)
        val text = json.encodeToString(AppState(wallets = listOf(w), currentId = "w1", data = mapOf("w1" to WalletData(activity = listOf(tx))))); assertTrue("\"kind\":\"CONTRACT\"" in text)
        f.writeText(text.replace("\"kind\":\"CONTRACT\"", "\"kind\":\"FUND\"").dropLast(1) + ""","social":{"me":{"id":"0a","nick":"x","addr":"0x1"},"follows":[{"key":"0x2","bell":true,"seen":["BTC:L"]}],"risk":true}}""")
        val s = Store(f, CoroutineScope(Job())).now; assertEquals("Основний", s.wallets.single().name); assertEquals(TxKind.CONTRACT, s.data["w1"]!!.activity.single().kind) }
}
