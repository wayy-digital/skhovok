package ua.skhovok.wallet.data

import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.math.BigDecimal
import java.math.BigInteger

/**
 * Turns a little of a token into the network's own coin for a wallet that has none of it, so an ordinary swap cannot even start.
 *
 * It is an order on CoW Protocol: the owner only signs, someone else sends the transaction and takes the network's fee out of
 * the token. Two signatures are made. The permit lets CoW's contract take exactly the shown amount once and expires in half an
 * hour. The order names the least that must come back; the contract itself enforces that, so a bad server can only fail to deliver.
 */
object Gasless {
    /** How a token's contract names itself inside a permit. [salted]: the chain stands in the salt, as in Polygon's bridged tokens. */
    class Stamp(val name: String, val version: String, val salted: Boolean = false)
    /** Only tokens whose own separator was compared with these words (GaslessTest does it again on the live networks). */
    private val stamps: Map<String, Stamp> by lazy { listOf(
        Triple(Net.ETHEREUM, "USDC", Stamp("USD Coin", "2")), Triple(Net.BASE, "USDC", Stamp("USD Coin", "2")), Triple(Net.BASE, "cbBTC", Stamp("Coinbase Wrapped BTC", "2")),
        Triple(Net.ARBITRUM, "USDC", Stamp("USD Coin", "2")), Triple(Net.ARBITRUM, "USDT", Stamp("USD₮0", "1")), Triple(Net.ARBITRUM, "ARB", Stamp("Arbitrum", "1")),
        Triple(Net.POLYGON, "USDC", Stamp("USD Coin", "2")), Triple(Net.POLYGON, "USDT", Stamp("USDT0", "1", true)),
        Triple(Net.AVALANCHE, "USDC", Stamp("USD Coin", "2")), Triple(Net.AVALANCHE, "USDT", Stamp("TetherToken", "1")),
    ).associate { (n, sym, st) -> Catalog.tokens.first { it.net == n && it.symbol == sym }.id to st } }
    private val servers = mapOf(Net.ETHEREUM to "mainnet", Net.BASE to "base", Net.ARBITRUM to "arbitrum_one", Net.POLYGON to "polygon", Net.AVALANCHE to "avalanche")
    val tokens: List<Asset> by lazy { Catalog.tokens.filter { it.id in stamps } }
    fun takes(a: Asset) = a.id in stamps && a.net in servers

    private const val SETTLEMENT = "0x9008D19f58AAbD9eD0D60971565AA8510560ab41"
    private const val RELAYER = "0xC92E8bdf79f0507f65a392b0ab4667716BFE0110"
    private const val ETHER = "0xEeeeeEeeeEeEeeEeEeEeeEEEeeeeEeeeeeeeEEeE"
    private const val NO_DATA = "0x0000000000000000000000000000000000000000000000000000000000000000"
    private fun api(net: Net) = "https://api.cow.fi/${servers.getValue(net)}/api/v1"

    /** [fee] is in the token that is given away. */
    data class Offer(val token: Asset, val amount: BigInteger, val receive: BigInteger, val fee: BigInteger, val id: Long?) {
        /** What the order will insist on: five percent below the estimate and room for half as much network fee again, because it moves until the order is filled. */
        val minimum: BigInteger get() = receive * BigInteger.valueOf(95) / BigInteger.valueOf(100) - receive * fee / amount / BigInteger.TWO
    }
    data class Placed(val id: String, val until: Long)
    enum class State { WAITING, DONE, FAILED }

    suspend fun offer(token: Asset, amount: BigInteger, owner: String, appData: String? = null, until: Long = now() + LIFE): Offer {
        val r = Http.post("${api(token.net)}/quote", buildJsonObject {
            put("sellToken", token.address); put("buyToken", ETHER); put("from", owner); put("receiver", owner); put("kind", "sell"); put("sellAmountBeforeFee", amount.toString()); put("signingScheme", "eip712"); put("validTo", until)
            if (appData != null) { put("appData", appData); put("appDataHash", keccak256(appData.toByteArray()).hex(true)) }
        }); val q = r["quote"]
        check(q["sellToken"].str.equals(token.address, true) && q["buyToken"].str.equals(ETHER, true)) { "unexpected pair" }
        val fee = BigDecimal(q["feeAmount"].str!!).toBigInteger(); check(q["sellAmount"].str!!.toBigInteger() + fee == amount) { "unexpected amount" }
        return Offer(token, amount, q["buyAmount"].str!!.toBigInteger(), fee, r["id"].long).also { check(it.minimum.signum() > 0) { "nothing left" } }
    }

    /** Signs and leaves the order. [least] is what the person was shown; a worse price stops everything before the last signature. */
    suspend fun place(repo: Repo, w: Wallet, token: Asset, amount: BigInteger, least: BigInteger): Placed { val body = build(repo, w, token, amount, least)
        return Placed(checkNotNull(Http.post("${api(token.net)}/orders", body).str), body["validTo"].long!!)
    }

    suspend fun build(repo: Repo, w: Wallet, token: Asset, amount: BigInteger, least: BigInteger): JsonObject {
        val me = w.address(token.net)!!; val until = now() + LIFE; val nonce = Abi.uint(repo.evm.call(token.net, token.address!!, Abi.nonces(me)))
        return repo.withKeys(w) { k ->
            val key = k.key(Family.EVM); val permit = Abi.permit(me, RELAYER, amount, BigInteger.valueOf(until), secpSignRecoverable(key, TypedData(permitData(token, amount, me, nonce, until)).hash()))
            // A dry run on the real contract: if it does not take this permit, there is no point in leaving an order.
            repo.evm.call(token.net, token.address!!, permit)
            val app = buildJsonObject { put("appCode", "Skhovok"); putJsonObject("metadata") { putJsonObject("hooks") { putJsonArray("pre") { addJsonObject { put("callData", permit.hex(true)); put("gasLimit", "110000"); put("target", token.address) } }; put("version", "0.1.0") } }; put("version", "1.1.0") }.toString()
            val o = offer(token, amount, me, app, until); check(o.receive >= least) { "price moved" }; val min = o.minimum.max(least)
            val hash = keccak256(app.toByteArray()).hex(true); val order = order(token, amount, me, min, until, hash)
            val sig = EvmMessage.sign(key, TypedData(orderData(token.net, order)).hash())
            JsonObject(order + mapOf("appData" to JsonPrimitive(app), "appDataHash" to JsonPrimitive(hash), "signingScheme" to JsonPrimitive("eip712"), "signature" to JsonPrimitive(sig), "from" to JsonPrimitive(me), "quoteId" to (o.id?.let { JsonPrimitive(it) } ?: JsonNull)))
        }
    }

    suspend fun state(net: Net, id: String): State = when (Http.get("${api(net)}/orders/$id")["status"].str) { "fulfilled" -> State.DONE; "expired", "cancelled" -> State.FAILED; else -> State.WAITING }

    fun permitData(token: Asset, amount: BigInteger, owner: String, nonce: BigInteger, until: Long): String { val st = stamps.getValue(token.id)
        return typed("Permit", listOf("owner" to "address", "spender" to "address", "value" to "uint256", "nonce" to "uint256", "deadline" to "uint256"),
            if (st.salted) buildJsonObject { put("name", st.name); put("version", st.version); put("verifyingContract", token.address!!); put("salt", Abi.word(BigInteger.valueOf(token.net.chainId)).hex(true)) } else domain(token.net, st.name, st.version, token.address!!),
            buildJsonObject { put("owner", owner); put("spender", RELAYER); put("value", amount.toString()); put("nonce", nonce.toString()); put("deadline", until.toString()) }) }

    fun order(token: Asset, amount: BigInteger, me: String, min: BigInteger, until: Long, appHash: String = NO_DATA) = buildJsonObject {
        put("sellToken", token.address); put("buyToken", ETHER); put("receiver", me); put("sellAmount", amount.toString()); put("buyAmount", min.toString()); put("validTo", until); put("appData", appHash); put("feeAmount", "0")
        put("kind", "sell"); put("partiallyFillable", false); put("sellTokenBalance", "erc20"); put("buyTokenBalance", "erc20")
    }
    fun orderData(net: Net, order: JsonObject) = typed("Order", listOf("sellToken" to "address", "buyToken" to "address", "receiver" to "address", "sellAmount" to "uint256", "buyAmount" to "uint256", "validTo" to "uint32", "appData" to "bytes32", "feeAmount" to "uint256", "kind" to "string", "partiallyFillable" to "bool", "sellTokenBalance" to "string", "buyTokenBalance" to "string"),
        domain(net, "Gnosis Protocol", "v2", SETTLEMENT), order)

    private const val LIFE = 1800L
    private fun now() = System.currentTimeMillis() / 1000
    private fun domain(net: Net, name: String, version: String, contract: String) = buildJsonObject { put("name", name); put("version", version); put("chainId", net.chainId); put("verifyingContract", contract) }
    private fun typed(type: String, fields: List<Pair<String, String>>, domain: JsonObject, message: JsonObject) = buildJsonObject {
        putJsonObject("types") { putJsonArray(type) { fields.forEach { (n, t) -> addJsonObject { put("name", n); put("type", t) } } } }; put("primaryType", type); put("domain", domain); put("message", message)
    }.toString()
}
