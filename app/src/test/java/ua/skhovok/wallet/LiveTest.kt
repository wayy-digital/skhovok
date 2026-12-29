package ua.skhovok.wallet

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.math.BigInteger

/** Read-only checks against the real networks. Run with LIVE=1. */
class LiveTest {
    @Before fun on() = Assume.assumeTrue(System.getenv("LIVE") == "1")
    private val urls: (Net) -> List<String> = { it.rpc }
    private val evm = EvmChain(urls); private val btc = BtcChain(urls); private val sol = SolChain(urls); private val tron = TronChain(urls)
    private val vitalik = "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"
    private fun known(net: Net): (String) -> Asset? = { a -> Catalog.tokens.firstOrNull { it.net == net && it.address.equals(a, true) } }
    private fun show(n: String, v: Any?) = println("## $n: ${v.toString().take(900)}")

    @Test fun evmReads() = runBlocking {
        for (n in Net.entries.filter { it.family == Family.EVM }) {
            val assets = listOf(n.native) + Catalog.tokens.filter { it.net == n }
            val b = evm.balances(n, vitalik, assets); assertEquals(assets.size, b.size)
            val f = evm.fees(vitalik, EvmCall(n, "0x1111111111111111111111111111111111111111", BigInteger.ONE, ByteArray(0)))
            show(n.name, assets.map { "${it.symbol}=${it.amount(b[it.id]!!).trimmed(4)}" }.toString() + " fee " + f.map { "${it.total}/${it.max} gas ${it.gas} l1 ${it.extra}" })
            assertTrue(f[0].total <= f[1].total && f[1].total <= f[2].total && f.all { it.max >= it.total && it.total.signum() > 0 })
        }
        assertEquals(vitalik, evm.resolveEns("vitalik.eth")); show("token", evm.tokenInfo(Net.ETHEREUM, "0xD533a949740bb3306d119CC777fa900bA034cd52"))
        try { evm.estimate(vitalik, EvmCall(Net.ETHEREUM, Catalog.tokens[0].address!!, BigInteger.ZERO, Abi.transfer("0x1111111111111111111111111111111111111111", BigInteger.TEN.pow(20)))); fail() } catch (e: WalletError) { show("too much", "$e ${(e as? WalletError.Reverted)?.reason}") }
    }
    @Test fun btcReads() = runBlocking {
        val a = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
        show("btc", "${btc.balance(a)} ${btc.fees(a, "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", BigInteger.valueOf(500000), false)}"); show("btc hist", btc.history(a).take(3))
    }
    @Test fun solReads() = runBlocking {
        val a = "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM"; val b = sol.balances(a); show("sol", b.entries.take(4))
        val usdc = Catalog.tokens.first { it.net == Net.SOLANA }
        show("sol fee", sol.fees(a, "vines1vzrYbzLMRdu58ou5XTby4qAqVRLmqo36NKPTg", usdc, BigInteger.TEN)); show("sol fee2", sol.fees(a, "vines1vzrYbzLMRdu58ou5XTby4qAqVRLmqo36NKPTg", Net.SOLANA.native, BigInteger.TEN.pow(8)))
        show("sol dec", sol.decimals(usdc.address!!)); show("sol hist", sol.history("vines1vzrYbzLMRdu58ou5XTby4qAqVRLmqo36NKPTg", known(Net.SOLANA)).take(4).map { "${it.kind} ${it.amount} ${it.asset.symbol} ${it.other} ${it.suspicious}" })
    }
    @Test fun tronReads() = runBlocking {
        val a = "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G"; val usdt = Catalog.tokens.last(); val b = tron.balances(a, listOf(usdt))
        show("tron", "${b[usdt.id]} ${b[Net.TRON.native.id]}"); show("tron fee", tron.fees(a, "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t", usdt, BigInteger.TEN)); show("trx fee", tron.fees(a, "TJRabPrwbZy45sbavfcjinPJC18kjpRTv8", Net.TRON.native, BigInteger.TEN))
        show("tron info", tron.tokenInfo(usdt.address!!)); show("tron hist", tron.history(a, known(Net.TRON)).take(3)); show("tron status", tron.status(tron.history(a, known(Net.TRON)).last().hash))
    }
    @Test fun services() = runBlocking {
        val m = MarketApi(); val keys = (Net.entries.mapNotNull { it.native.priceKey } + Catalog.tokens.mapNotNull { it.priceKey }).distinct()
        val p = m.prices(keys); show("prices", p); assertEquals("missing ${keys - p.keys}", keys.size, p.size)
        show("fx", m.rates().filterKeys { it in setOf("UAH", "EUR", "PLN") }); for (s in Span.entries) show("chart $s", m.chart("coingecko:bitcoin", s).let { "${it.size} ${it.first()} ${it.last()}" })
        val dir = File("/tmp/tokens"); val t = TokenLists(dir); show("tokens", Net.entries.filter { it.family == Family.EVM && !it.test }.map { "${it.name} ${t.of(it).size}" })
        val eth = Net.ETHEREUM.native; val usdc = Catalog.tokens.first { it.net == Net.BASE }
        val q = SwapApi.quote(eth, usdc, BigInteger.TEN.pow(16), vitalik, 0.5); show("swap", q.copy(call = q.call.copy(data = ByteArray(0)))); show("swap loss", q.claimed)
        show("swap fee", evm.fees(vitalik, q.call).map { it.total })
        val e = EarnApi(evm); val o = e.offers(Net.entries); show("earn", o.map { "${it.asset.net} ${it.asset.symbol} %.2f ${it.receipt.address}".format(it.apy) }); show("pos", e.positions(o, vitalik).filterValues { it.signum() > 0 })
        show("stake gas", evm.fees(vitalik, e.deposit(o.first { it.kind == EarnOffer.Kind.LIDO }, BigInteger.TEN.pow(15), vitalik)).map { it.gas })
    }
    /** Real quotes tried on real nodes: honest ones are kept, and the same call with a thief's address in it is not. */
    @Test fun rehearsals() = runBlocking {
        val wrapped = listOf(Net.ETHEREUM, Net.BASE, Net.OPTIMISM, Net.ARBITRUM, Net.BNB, Net.POLYGON, Net.AVALANCHE)
        val whale = "0xF977814e90dA44bFA03b6295A0616a897441aceC"; var good = 0
        suspend fun one(from: Asset, to: Asset, amount: String, owner: String) { val n = from.raw(amount.toBigDecimal()); val q = try { SwapApi.quote(from, to, n, owner, 0.5) } catch (e: Exception) { show("no quote ${from.net} ${from.symbol}", e.toString().take(90)); return }
            val w = Wallet("1", "", WalletKind.MNEMONIC, mapOf(Family.EVM to owner)); val a = EvmAction(w, q.call, TxKind.SWAP, from, n, to, q.receive, approve = if (from.isNative) null else n, promise = q.promise)
            val pre = if (from.isNative) emptyList() else listOf(EvmCall(from.net, from.address!!, BigInteger.ZERO, Abi.approve(q.call.to, BigInteger.ZERO)), EvmCall(from.net, from.address, BigInteger.ZERO, Abi.approve(q.call.to, n)))
            val r = evm.rehearse(owner, pre + q.call); show("${from.net} ${from.symbol}>${to.symbol}", "${q.provider} $r"); if (r == null || !r.ok) return; assertTrue("${from.net} ${from.symbol} kept", q.promise.kept(a, r)); good++
            val bad = q.call.copy(data = q.call.data.hex().replace(owner.drop(2).lowercase(), "1111111111111111111111111111111111111111").unhex()); if (from.net == to.net) { val b = evm.rehearse(owner, pre + bad)!!; assertFalse("stolen", b.ok && q.promise.kept(a, b)) } else assertThrows(IllegalStateException::class.java) { SwapApi.inside(bad.data, from, to, owner, q.minimum) }; Unit }
        for (net in wrapped) { one(net.native, Catalog.tokens.first { it.net == net && it.symbol == (if (net == Net.BNB) "USDT" else "USDC") }, if (net == Net.POLYGON) "300" else if (net == Net.BNB) "0.1" else if (net == Net.AVALANCHE) "3" else "0.05", if (net in listOf(Net.ETHEREUM, Net.BASE, Net.OPTIMISM, Net.ARBITRUM)) vitalik else whale); kotlinx.coroutines.delay(1500) }
        for (net in listOf(Net.ETHEREUM, Net.BNB)) { val t = Catalog.tokens.first { it.net == net && it.symbol == "USDT" }; one(t, net.native, "150", whale); one(t, Catalog.tokens.first { it.net == net && it.symbol == "USDC" }, "150", whale); one(t, Catalog.tokens.first { it.net == Net.BASE && it.symbol == "USDC" }, "150", whale) }
        assertTrue("$good", good >= 8)
    }
    /** Coins sent to a token, a program or somebody's token account are gone. */
    @Test fun solanaPeople() = runBlocking {
        val sol = SolChain { it.rpc }; val me = "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM"; val coin = Net.SOLANA.native; val one = BigInteger.TEN.pow(9)
        for (bad in listOf("EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", Solana.TOKEN, Solana.associatedToken(me, "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", Solana.TOKEN))) assertThrows(bad, WalletError.BadRecipient::class.java) { runBlocking { sol.fees(me, bad, coin, one) } }
        for (ok in listOf("2ojv9BAiHUrvsm9gxDe7fJSzbNZSJcxZvf8dqmWGHG8S", base58(ed25519Public(java.security.SecureRandom().generateSeed(32))))) assertEquals(3, sol.fees(me, ok, coin, one).size)
    }
    @Test fun ens() = runBlocking { show("ens", evm.resolveEns("vitalik.eth")); assertEquals(vitalik.lowercase(), evm.resolveEns("vitalik.eth")!!.lowercase()); assertNull(evm.resolveEns("no-such-name-83745.eth")) }
    @Test fun history() = runBlocking { show("sepolia", evm.history(Net.SEPOLIA, vitalik, Catalog.tokens.filter { it.net == Net.SEPOLIA }, 0, known(Net.SEPOLIA)).list.take(3)); show("eth", evm.history(Net.ETHEREUM, vitalik, Catalog.tokens.filter { it.net == Net.ETHEREUM }, 0, known(Net.ETHEREUM)).list.take(6).map { "${it.kind} ${it.asset.symbol} ${it.suspicious} ${it.other}" }) }
}
