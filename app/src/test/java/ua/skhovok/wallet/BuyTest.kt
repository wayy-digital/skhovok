package ua.skhovok.wallet

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.data.*

/** What may be bought: a wrong contract here would cost someone money. */
class BuyTest {
    private fun list(edit: (String) -> String = { it }) = json.parseToJsonElement(edit("""{"data":{"config":{"crypto_currencies":[
        {"currency":"BTC","network":"BITCOIN","contract":"","widget_onramp_enabled":true,"widget_offramp_enabled":true},
        {"currency":"LINK","network":"ETHEREUM","contract":"0x514910771af9ca656af840dff83e8264ecf986ca","widget_onramp_enabled":true,"widget_offramp_enabled":false},
        {"currency":"PENGU","network":"SOLANA","contract":"2zMMhcVQEXDtdE6vsFS7S7D5oUodfJHE8vd1gnBouauv","widget_onramp_enabled":true,"widget_offramp_enabled":false}]}}}"""))
    private fun id(s: String) = Mercuryo.coins.first { it.asset.symbol == s }.asset.id

    @Test fun switchedOff() {
        val o = Mercuryo.parse(list()); assertFalse(id("LINK") in o.buy); assertTrue(id("LINK") in o.sell); assertFalse(id("PENGU") in o.buy); assertTrue("not on the list at all", id("SHIB") in o.buy)
        assertTrue("another contract", id("LINK") in Mercuryo.parse(list { it.replace("0x5149", "0x5148") }).buy)
        assertTrue("Solana addresses differ by case", id("PENGU") in Mercuryo.parse(list { it.replace("2zMMhc", "2zmmhc") }).buy)
        assertTrue(id("BTC") in Mercuryo.parse(list { it.replaceFirst("\"widget_onramp_enabled\":true", "\"widget_onramp_enabled\":false") }).buy)
    }
    private val coin = Coin("aave", "AAVE", "Aave", null, 100.0, null, null, null, null, null, null, null, emptyList()); private val at = "0x63706e401c06ac8513145b7687a14804d17f814b"
    private fun pick(price: String = "101", status: String = "verified", address: String = at, chain: Int = 8453) = AnyCoin(MarketApi()).pick(json.parseToJsonElement("""{"address":"$address","chainId":$chain,"symbol":"AAVE","decimals":18,"priceUSD":"$price","verificationStatus":"$status"}"""), Net.BASE, at, coin)
    @Test fun namesakes() {
        assertEquals("aave", pick()!!.cgId); assertEquals(18, pick()!!.decimals); assertNull("price", pick(price = "80")); assertNull("not verified", pick(status = "unverified")); assertNull("address", pick(address = at.replace('6', '7'))); assertNull("chain", pick(chain = 1))
    }
    @Test fun shipped() { val m = AnyCoin.shipped; assertTrue(m.size > 900); assertEquals(at, m["aave"]!!["base"]); assertEquals(emptyMap<String, String>(), m["dogecoin"]); assertTrue(m.values.flatMap { it.values }.all { Regex("0x[0-9a-f]{40}").matches(it) }) }
    /** The live list has to agree with the contracts kept in the app. */
    @Test fun live() = runBlocking { val o = try { Mercuryo.parse(Http.get("https://api.mercuryo.io/v1.6/lib/currencies")) } catch (e: java.io.IOException) { org.junit.Assume.assumeNoException(e); return@runBlocking }
        println("## off now: buy ${o.buy} sell ${o.sell}"); assertEquals(emptySet<String>(), o.buy); assertEquals(emptyList<String>(), Mercuryo.coins.filter { it.sells && it.asset.id in o.sell }.map { it.asset.symbol })
    }
}
