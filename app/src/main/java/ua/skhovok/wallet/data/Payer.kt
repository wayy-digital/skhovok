package ua.skhovok.wallet.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.io.IOException
import java.math.BigInteger

/**
 * The network's fee paid in a dollar coin by a wallet that has none of the network's own.
 *
 * The owner signs one bundle: an approval of exactly the most the fee may come to, and then what he asked for. Pimlico puts it
 * into a block and pays the network, and its contract takes what that cost out of the approved coin. The bundle goes through whole or
 * not at all. For an ordinary address to carry out a bundle it has to point to a contract that can (EIP-7702); the one used here
 * is the reference one, it obeys only the owner's signature, and its code is compared with a known fingerprint before pointing to it.
 *
 * Nothing the server says is taken on trust: the contracts are written down here, the price is measured against the app's own,
 * and whatever it answers, more than the approved sum cannot leave.
 */
object Payer {
    const val ACCOUNT = "0xe6Cae83BdE06E4c305530e199D7217f42808555B"
    const val ENTRY = "0x4337084D9E255Ff0702461CF8895CE9E3b5Ff108"
    const val PAYMASTER = "0x888888888888Ec68A58AB8094Cc1AD20Ba3D2402"
    /** Fingerprint of [ACCOUNT]'s code; the same in every network. */
    internal const val PRINT = "0xcc7b633aef4b2543cb8f37522adf1a401f910f0f6b2430c1eecc11f401ccfcf3"
    private const val DONE = "0x49628fd1471006c1482da88028e9ce4dbb080b815c9b0344d39e5a8e6ec1419f"
    private const val PAID = "0x7a270f29ae17e8e2304ff1245deb50c3b6206bca82928d904f3e284d35c5ffd2"
    /** A signature of the right shape, for counting the cost before the person has agreed to anything. */
    private const val BLANK = "0xfffffffffffffffffffffffffffffff0000000000000000000000000000000007aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1c"
    private val dollars = mapOf(Net.ETHEREUM to listOf("USDT", "USDC"), Net.BNB to listOf("USDT"), Net.BASE to listOf("USDC", "USDT"), Net.ARBITRUM to listOf("USDC", "USDT"), Net.OPTIMISM to listOf("USDC", "USDT"), Net.POLYGON to listOf("USDC", "USDT"))
    val coins: List<Asset> by lazy { Catalog.tokens.filter { it.symbol in dollars[it.net].orEmpty() } }

    internal var server: (Net) -> String = { "https://public.pimlico.io/v2/${it.chainId}/rpc" }
    private val line = Throttle(0, 3); private val known = HashSet<Net>()
    private suspend fun ask(net: Net, method: String, vararg p: Any?): JsonElement = line.run { Http.rpc(listOf(server(net)), method, params(*p)) }
    /** The service answers forty times a minute, so what holds for a while is not asked twice. */
    private val said = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, JsonElement>>()
    private suspend fun once(net: Net, method: String, vararg p: Any?): JsonElement { val k = server(net) + method + params(*p); val now = System.currentTimeMillis()
        return said[k]?.takeIf { now - it.first in 0..15_000 }?.second ?: ask(net, method, *p).also { said[k] = now to it } }
    private val shapes = java.util.concurrent.ConcurrentHashMap<String, JsonElement>()
    internal fun forget() { said.clear(); shapes.clear() }

    /** The coin a fee in [net] could come out of: the one being sent if it will do, or else the one there is most of. */
    fun coin(s: AppState, w: Wallet, net: Net, first: Asset? = null): Asset? { if (!w.canSign) return null; val l = coins.filter { it.net == net && s.free(w, it) > it.raw(CENTS) }
        return l.firstOrNull { it.id == first?.id } ?: l.maxByOrNull { it.amount(s.free(w, it)) } }
    private val CENTS = java.math.BigDecimal("0.02")

    class Limits(val call: BigInteger, val verify: BigInteger, val pre: BigInteger, val pmVerify: BigInteger, val pmPost: BigInteger) { val sum get() = call + verify + pre + pmVerify + pmPost }
    /** What has been found out for one payment. */
    class Plan(val coin: Asset, val me: String, val limits: Limits, /** The address has not paid this way yet. */ val first: Boolean = false)
    /** How the address stands right now. [point]: its own nonce when it still has to be pointed to the contract. [clear]: the old approval goes to zero first, as USDT on Ethereum wants it. */
    private class Stand(val nonce: BigInteger, val point: Long?, val clear: Boolean)
    private suspend fun stand(evm: EvmChain, coin: Asset, me: String): Stand = coroutineScope { val net = coin.net; sure(evm, net)
        val code = async { evm.rpc(net, "eth_getCode", me, "latest").str ?: throw IOException("no answer") }; val nonce = async { Abi.uint(evm.call(net, ENTRY, Abi.nonceAt(me))) }; val turn = async { evm.nonce(net, me) }; val old = async { evm.allowance(net, coin.address!!, me, PAYMASTER) }
        val point = when (code.await().lowercase()) { "0x" -> turn.await(); "0xef0100" + ACCOUNT.lowercase().removePrefix("0x") -> null; else -> throw IOException("the address works in another way") }
        Stand(nonce.await(), point, net == Net.ETHEREUM && coin.symbol == "USDT" && old.await().signum() > 0) }

    private fun cost(gas: BigInteger, price: BigInteger, rate: BigInteger) = (gas * price * rate).divide(WEI) + BigInteger.ONE
    private val WEI = BigInteger.TEN.pow(18)
    private class Price(val rate: BigInteger, val after: BigInteger)
    /** How many units of the coin a whole coin of the network costs there. More than a quarter above the app's own price is not a price. */
    private suspend fun price(s: AppState, coin: Asset): Price { val q = once(coin.net, "pimlico_getTokenQuotes", buildJsonObject { putJsonArray("tokens") { add(coin.address) } }, ENTRY, coin.net.chainId.toBigInteger().toQuantity())["quotes"][0]
        check(q["paymaster"].str.equals(PAYMASTER, true) && q["token"].str.equals(coin.address, true)) { "unknown payer" }
        val rate = q["exchangeRate"].str!!.hexToBig(); fair(s, coin, rate); return Price(rate, q["postOpGas"].str!!.hexToBig().also { check(it <= BigInteger.valueOf(200_000)) }) }
    private fun fair(s: AppState, coin: Asset, rate: BigInteger) { val a = s.prices[coin.net.native.priceKey]?.usd; val b = s.prices[coin.priceKey]?.usd ?: 1.0; if (a == null || !(a > 0)) throw IOException("no prices")
        check(rate.signum() > 0 && coin.amount(rate).toDouble() * b <= a * 1.25) { "poor price" } }

    /**
     * The three speeds of the same payment, with the fee in [coin]. [calls] is told how much of the coin has to stay for the fee.
     */
    suspend fun fees(repo: Repo, me: String, coin: Asset, calls: (BigInteger) -> List<EvmCall>): List<Fee> = coroutineScope {
        val net = coin.net; val evm = repo.evm
        val st = async { stand(evm, coin, me) }; val price = async { price(repo.store.now, coin) }; val gas = async { once(net, "pimlico_getUserOperationGasPrice") }; val block = async { evm.rpc(net, "eth_getBlockByNumber", "latest", false)["baseFeePerGas"].str?.hexToBig() ?: BigInteger.ZERO }
        val p = price.await(); val g = gas.await()
        fun of(x: String) = g[x]["maxFeePerGas"].str!!.hexToBig() to g[x]["maxPriorityFeePerGas"].str!!.hexToBig()
        val speeds = listOf(of("slow"), of("standard"), of("fast")); val at = st.await()
        val rough = cost(BigInteger.valueOf(700_000), speeds[2].first, p.rate); val op = draft(net, me, at, bundle(coin, at.clear, rough, calls(rough)), speeds[1])
        // Only its size and the coin in it matter for counting, so one serves for all payments.
        val stub = shapes[coin.id] ?: ask(net, "pm_getPaymasterStubData", JsonObject(op + listOf("callGasLimit", "verificationGasLimit", "preVerificationGas").associateWith { JsonPrimitive("0x0") }), ENTRY, net.chainId.toBigInteger().toQuantity(), context(coin)).also { shapes[coin.id] = it }
        check(stub["paymaster"].str.equals(PAYMASTER, true)) { "unknown payer" }
        val e = try { ask(net, "eth_estimateUserOperationGas", JsonObject(op + payer(stub) + ("paymasterPostOpGasLimit" to stub["paymasterPostOpGasLimit"]!!)), ENTRY) } catch (e: RpcError) { throw WalletError.Reverted(null) }
        fun lim(k: String, up: Int, most: Long) = (e[k].str!!.hexToBig() * BigInteger.valueOf(100L + up) / BigInteger.valueOf(100)).also { check(it <= BigInteger.valueOf(most)) { "too much gas" } }
        val l = Limits(lim("callGasLimit", 20, 6_000_000), lim("verificationGasLimit", 10, 1_000_000), lim("preVerificationGas", 5, 40_000_000), lim("paymasterVerificationGasLimit", 10, 1_000_000), lim("paymasterPostOpGasLimit", 10, 1_000_000))
        val plan = Plan(coin, me, l, at.point != null)
        val base = block.await() * BigInteger.valueOf(110) / BigInteger.valueOf(100); val used = l.sum * BigInteger.valueOf(85) / BigInteger.valueOf(100) + p.after
        Speed.entries.map { s -> val (max, tip) = speeds[s.ordinal]
            // The price may move a little between the page and the signature.
            val most = cost((l.sum + p.after), max, p.rate) * BigInteger.valueOf(103) / BigInteger.valueOf(100)
            Fee(s, cost(used, (base + tip).min(max), p.rate).min(most), most, (if (net == Net.ETHEREUM) 12 else 3) * when (s) { Speed.SLOW -> 5; Speed.NORMAL -> 2; Speed.FAST -> 1 }, max, tip, l.sum, coin = coin, plan = plan) }
    }

    /** For tests: the real service's answer for an empty address that is imagined to hold the coin. The last step is a real refusal, which shows whether the owner's signature was understood. */
    internal suspend fun probe(repo: Repo, me: String, coin: Asset, to: String): String { val net = coin.net; val at = stand(repo.evm, coin, me); val q = price(repo.store.now, coin); val g = once(net, "pimlico_getUserOperationGasPrice")["fast"]
        val fee = g["maxFeePerGas"].str!!.hexToBig() to g["maxPriorityFeePerGas"].str!!.hexToBig(); val one = coin.raw(java.math.BigDecimal.ONE); val op = draft(net, me, at, bundle(coin, false, one, listOf(EvmCall(net, coin.address!!, BigInteger.ZERO, Abi.transfer(to, one)))), fee)
        val stub = ask(net, "pm_getPaymasterStubData", JsonObject(op + listOf("callGasLimit", "verificationGasLimit", "preVerificationGas").associateWith { JsonPrimitive("0x0") }), ENTRY, net.chainId.toBigInteger().toQuantity(), context(coin)); Terms.read(stub["paymasterData"].str!!.unhex())
        val o = JsonObject(op + payer(stub) + ("paymasterPostOpGasLimit" to stub["paymasterPostOpGasLimit"]!!)); var said = ""
        for (slot in 0L..60L) { val at2 = keccak256(Abi.word(me) + Abi.word(BigInteger.valueOf(slot))).hex(true); val seen = repo.evm.rpc(net, "eth_call", buildJsonObject { put("to", coin.address); put("data", Abi.balanceOf(me).hex(true)) }, "latest", buildJsonObject { putJsonObject(coin.address) { putJsonObject("stateDiff") { put(at2, Abi.word(one * BigInteger.TEN).hex(true)) } } }).str
            if (seen != null && Abi.uint(seen.unhex()) == one * BigInteger.TEN) { val e = try { ask(net, "eth_estimateUserOperationGas", o, ENTRY, buildJsonObject { putJsonObject(coin.address) { putJsonObject("stateDiff") { put(at2, Abi.word(one * BigInteger.TEN).hex(true)) } } }) } catch (e: RpcError) { return "slot $slot refused: ${e.message?.take(160)}" }
                val sum = listOf("callGasLimit", "verificationGasLimit", "preVerificationGas", "paymasterVerificationGasLimit", "paymasterPostOpGasLimit").sumOf { e[it].str!!.hexToBig() }; said = "gas $sum, at most ${coin.amount(cost(sum + q.after, fee.first, q.rate))} ${coin.symbol}"; break } }
        return said.ifEmpty { "no slot" } }

    /** Roughly how much of the coin the fee of a swap may come to. */
    suspend fun keep(repo: Repo, coin: Asset): BigInteger = coroutineScope { val g = async { once(coin.net, "pimlico_getUserOperationGasPrice") }; val p = price(repo.store.now, coin)
        cost(BigInteger.valueOf(1_300_000), g.await()["fast"]["maxFeePerGas"].str!!.hexToBig(), p.rate) }

    /** Signs and hands over. The returned number is the bundle's own; the network's one is known once it is in a block. */
    suspend fun send(repo: Repo, fee: Fee, calls: List<EvmCall>, key: ByteArray): String {
        val p = fee.plan!!; val net = p.coin.net; val chain = net.chainId.toBigInteger().toQuantity(); val s = repo.store.now; val at = stand(repo.evm, p.coin, p.me)
        val auth = at.point?.let { n -> val sig = secpSignRecoverable(key, keccak256(byteArrayOf(5) + Rlp.encode(listOf(net.chainId, ACCOUNT.unhex(), n)))); auth(net, n, sig) }
        val op = JsonObject(draft(net, p.me, at, bundle(p.coin, at.clear, fee.max, calls), fee.maxFee to fee.tip) + limits(p.limits) + (if (auth != null) mapOf("eip7702Auth" to auth) else emptyMap()))
        val r = try { ask(net, "pm_getPaymasterData", op, ENTRY, chain, context(p.coin)) } catch (e: RpcError) { throw WalletError.Reverted(null) }
        check(r["paymaster"].str.equals(PAYMASTER, true)) { "unknown payer" }
        val t = Terms.read(r["paymasterData"].str!!.unhex()); check(t.token.equals(p.coin.address, true)) { "another coin" }; fair(s, p.coin, t.rate)
        if (cost(p.limits.sum + t.after, fee.maxFee, t.rate) > fee.max) throw WalletError.FeeJumped()
        val whole = op + payer(r); val hash = hash(net, whole, at.point != null)
        val signed = JsonObject(whole + ("signature" to JsonPrimitive(secpSignRecoverable(key, hash).let { it.copyOf(64) + (it[64] + 27).toByte() }.hex(true)))); val id = hash.hex(true)
        try { val said = ask(net, "eth_sendUserOperation", signed, ENTRY).str; check(said.equals(id, true)) { "another number" } } catch (e: RpcError) { if (!e.message.orEmpty().contains("already", true)) throw WalletError.Rejected(e.message?.tidy()?.take(100)) }
        // The line may break after the bundle was taken, so it counts as sent and is followed until it is known either way.
        catch (e: IOException) { } catch (e: IllegalStateException) { }
        return id
    }

    class Seen(val hash: String, val ok: Boolean, val paid: BigInteger?)
    /** What has become of a bundle; null while it waits. The server only says where to look, and the network itself tells how it went. */
    suspend fun look(evm: EvmChain, net: Net, id: String, age: Long): Seen? {
        val r = ask(net, "pimlico_getUserOperationStatus", id); val h = r["transactionHash"].str
        if (h == null) return if (r["status"].str in setOf("rejected", "failed") && age > 60_000 || r["status"].str == "not_found" && age > 600_000) Seen(id, false, null) else null
        val logs = evm.rpc(net, "eth_getTransactionReceipt", h).takeIf { it is JsonObject }?.get("logs").list
        fun own(at: String, what: String) = logs.firstOrNull { it["address"].str.equals(at, true) && it["topics"][0].str == what && it["topics"][1].str.equals(id, true) }?.get("data").str?.unhex()
        val e = own(ENTRY, DONE) ?: return null
        return Seen(h, Abi.uint(e.copyOfRange(32, 64)).signum() > 0, own(PAYMASTER, PAID)?.takeIf { it.size >= 96 }?.let { Abi.uint(it.copyOfRange(64, 96)) })
    }

    /** What the payer's contract will go by. Only the plain form is accepted: no advance, no extra charge, nobody else to pay. */
    class Terms(val token: String, val after: BigInteger, val rate: BigInteger) { companion object {
        fun read(b: ByteArray): Terms { check(b.size == 183 && b[0].toInt() shr 1 == 1 && b[1].toInt() == 0) { "unexpected terms" }
            fun n(from: Int, size: Int) = BigInteger(1, b.copyOfRange(from, from + size))
            return Terms(b.copyOfRange(14, 34).hex(true), n(34, 16), n(50, 32)) } } }

    private suspend fun sure(evm: EvmChain, net: Net) { if (net in known) return; val c = evm.rpc(net, "eth_getCode", ACCOUNT, "latest").str.orEmpty(); check(c.length > 2 && keccak256(c.unhex()).hex(true) == PRINT) { "unknown contract" }; known += net }
    private fun bundle(coin: Asset, clear: Boolean, most: BigInteger, calls: List<EvmCall>): ByteArray {
        fun allow(x: BigInteger) = EvmCall(coin.net, coin.address!!, BigInteger.ZERO, Abi.approve(PAYMASTER, x))
        return Abi.batch(((if (clear) listOf(allow(BigInteger.ZERO)) else emptyList()) + allow(most) + calls).map { Triple(it.to, it.value, it.data) }) }
    private fun context(coin: Asset) = buildJsonObject { put("token", coin.address) }
    private fun payer(r: JsonElement) = mapOf("paymaster" to JsonPrimitive(PAYMASTER), "paymasterData" to r["paymasterData"]!!)
    private fun limits(l: Limits) = mapOf("callGasLimit" to l.call, "verificationGasLimit" to l.verify, "preVerificationGas" to l.pre, "paymasterVerificationGasLimit" to l.pmVerify, "paymasterPostOpGasLimit" to l.pmPost).mapValues { JsonPrimitive(it.value.toQuantity()) }
    private fun auth(net: Net, nonce: Long, sig: ByteArray) = buildJsonObject { put("address", ACCOUNT); put("chainId", net.chainId.toBigInteger().toQuantity()); put("nonce", nonce.toBigInteger().toQuantity())
        put("r", sig.copyOfRange(0, 32).hex(true)); put("s", sig.copyOfRange(32, 64).hex(true)); put("yParity", if (sig[64].toInt() == 0) "0x0" else "0x1") }
    private fun draft(net: Net, me: String, at: Stand, data: ByteArray, price: Pair<BigInteger, BigInteger>) = buildJsonObject {
        put("sender", me); put("nonce", at.nonce.toQuantity()); put("callData", data.hex(true)); put("maxFeePerGas", price.first.toQuantity()); put("maxPriorityFeePerGas", price.second.toQuantity()); put("signature", BLANK)
        if (at.point != null) { put("factory", "0x7702"); put("factoryData", "0x"); put("eip7702Auth", auth(net, at.point, BLANK.unhex().let { it.copyOf(64) + 1.toByte() })) }
    }
    /** The number of a bundle, which is also what gets signed (EntryPoint 0.8, EIP-712). */
    internal fun hash(net: Net, op: Map<String, JsonElement>, point: Boolean): ByteArray {
        fun n(k: String) = op[k].str!!.hexToBig()
        fun half(k: String) = n(k).unsignedBytes().leftPad(16)
        val payer = op["paymaster"].str!!.unhex() + half("paymasterVerificationGasLimit") + half("paymasterPostOpGasLimit") + op["paymasterData"].str!!.unhex()
        val body = keccak256("PackedUserOperation(address sender,uint256 nonce,bytes initCode,bytes callData,bytes32 accountGasLimits,uint256 preVerificationGas,bytes32 gasFees,bytes paymasterAndData)".toByteArray()) +
            Abi.word(op["sender"].str!!) + Abi.word(n("nonce")) + keccak256(if (point) ACCOUNT.unhex() else ByteArray(0)) + keccak256(op["callData"].str!!.unhex()) + half("verificationGasLimit") + half("callGasLimit") + Abi.word(n("preVerificationGas")) + half("maxPriorityFeePerGas") + half("maxFeePerGas") + keccak256(payer)
        val place = keccak256("EIP712Domain(string name,string version,uint256 chainId,address verifyingContract)".toByteArray()) + keccak256("ERC4337".toByteArray()) + keccak256("1".toByteArray()) + Abi.word(net.chainId.toBigInteger()) + Abi.word(ENTRY)
        return keccak256(byteArrayOf(0x19, 0x01) + keccak256(place) + keccak256(body)) }
}
