package ua.skhovok.wallet

import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*

class TopUpTest {
    private val w = Wallet("a", "t", WalletKind.MNEMONIC, KeySet.fromMnemonic("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" ")).addresses())

    /** A person once pasted a TRON address into a page that was selling bitcoin, so a coin must never be ambiguous here. */
    @Test fun everyCoinIsUnambiguous() {
        val l = Mercuryo.coins; assertEquals(l.size, l.distinctBy { it.asset.id }.size); assertEquals("only ether may repeat", listOf("ETH"), l.groupBy { it.asset.symbol }.filter { it.value.size > 1 }.keys.toList()); assertEquals(Net.BITCOIN.native, l[0].asset); assertEquals(1, l.count { it.preset })
        l.forEach { assertNotNull(w.address(it.asset.net)); if (it.asset.symbol in setOf("USDT", "USDC", "ETH")) assertNotNull("the site lists several networks", it.mark) }
        assertEquals("TRC-20", l.first { it.asset.symbol == "USDT" }.mark); assertEquals(Net.TRON, l.first { it.asset.symbol == "USDT" }.asset.net)
    }
    /** USDC arrived on Base and could not be sent: the wallet had no ether there and nothing said so. */
    @Test fun noticesTokensStuckWithoutFeeCoin() {
        val usdc = Catalog.tokens.first { it.net == Net.AVALANCHE && it.symbol == "USDC" }; val eth = Net.AVALANCHE.native
        fun s(b: Map<String, java.math.BigInteger>, x: Wallet = w) = AppState(wallets = listOf(x), data = mapOf(x.id to WalletData(b)), prices = mapOf(usdc.priceKey!! to Price(1.0))).let { FeeCoin.gaps(it, x).firstOrNull() }
        val have = usdc.id to java.math.BigInteger("41268210"); val zero = java.math.BigInteger.ZERO
        assertEquals(FeeGap(usdc, eth), s(mapOf(have, eth.id to zero))); assertNull("there is a fee coin", s(mapOf(have, eth.id to java.math.BigInteger("600000000000000"))))
        assertNull("the balance is not known yet", s(mapOf(have))); assertNull("nothing to send", s(mapOf(usdc.id to zero, eth.id to zero))); assertNull("a watched address cannot send anyway", s(mapOf(have, eth.id to zero), w.copy(kind = WalletKind.WATCH)))
    }
    @Test fun respectsWalletAndNetworks() {
        val s = AppState(wallets = listOf(w)); assertEquals(28, Mercuryo.coins(s, w).size); assertEquals(12, Mercuryo.coins(s, w).count { !it.more })
        assertTrue(Mercuryo.coins(s.copy(settings = s.settings.copy(disabledNets = setOf(Net.TRON))), w).none { it.asset.net == Net.TRON })
        assertEquals(listOf("BTC"), Mercuryo.coins(s, w.copy(addresses = w.addresses.filterKeys { it == Family.BTC })).map { it.asset.symbol })
    }
}
