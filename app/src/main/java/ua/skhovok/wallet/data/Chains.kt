package ua.skhovok.wallet.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

enum class Speed { SLOW, NORMAL, FAST }

/** Network fee for one speed. [total] is what the user will most likely pay, [max] is what must be on the balance. */
data class Fee(
    val speed: Speed, val total: BigInteger, val max: BigInteger, val seconds: Int?,
    val maxFee: BigInteger = BigInteger.ZERO, val tip: BigInteger = BigInteger.ZERO, val gas: BigInteger = BigInteger.ZERO,
    val rate: Double = 0.0, val extra: BigInteger = BigInteger.ZERO,
    /** Set when the fee comes out of a token because there is none of the network's own coin; [total] and [max] are in it then. */ val coin: Asset? = null, val plan: Payer.Plan? = null,
) { fun paidIn(net: Net) = coin ?: net.native }

data class EvmCall(val net: Net, val to: String, val value: BigInteger, val data: ByteArray, val gasLimit: BigInteger? = null)

/** Problems the user can understand and act on. */
sealed class WalletError : IOException() {
    class NoGas(val net: Net) : WalletError()
    class NotEnough : WalletError()
    /** Somebody was faster, or the seller has changed his mind. */
    class Sold : WalletError()
    /** The shop does not work with this address. */
    class Unwelcome : WalletError()
    /** What the shop has sent does not match what was agreed on. */
    class Unclear : WalletError()
    /** The one who takes the fee in a token does not answer. */
    class NoPayer(val coin: Asset) : WalletError()
    /** The payment before this one is still on its way. */
    class Wait : WalletError()
    /** The fee would eat the whole sum. */
    class FeeOverSum(val net: Net) : WalletError()
    /** The sum would have to come out of the safe. */
    class InSafe(val asset: Asset) : WalletError()
    class Reverted(val reason: String?) : WalletError()
    class TooSmall(val min: String) : WalletError()
    /** Solana does not allow a tiny leftover: an account is either empty or holds the minimum. */
    class MustLeave(val min: String) : WalletError()
    class BadRecipient : WalletError()
    /** An exchange cannot tell whose money it is without a comment. */
    class NoMemo : WalletError()
    /** The fee grew several times over between the agreement and the signature. */
    class FeeJumped : WalletError()
    class Rejected(val reason: String?) : WalletError()
}

/** Free nodes refuse to search more than 50 000 blocks at once. */
private const val SPAN = 45_000L
private const val RECENT = 36 * 3600L
internal const val TRANSFER = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef"
private val GWEI = BigInteger.valueOf(1_000_000_000)
private fun BigInteger.pct(p: Int): BigInteger = multiply(BigInteger.valueOf(p.toLong())).divide(BigInteger.valueOf(100))

class EvmChain(private val urls: (Net) -> List<String>) {
    companion object { const val MULTICALL = "0xcA11bde05977b3631167028862bE2a173976CA11" }
    private val trace = Trace(this)
    private val nonces = HashMap<String, Pair<Long, Long>>()

    suspend fun rpc(net: Net, method: String, vararg p: Any?): JsonElement = Http.rpc(urls(net), method, params(*p))

    suspend fun call(net: Net, to: String, data: ByteArray): ByteArray =
        rpc(net, "eth_call", buildJsonObject { put("to", to); put("data", data.hex(true)) }, "latest").str.orEmpty().let { if (it.length > 2) it.unhex() else ByteArray(0) }

    suspend fun many(net: Net, calls: List<Pair<String, ByteArray>>): List<ByteArray?> =
        calls.chunked(300).flatMap { Abi.decodeAggregate3(call(net, MULTICALL, Abi.aggregate3(it))) }

    suspend fun balances(net: Net, owner: String, assets: List<Asset>): Map<String, BigInteger> =
        many(net, assets.map { a -> if (a.isNative) MULTICALL to Abi.ethBalance(owner) else a.address!! to Abi.balanceOf(owner) })
            .zip(assets) { r, a -> if (r == null) null else a.id to Abi.uint(r) }.filterNotNull().toMap()

    suspend fun fees(from: String, c: EvmCall): List<Fee> = coroutineScope {
        val hist = async { rpc(c.net, "eth_feeHistory", "0x5", "latest", buildJsonArray { add(10); add(50); add(90) }) }
        val gas = c.gasLimit ?: estimate(from, c)
        val h = hist.await()
        val base = h["baseFeePerGas"].list.lastOrNull().str?.hexToBig() ?: BigInteger.ZERO
        fun tip(i: Int) = h["reward"].list.mapNotNull { it[i].str?.hexToBig() }.sorted().let { if (it.isEmpty()) GWEI else it[it.size / 2] }
        // Where the network itself asks for nothing, the tip is all there is. Some blocks take a few for free, but nobody else's operation would be let in at zero.
        val least = if (base.signum() == 0) runCatching { rpc(c.net, "eth_gasPrice").str!!.hexToBig() }.getOrDefault(BigInteger.valueOf(50_000_000)) else BigInteger.ZERO
        val tips = listOf(tip(0).max(least), tip(1), tip(2)).let { (a, b, d) -> listOf(a, b.max(a.pct(105)), d.max(b.pct(115)).max(a.pct(120))) }
        val l1 = if (c.net.opStack) runCatching {
            val probe = EvmTx(c.net.chainId, 100, tips[1], base + tips[1], gas, c.to, c.value, c.data).sign(ByteArray(32) { 1 })
            Abi.uint(call(c.net, "0x420000000000000000000000000000000000000F", Abi.l1Fee(probe))).pct(115)
        }.getOrDefault(BigInteger.ZERO) else BigInteger.ZERO
        Speed.entries.map { s ->
            val t = tips[s.ordinal]
            val maxFee = base.pct(if (s == Speed.FAST) 200 else if (s == Speed.NORMAL) 150 else 125) + t
            Fee(s, (base + t) * gas + l1, maxFee * gas + l1, blockSeconds(c.net) * when (s) { Speed.SLOW -> 5; Speed.NORMAL -> 2; Speed.FAST -> 1 }, maxFee, t, gas, extra = l1)
        }
    }

    private fun blockSeconds(n: Net) = when (n) { Net.ETHEREUM, Net.SEPOLIA -> 12; else -> 3 }

    suspend fun estimate(from: String, c: EvmCall): BigInteger = try {
        val g = rpc(c.net, "eth_estimateGas", buildJsonObject { put("from", from); put("to", c.to); put("value", c.value.toQuantity()); if (c.data.isNotEmpty()) put("data", c.data.hex(true)) }).str!!.hexToBig()
        if (g == BigInteger.valueOf(21000)) g else g.pct(125)
    } catch (e: RpcError) {
        val m = e.message.orEmpty()
        if (m.contains("insufficient funds", true) || m.contains("OutOfFunds", true) || c.data.isEmpty() && (m.contains("exceeds balance", true) || m.contains("exceeds allowance", true))) throw WalletError.NoGas(c.net)
        throw WalletError.Reverted(revertReason(e))
    }

    private fun revertReason(e: RpcError): String? {
        val d = e.data
        if (d != null && d.startsWith("0x08c379a0")) return Abi.string(d.unhex().let { it.copyOfRange(4, it.size) })
        return e.message?.substringAfter("reverted:", "")?.trim()?.ifEmpty { null }
    }

    suspend fun nonce(net: Net, from: String): Long {
        val n = rpc(net, "eth_getTransactionCount", from, "pending").str!!.hexToBig().toLong()
        // Public nodes sit behind a balancer, so a node may not know about a transaction sent seconds ago.
        val (last, at) = nonces["$net$from"] ?: return n
        return if (System.currentTimeMillis() - at < 60_000) maxOf(n, last + 1) else n
    }

    /** Signs and sends. Returns the hash together with what is needed to speed the transaction up later. */
    suspend fun send(from: String, c: EvmCall, fee: Fee, key: ByteArray, nonce: Long? = null): Pair<String, EvmMeta> {
        val n = nonce ?: nonce(c.net, from)
        val raw = EvmTx(c.net.chainId, n, fee.tip, fee.maxFee, fee.gas, c.to, c.value, c.data).sign(key)
        val hash = keccak256(raw).hex(true)
        var sure = true
        try { rpc(c.net, "eth_sendRawTransaction", raw.hex(true)) } catch (e: IOException) {
            val m = e.message.orEmpty()
            // A node may take the transaction and lose the connection before answering; the next one then complains about the
            // nonce. Saying "failed" here once hid a real payment from the history and invited to pay twice. So the network is
            // asked, and if nobody can tell, the payment counts as sent and is followed until it is known either way.
            when {
                m.contains("already known", true) || m.contains("already exists", true) || landed(c.net, hash) -> Unit
                e !is RpcError || Http.refusal(m) -> sure = false
                m.contains("insufficient funds", true) -> throw WalletError.NoGas(c.net)
                else -> throw WalletError.Rejected(m)
            }
        }
        // When unsure, the place in the queue is not counted as taken: a second attempt gets the same one, so only one of the two can ever go through.
        if (sure) nonces["${c.net}$from"] = n to System.currentTimeMillis()
        return hash to EvmMeta(n, c.to, c.value, c.data.hex(true), fee.maxFee, fee.tip, fee.gas)
    }

    /** Whether any node has seen this transaction. */
    private suspend fun landed(net: Net, hash: String): Boolean {
        repeat(3) { n -> if (n > 0) delay(1500); for (u in urls(net)) if (runCatching { Http.rpc(listOf(u), "eth_getTransactionByHash", params(hash)) }.getOrNull() is JsonObject) return true }
        return false
    }
    /** True when the network answers and has neither the transaction nor its place in the queue taken. */
    suspend fun missing(net: Net, hash: String, from: String, nonce: Long): Boolean =
        rpc(net, "eth_getTransactionByHash", hash) is JsonNull && rpc(net, "eth_getTransactionCount", from, "latest").str!!.hexToBig().toLong() <= nonce

    /** Null while the transaction is still waiting. */
    suspend fun receipt(net: Net, hash: String): Pair<Boolean, BigInteger>? {
        val r = rpc(net, "eth_getTransactionReceipt", hash)
        if (r is JsonNull) return null
        val fee = (r["gasUsed"].str ?: "0x0").hexToBig() * (r["effectiveGasPrice"].str ?: "0x0").hexToBig() + (r["l1Fee"].str ?: "0x0").hexToBig()
        return (r["status"].str == "0x1") to fee
    }

    suspend fun waitReceipt(net: Net, hash: String, seconds: Int = 180): Boolean? {
        repeat(seconds / 3) { runCatching { receipt(net, hash) }.getOrNull()?.let { return it.first }; delay(3000) }
        return null
    }

    suspend fun allowance(net: Net, token: String, owner: String, spender: String) = Abi.uint(call(net, token, Abi.allowance(owner, spender)))
    suspend fun isContract(net: Net, a: String) = (rpc(net, "eth_getCode", a, "latest").str ?: "0x").let { it.length > 2 && !it.startsWith("0xef0100") } // 0xef0100 marks an ordinary account with EIP-7702 delegation

    suspend fun tokenInfo(net: Net, address: String): Asset? {
        val (s, n, d) = many(net, listOf(address to Abi.symbol(), address to Abi.name(), address to Abi.decimals()))
        val sym = Abi.string(s)?.tidy()?.take(16) ?: return null
        return Asset(net, address, sym, Abi.string(n)?.tidy()?.take(40) ?: sym, Abi.uint(d ?: return null).toInt().takeIf { it in 0..36 } ?: return null)
    }

    /**
     * The address behind a name. A node could answer with its own address, so every node of the list is asked and all the answers have to agree.
     * Names with letters other than Latin are refused: "а" and "a" look the same and lead to different people.
     */
    suspend fun resolveEns(name: String): String? = coroutineScope {
        if (!Regex("[a-zA-Z0-9_-]+(\\.[a-zA-Z0-9_-]+)+").matches(name)) return@coroutineScope null; val node = Abi.namehash(name)
        suspend fun ask(url: String, to: String, data: ByteArray) = Abi.address(Http.rpc(listOf(url), "eth_call", params(buildJsonObject { put("to", to); put("data", data.hex(true)) }, "latest")).str.orEmpty().let { if (it.length > 2) it.unhex() else ByteArray(0) })
        val said = urls(Net.ETHEREUM).map { u -> async { try { listOf(ask(u, "0x00000000000C2E074eC69A0dFb2997BA6C7d2e1e", Abi.ensResolver(node))?.let { ask(u, it, Abi.ensAddr(node)) }) } catch (e: IOException) { null } } }.awaitAll().filterNotNull().flatten()
        if (said.isEmpty()) throw IOException("no node"); said.distinct().singleOrNull()
    }

    private val explorer = Throttle(900)
    private suspend fun scan(net: Net, action: String, owner: String): List<JsonElement> = explorer.run {
        Http.get("https://api.routescan.io/v2/network/${if (net.test) "testnet" else "mainnet"}/evm/${net.chainId}/etherscan/api?module=account&action=$action&address=$owner&page=1&offset=40&sort=desc")
    }.let {
        // "No transactions found" is an answer; anything else without a list ("chain not supported") is a refusal, not an empty history.
        if (it["status"].str != "1" && !it["message"].str.orEmpty().startsWith("No ", true)) throw IOException(it["message"].str ?: "no history")
        it["result"].list
    }

    /** Networks the explorer has said it does not cover. */
    private val uncovered = java.util.Collections.synchronizedSet(HashSet<Net>())

    /** The explorer's list where it has one, otherwise the same read from the network itself, starting after block [from]. */
    suspend fun history(net: Net, owner: String, tokens: List<Asset>, from: Long, known: (String) -> Asset?): Trace.Found {
        if (net !in uncovered) try { return Trace.Found(explored(net, owner, known), 0, true) } catch (e: IOException) { if (e.message.orEmpty().contains("not supported", true)) uncovered += net }
        return trace.history(net, owner, tokens, from, known).let { Trace.Found(Trace.join(it.list), it.upTo, it.whole) }
    }

    suspend fun used(net: Net, owner: String) = rpc(net, "eth_getTransactionCount", owner, "latest").str!!.hexToBig().signum() > 0

    /** One transaction as [owner] sees it; null when another entry already tells the story. */
    fun describe(net: Net, owner: String, hash: String, other: String, value: BigInteger, input: String, time: Long, status: TxStatus, fee: BigInteger?, sent: Boolean = true): Tx? {
        val desc = if (input.length >= 10) runCatching { Abi.describe(input.unhex()) }.getOrNull() else null
        if (desc is Abi.Call.Transfer && status == TxStatus.OK) return null // the token's own entry shows the right amount
        val kind = when { desc is Abi.Call.Approve || desc is Abi.Call.ApproveAll -> TxKind.APPROVE; sent && input.length >= 10 -> TxKind.CONTRACT; sent -> TxKind.SEND; else -> TxKind.RECEIVE }
        return Tx(hash, net, kind, net.native, value, Addresses.checksum(other.ifEmpty { owner }.unhex()), time, status, fee)
    }

    private suspend fun explored(net: Net, owner: String, known: (String) -> Asset?): List<Tx> {
        val me = owner.lowercase(); val out = ArrayList<Tx>()
        for (t in scan(net, "txlist", owner)) {
            val value = t["value"].str?.toBigIntegerOrNull() ?: continue; val from = t["from"].str.orEmpty(); val sent = from.equals(me, true)
            if (value.signum() == 0 && !sent) continue
            describe(net, owner, t["hash"].str!!, if (sent) t["to"].str.orEmpty() else from, value, t["input"].str.orEmpty(), (t["timeStamp"].long ?: 0) * 1000,
                if (t["isError"].str == "1") TxStatus.FAILED else TxStatus.OK, t["gasUsed"].str?.toBigIntegerOrNull()?.times(t["gasPrice"].str?.toBigIntegerOrNull() ?: BigInteger.ZERO)?.takeIf { sent }, sent)?.let { out += it }
        }
        for (t in scan(net, "tokentx", owner)) {
            val addr = t["contractAddress"].str ?: continue; val value = t["value"].str?.toBigIntegerOrNull() ?: continue
            val from = t["from"].str.orEmpty(); val to = t["to"].str.orEmpty(); val k = known(addr); val sent = from.equals(me, true)
            val a = k ?: Asset(net, addr, t["tokenSymbol"].str.orEmpty().tidy().take(16), t["tokenName"].str.orEmpty().tidy().take(40), t["tokenDecimal"].str?.toIntOrNull() ?: 18)
            out += Tx(t["hash"].str!!, net, if (sent) TxKind.SEND else TxKind.RECEIVE, a, value, Addresses.checksum((if (sent) to else from).unhex()), (t["timeStamp"].long ?: 0) * 1000, TxStatus.OK,
                suspicious = k == null || value.signum() == 0)
        }
        return Trace.join(out.distinctBy { it.id })
    }

    /**
     * Token transfers of about the last day and a half read straight from the network, for when the explorer does not answer.
     * Only [tokens] are looked at, and plain coin transfers leave no trace of this kind, so the result is never the whole history.
     */
    suspend fun recent(net: Net, owner: String, tokens: List<Asset>): List<Tx> = coroutineScope {
        val by = tokens.filter { it.address != null }.associateBy { it.address!!.lowercase() }; if (by.isEmpty()) return@coroutineScope emptyList()
        val topic = "0x" + "0".repeat(24) + owner.lowercase().removePrefix("0x"); val last = rpc(net, "eth_blockNumber").str!!.hexToBig().toLong()
        suspend fun time(b: Long) = rpc(net, "eth_getBlockByNumber", "0x" + b.toString(16), false)["timestamp"].str!!.hexToBig().toLong()
        // Networks make blocks at very different speeds, from five a second to one in twelve seconds.
        val seconds = if (last > SPAN) (time(last) - time(last - SPAN)).coerceAtLeast(1) else RECENT
        val windows = ((RECENT + seconds - 1) / seconds).coerceIn(1, 16); val gate = Semaphore(4)
        val parts = (0 until windows).flatMap { w -> listOf(true, false).map { mine -> async { gate.withPermit { runCatching {
            val end = last - w * SPAN; if (end <= 0) return@runCatching emptyList<Tx>()
            rpc(net, "eth_getLogs", buildJsonObject { put("fromBlock", "0x" + maxOf(0, end - SPAN + 1).toString(16)); put("toBlock", "0x" + end.toString(16)); putJsonArray("address") { by.keys.forEach { add(it) } }
                putJsonArray("topics") { add(TRANSFER); if (mine) add(topic) else add(JsonNull); if (!mine) add(topic) } }).list.mapNotNull { l ->
                val a = by[l["address"].str?.lowercase()]; val t = l["topics"].list; val v = l["data"].str?.takeIf { it.length > 2 }?.hexToBig(); if (a == null || t.size != 3 || v == null) return@mapNotNull null
                val at = l["blockTimestamp"].str?.hexToBig()?.toLong() ?: time(l["blockNumber"].str!!.hexToBig().toLong())
                Tx(l["transactionHash"].str!!, net, if (mine) TxKind.SEND else TxKind.RECEIVE, a, v, Addresses.checksum(t[if (mine) 2 else 1].str!!.takeLast(40).unhex()), at * 1000, TxStatus.OK, suspicious = v.signum() == 0)
            }
        }.onFailure { if (it is CancellationException) throw it } } } } }.awaitAll()
        if (parts.all { it.isFailure }) throw parts.first().exceptionOrNull()!!
        parts.flatMap { it.getOrDefault(emptyList()) }.distinctBy { it.id }
    }

    /** ERC-721 tokens the address holds now: candidates come from the transfer log, ownership is then checked on chain. */
    suspend fun nfts(net: Net, owner: String, held: List<Pair<String, BigInteger>> = emptyList()): List<Nft> {
        val seen = LinkedHashMap<String, Triple<String, BigInteger, String>>(); held.forEach { (c, id) -> seen["${c.lowercase()}:$id"] = Triple(c, id, "") }
        val lists = listOf("tokennfttx", "token1155tx").map { a -> runCatching { scan(net, a, owner) }.onFailure { if (it is CancellationException) throw it } }; if (lists.all { it.isFailure } && held.isEmpty()) throw lists[0].exceptionOrNull()!!
        for (t in lists.flatMap { it.getOrDefault(emptyList()) }) {
            val c = t["contractAddress"].str ?: continue; val id = t["tokenID"].str?.toBigIntegerOrNull() ?: continue
            seen.putIfAbsent("${c.lowercase()}:$id", Triple(c, id, t["tokenName"].str.orEmpty().tidy().take(60)))
        }
        if (seen.isEmpty()) return emptyList()
        val list = seen.values.toList()
        val r = many(net, list.flatMap { listOf(it.first to Abi.nftOwner(it.second), it.first to Abi.nftUri(it.second), it.first to Abi.manyBalance(owner, it.second), it.first to Abi.manyUri(it.second), it.first to Abi.name()) })
        return list.mapIndexedNotNull { i, (c, id, name) ->
            val one = Abi.address(r[5 * i])?.equals(owner, true) == true; val many = !one && Abi.uint(r[5 * i + 2]).signum() > 0; val of = name.ifEmpty { Abi.string(r[5 * i + 4]).orEmpty().tidy().take(60) }
            if (one) Nft(net, Addresses.checksum(c.unhex()), id, of, Abi.string(r[5 * i + 1])) else if (many) Nft(net, Addresses.checksum(c.unhex()), id, of, Abi.string(r[5 * i + 3])?.replace("{id}", Abi.word(id).hex()), many = true) else null
        }
    }
}

data class Nft(val net: Net, val contract: String, val tokenId: BigInteger, val collection: String, val uri: String?, val name: String? = null, val image: String? = null, val about: String? = null, /** ERC-1155. */ val many: Boolean = false) {
    val id get() = "${net.name}:$contract:$tokenId"
}

/** Bitcoin, Litecoin and Dogecoin: the same rules, but every free server speaks a language of its own. */
class BtcChain(private val urls: (Net) -> List<String>, private val net: Net = Net.BITCOIN) {
    private val kind = Btc.kind(net.family)

    /** A payment as the network keeps it: who put in how much, who got how much. */
    private class Move(val id: String, val done: Boolean, val time: Long, val fee: Long, val ins: List<Pair<String, Long>>, val outs: List<Pair<String, Long>>)
    private interface Server {
        suspend fun balance(a: String): Long
        suspend fun coins(a: String): List<Utxo>
        /** Units per virtual byte: cheaper, usual, faster. */ suspend fun rates(): List<Double>
        suspend fun push(hex: String)
        /** Whether the payment is in a block; null when the server knows nothing about it. */ suspend fun done(id: String): Boolean?
        suspend fun moves(a: String): List<Move>
    }
    private fun units(coins: String?) = coins!!.toBigDecimal().movePointRight(8).toLong()

    /** mempool.space, blockstream.info, litecoinspace.org. */
    private inner class Esplora(val u: String) : Server {
        override suspend fun balance(a: String) = Http.get("$u/address/$a").let { r -> fun s(k: String) = r[k]["funded_txo_sum"].long!! - r[k]["spent_txo_sum"].long!!
            s("chain_stats") + s("mempool_stats") }
        override suspend fun coins(a: String) = Http.get("$u/address/$a/utxo").jsonArray.map { Utxo(it["txid"].str!!, it["vout"].long!!, it["value"].long!!, it["status"]["confirmed"].bool) }
        override suspend fun rates() = try { Http.get("$u/v1/fees/recommended").let { r -> listOf(r["hourFee"].dbl!!, r["halfHourFee"].dbl!!, r["fastestFee"].dbl!!) } } catch (e: HttpError) { Http.get("$u/fee-estimates").let { r -> listOf(r["6"].dbl!!, r["3"].dbl!!, r["1"].dbl!!) } }
        override suspend fun push(hex: String) { Http.text("$u/tx", hex, "text/plain") }
        override suspend fun done(id: String) = Http.get("$u/tx/$id/status")["confirmed"].bool
        override suspend fun moves(a: String) = Http.get("$u/address/$a/txs").jsonArray.map { t -> fun side(x: JsonElement?) = x["scriptpubkey_address"].str.orEmpty() to (x["value"].long ?: 0)
            Move(t["txid"].str!!, t["status"]["confirmed"].bool, (t["status"]["block_time"].long ?: 0) * 1000, t["fee"].long ?: 0, t["vin"].list.map { side(it["prevout"]) }, t["vout"].list.map { side(it) }) }
    }
    private inner class Blockbook(val u: String) : Server {
        override suspend fun balance(a: String) = Http.get("$u/address/$a?details=basic").let { it["balance"].long!! + (it["unconfirmedBalance"].long ?: 0) }
        override suspend fun coins(a: String) = Http.get("$u/utxo/$a").jsonArray.map { Utxo(it["txid"].str!!, it["vout"].long!!, it["value"].long!!, (it["confirmations"].long ?: 0) > 0) }
        /** The answer is in coins per thousand bytes; for some depths there is none. */
        override suspend fun rates() = coroutineScope { val r = listOf(10, 5, 2).map { n -> async { runCatching { units(Http.get("$u/estimatefee/$n")["result"].str) / 1000.0 }.onFailure { if (it is CancellationException) throw it }.getOrNull()?.takeIf { it > 0 } } }.awaitAll(); val some = r.filterNotNull().ifEmpty { throw IOException("no fees") }; listOf(r[0] ?: some.min(), r[1] ?: some.min(), r[2] ?: some.max()) }
        override suspend fun push(hex: String) { val r = Http.text("$u/sendtx/", hex, "text/plain"); if (json.parseToJsonElement(r)["result"].str == null) throw HttpError(400, r) }
        override suspend fun done(id: String) = (Http.get("$u/tx/$id")["confirmations"].long ?: 0) > 0
        override suspend fun moves(a: String) = Http.get("$u/address/$a?details=txs&pageSize=25").let { r -> r["balance"].str!!; r["transactions"].list }.map { t -> fun side(x: JsonElement?) = x["addresses"].list.singleOrNull().str.orEmpty() to (x["value"].long ?: 0)
            Move(t["txid"].str!!, (t["confirmations"].long ?: 0) > 0, (t["blockTime"].long ?: 0) * 1000, t["fees"].long ?: 0, t["vin"].list.map { side(it) }, t["vout"].list.map { side(it) }) }
    }
    private inner class Cypher(val u: String) : Server {
        override suspend fun balance(a: String) = Http.get("$u/addrs/$a/balance")["final_balance"].long!!
        override suspend fun coins(a: String) = Http.get("$u/addrs/$a?unspentOnly=true&limit=2000").let { r -> r["final_balance"].long!!; (r["txrefs"].list + r["unconfirmed_txrefs"].list).filter { (it["tx_output_n"].long ?: -1) >= 0 && !it["spent"].bool && !it["double_spend"].bool }.map { Utxo(it["tx_hash"].str!!, it["tx_output_n"].long!!, it["value"].long!!, (it["confirmations"].long ?: 0) > 0) } }
        override suspend fun rates() = Http.get(u).let { r -> listOf("low", "medium", "high").map { r["${it}_fee_per_kb"].dbl!! / 1000 } }
        override suspend fun push(hex: String) { Http.post("$u/txs/push", buildJsonObject { put("tx", hex) }) }
        override suspend fun done(id: String) = (Http.get("$u/txs/$id?limit=1")["confirmations"].long ?: 0) > 0
        override suspend fun moves(a: String) = Http.get("$u/addrs/$a/full?limit=25&txlimit=2000").let { r -> r["final_balance"].long!!; r["txs"].list }.map { t -> fun side(x: JsonElement?, v: String) = x["addresses"].list.singleOrNull().str.orEmpty() to (x[v].long ?: 0)
            Move(t["hash"].str!!, (t["confirmations"].long ?: 0) > 0, runCatching { java.time.Instant.parse(t["confirmed"].str ?: t["received"].str!!).toEpochMilli() }.getOrDefault(System.currentTimeMillis()), t["fees"].long ?: 0, t["inputs"].list.map { side(it, "output_value") }, t["outputs"].list.map { side(it, "value") }) }
    }
    private fun server(u: String): Server = if ("blockcypher" in u) Cypher(u) else if (u.endsWith("/api/v2")) Blockbook(u) else Esplora(u)
    private suspend fun <T> ask(f: suspend Server.() -> T): T = Http.first(urls(net)) { u -> sane { server(u).f() } }

    suspend fun balance(a: String): BigInteger = BigInteger.valueOf(ask { balance(a) })
    suspend fun utxos(a: String) = ask { coins(a) }

    /** Fee rates per virtual byte. Dogecoin counts in thousands and asks for a hundredth of a coin per thousand bytes at the least; a guess far above that is only a guess. */
    suspend fun rates(): List<Double> { val (a, b, d) = ask { rates() }; val least = if (kind == Btc.Kind.DOGE) 1000.0 else 1.0; val most = if (kind == Btc.Kind.DOGE) 100_000.0 else Double.MAX_VALUE
        val slow = a.coerceIn(least, most); val mid = b.coerceIn(slow, most); return listOf(slow, mid, d.coerceIn(if (kind == Btc.Kind.DOGE) mid else mid + 0.5, most)) }
    private val least get() = "${kind.dust.toBigDecimal().movePointLeft(8).stripTrailingZeros().toPlainString()} ${net.symbol}"

    suspend fun fees(from: String, to: String, amount: BigInteger, max: Boolean): List<Fee> = coroutineScope {
        val u = async { utxos(from) }; val rates = rates(); val coins = u.await(); val block = when (kind) { Btc.Kind.BTC -> 600; Btc.Kind.LTC -> 150; Btc.Kind.DOGE -> 60 }
        Speed.entries.map { s ->
            val plan = try { Btc.plan(coins, to, from, if (max) 0 else amount.longValueExact(), rates[s.ordinal], max, kind) } catch (e: InsufficientFunds) { throw WalletError.NotEnough() } catch (e: IllegalArgumentException) { throw WalletError.TooSmall(least) }
            Fee(s, plan.fee.toBigInteger(), plan.fee.toBigInteger(), block * when (s) { Speed.SLOW -> 6; Speed.NORMAL -> 3; Speed.FAST -> 1 }, rate = rates[s.ordinal])
        }
    }

    suspend fun send(from: String, to: String, amount: BigInteger, max: Boolean, fee: Fee, key: ByteArray): Triple<String, BigInteger, BigInteger> {
        val plan = try { Btc.plan(utxos(from), to, from, if (max) 0 else amount.longValueExact(), fee.rate, max, kind) } catch (e: InsufficientFunds) { throw WalletError.NotEnough() }
        // The coins are asked for anew; the fee must stay close to the one that was agreed to.
        if (plan.fee.toBigInteger() > fee.max * BigInteger.TWO) throw WalletError.FeeJumped()
        val tx = Btc.sign(plan, to, from, key, kind); val hex = fr.acinq.bitcoin.Transaction.write(tx).hex(); val id = tx.txid.toString(); val sent = Triple(id, plan.amount.toBigInteger(), plan.fee.toBigInteger())
        var last: Exception = IOException()
        for (u in urls(net)) try { sane { server(u).push(hex) }; return sent } catch (e: HttpError) {
            // The server before this one may have passed it on and gone silent. Then this one has it already, and that is not a refusal.
            if (e.body.contains("already", true) || landed(id)) return sent
            if (e.code in 400..499 && e.code != 429) throw WalletError.Rejected(reason(e.body)); last = e } catch (e: IOException) { last = e }
        if (landed(id)) return sent; throw last
    }
    private fun reason(t: String): String = runCatching { json.parseToJsonElement(t).let { it["error"].let { e -> e["message"].str ?: e.str }  } }.getOrNull() ?: t
    private suspend fun landed(id: String): Boolean = urls(net).any { u -> runCatching { sane { server(u).done(id) } }.onFailure { if (it is CancellationException) throw it }.getOrNull() != null }

    suspend fun status(hash: String): Boolean? = try { if (ask { done(hash) } == true) true else null } catch (e: HttpError) { null }

    suspend fun history(a: String): List<Tx> = ask { moves(a) }.map { t ->
        val spent = t.ins.filter { it.first == a }.sumOf { it.second }; val got = t.outs.filter { it.first == a }.sumOf { it.second }; val out = spent > 0
        val other = if (out) t.outs.firstOrNull { it.first.isNotEmpty() && it.first != a }?.first ?: a else t.ins.firstOrNull()?.first.orEmpty()
        Tx(t.id, net, if (out) TxKind.SEND else TxKind.RECEIVE, net.native, BigInteger.valueOf(if (out) (spent - got - t.fee).coerceAtLeast(0) else got), other,
            if (t.done) t.time else System.currentTimeMillis(), if (t.done) TxStatus.OK else TxStatus.PENDING, if (out) t.fee.toBigInteger() else null)
    }
}

/** An answer in an unexpected form is the server's fault, and another one may do better. */
private suspend fun <T> sane(f: suspend () -> T): T = try { f() } catch (e: CancellationException) { throw e } catch (e: IOException) { throw e } catch (e: RuntimeException) { throw IOException("bad answer") }

internal fun tokenProgram(owner: String?): String = owner?.takeIf { it == Solana.TOKEN || it == Solana.TOKEN_2022 } ?: throw WalletError.BadRecipient()

class SolChain(private val urls: (Net) -> List<String>) {
    private suspend fun rpc(m: String, vararg p: Any?) = Http.rpc(urls(Net.SOLANA), m, params(*p))
    private val parsed = buildJsonObject { put("encoding", "jsonParsed") }
    private val rentFree = BigInteger.valueOf(890_880); private val tokenRent = BigInteger.valueOf(2_039_280)

    suspend fun balances(owner: String): Map<String, BigInteger> = coroutineScope {
        val sol = async { rpc("getBalance", owner)["value"].long!!.toBigInteger() }
        val tokens = listOf(Solana.TOKEN, Solana.TOKEN_2022).map { p -> async { runCatching { rpc("getTokenAccountsByOwner", owner, buildJsonObject { put("programId", p) }, parsed)["value"].list }.getOrDefault(emptyList()) } }
        buildMap {
            put(Net.SOLANA.native.id, sol.await())
            tokens.flatMap { it.await() }.forEach { t ->
                val i = t["account"]["data"]["parsed"]["info"]; val id = "SOLANA:${i["mint"].str}"
                put(id, (get(id) ?: BigInteger.ZERO) + (i["tokenAmount"]["amount"].str?.toBigIntegerOrNull() ?: BigInteger.ZERO))
            }
        }
    }
    suspend fun decimals(mint: String): Int? = rpc("getAccountInfo", mint, parsed)["value"]["data"]["parsed"]["info"]["decimals"].long?.toInt()
    private suspend fun lamports(a: String) = rpc("getBalance", a)["value"].long!!.toBigInteger()
    /** The program that keeps this token. The answer comes from a node and decides which program gets the owner's signature, so only the two real token programs are taken. */
    private suspend fun program(mint: String) = tokenProgram(rpc("getAccountInfo", mint, parsed)["value"]["owner"].str)
    /** A wallet's address belongs to the system program or does not exist yet. Anything else is a contract, a token or a token account, and money sent there is lost. */
    private suspend fun person(a: String) { val o = rpc("getAccountInfo", a, parsed)["value"]["owner"].str; if (o != null && o != Solana.SYSTEM) throw WalletError.BadRecipient() }

    suspend fun fees(from: String, to: String, asset: Asset, amount: BigInteger): List<Fee> = coroutineScope {
        var extra = BigInteger.ZERO; val ok = async { person(to) }; val paid = async { runCatching { rpc("getRecentPrioritizationFees", buildJsonArray { add(from) }).list.mapNotNull { it["prioritizationFee"].long } }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList()).sorted() }
        ok.await(); if (asset.isNative) { if (amount < rentFree && lamports(to).signum() == 0) throw WalletError.TooSmall("0.00089088 SOL") }
        else {
            if (!Solana.isOnCurve(unbase58(to))) throw WalletError.BadRecipient()
            val ata = Solana.associatedToken(to, asset.address!!, program(asset.address))
            if (rpc("getAccountInfo", ata, parsed)["value"].let { it == null || it is JsonNull }) extra = tokenRent
        }
        val recent = paid.await()
        val mid = (if (recent.isEmpty()) 0 else recent[recent.size / 2]).coerceIn(20_000, 3_000_000)
        val limit = if (asset.isNative) 1000L else 80_000L
        Speed.entries.map { s ->
            val price = when (s) { Speed.SLOW -> mid / 4; Speed.NORMAL -> mid; Speed.FAST -> mid * 5 }
            val f = BigInteger.valueOf(5000 + (price * limit + 999_999) / 1_000_000) + extra
            Fee(s, f, f, when (s) { Speed.SLOW -> 20; Speed.NORMAL -> 5; Speed.FAST -> 2 }, tip = price.toBigInteger(), extra = extra)
        }
    }

    suspend fun send(from: String, to: String, asset: Asset, amount: BigInteger, fee: Fee, seed: ByteArray): String {
        val hash = rpc("getLatestBlockhash", buildJsonObject { put("commitment", "finalized") })["value"]["blockhash"].str!!
        val msg = if (asset.isNative) Solana.transfer(from, to, amount.longValueExact(), hash, fee.tip.toLong())
            else Solana.tokenTransfer(from, to, asset.address!!, program(asset.address), amount.longValueExact(), asset.decimals, hash, fee.tip.toLong())
        val tx = Solana.sign(msg, seed)
        try { rpc("sendTransaction", b64(tx), buildJsonObject { put("encoding", "base64"); put("maxRetries", 10) }) } catch (e: RpcError) { throw WalletError.Rejected(e.message) }
        return base58(tx.copyOfRange(1, 65))
    }

    /**
     * A swap into SOL paid for by somebody else: [raw] is checked step by step and then run for trial on a node. Afterwards the owner
     * has to have at least [least] more, no more than [amount] of [mint] less, and every other token he holds untouched.
     */
    suspend fun sponsored(raw: ByteArray, me: String, mint: String, amount: BigInteger, least: BigInteger) = coroutineScope {
        val t = Solana.read(raw); val tip = Solana.sponsored(t, me); check(BigInteger.valueOf(tip) <= least / BigInteger.valueOf(10)) { "a large payment" }; val src = Solana.associatedToken(me, mint, program(mint))
        val mine = listOf(Solana.TOKEN, Solana.TOKEN_2022).map { p -> async { rpc("getTokenAccountsByOwner", me, buildJsonObject { put("programId", p) }, buildJsonObject { put("encoding", "base64") })["value"].list } }.flatMap { it.await() }
        val was = mine.associate { it["pubkey"].str!! to unb64(it["account"]["data"][0].str!!) }; val before = lamports(me); val all = (listOf(src) + was.keys.filter { it != src }).take(60)
        val r = rpc("simulateTransaction", b64(raw), buildJsonObject { put("encoding", "base64"); put("sigVerify", false); put("commitment", "confirmed"); putJsonObject("accounts") { put("encoding", "base64"); putJsonArray("addresses") { add(me); all.forEach { add(it) } } } })["value"]
        r["err"].let { e -> if (e != null && e !is JsonNull) throw WalletError.Reverted(null) }
        val after = r["accounts"].list; check(after.size == all.size + 1) { "short answer" }
        check(after[0]["owner"].str == Solana.SYSTEM && after[0]["lamports"].long!!.toBigInteger() - before >= least) { "too little comes back" }
        all.forEachIndexed { i, a -> val old = was[a] ?: return@forEachIndexed; val x = after[i + 1]; if (a == Solana.associatedToken(me, Solana.WRAPPED, Solana.TOKEN)) return@forEachIndexed
            // Bytes 0..64: the coin and the owner, then the amount, then who else may spend and close.
            val now = unb64(checkNotNull(x["data"][0].str) { "an account is gone" }); fun held(b: ByteArray) = BigInteger(1, b.copyOfRange(64, 72).reversedArray())
            check(now.size == old.size && now.copyOf(64).contentEquals(old.copyOf(64)) && now.copyOfRange(72, now.size).contentEquals(old.copyOfRange(72, old.size))) { "an account changes hands" }
            check(held(old) - held(now) <= (if (a == src) amount else BigInteger.ZERO)) { "too much goes away" } }
        t
    }

    suspend fun status(sig: String): Boolean? {
        val v = rpc("getSignatureStatuses", buildJsonArray { add(sig) }, buildJsonObject { put("searchTransactionHistory", true) })["value"][0]
        if (v == null || v is JsonNull) return null
        if (v["err"].let { it != null && it !is JsonNull }) return false
        return if (v["confirmationStatus"].str in setOf("confirmed", "finalized")) true else null
    }

    suspend fun history(owner: String, known: (String) -> Asset?): List<Tx> {
        val sigs = rpc("getSignaturesForAddress", owner, buildJsonObject { put("limit", 12) }).list
        return sigs.mapNotNull { s ->
            val sig = s["signature"].str ?: return@mapNotNull null
            runCatching {
                delay(120)
                val t = rpc("getTransaction", sig, buildJsonObject { put("encoding", "jsonParsed"); put("maxSupportedTransactionVersion", 0) })
                val meta = t["meta"]; val keys = t["transaction"]["message"]["accountKeys"].list.map { it["pubkey"].str.orEmpty() }
                val i = keys.indexOf(owner); val failed = meta["err"].let { it != null && it !is JsonNull }
                val time = (t["blockTime"].long ?: 0) * 1000; val fee = meta["fee"].long ?: 0
                fun tokens(k: String) = meta[k].list.filter { it["owner"].str == owner }.associate { it["mint"].str!! to (it["uiTokenAmount"]["amount"].str!!.toBigInteger() to it["uiTokenAmount"]["decimals"].long!!.toInt()) }
                val pre = tokens("preTokenBalances"); val post = tokens("postTokenBalances")
                val moved = (pre.keys + post.keys).map { m -> m to ((post[m]?.first ?: BigInteger.ZERO) - (pre[m]?.first ?: BigInteger.ZERO)) }.firstOrNull { it.second.signum() != 0 }
                val status = if (failed) TxStatus.FAILED else TxStatus.OK
                if (moved != null) {
                    val a = known(moved.first)
                    val other = (meta["postTokenBalances"].list + meta["preTokenBalances"].list).firstOrNull { it["mint"].str == moved.first && it["owner"].str != owner }?.get("owner").str.orEmpty()
                    Tx(sig, Net.SOLANA, if (moved.second.signum() < 0) TxKind.SEND else TxKind.RECEIVE, a ?: Asset(Net.SOLANA, moved.first, moved.first.take(4), moved.first.take(8), (post[moved.first] ?: pre[moved.first])!!.second), moved.second.abs(), other, time, status, if (i == 0) fee.toBigInteger() else null, suspicious = a == null)
                } else {
                    val d = (meta["postBalances"][i].long ?: 0) - (meta["preBalances"][i].long ?: 0) + if (i == 0) fee else 0
                    Tx(sig, Net.SOLANA, if (d < 0) TxKind.SEND else if (d > 0) TxKind.RECEIVE else TxKind.CONTRACT, Net.SOLANA.native, d.toBigInteger().abs(), keys.firstOrNull { it != owner && it.length > 20 }.orEmpty(), time, status, if (i == 0) fee.toBigInteger() else null, suspicious = d in 1..9999)
                }
            }.getOrNull()
        }
    }
}

class TronChain(private val urls: (Net) -> List<String>) {
    /** TronGrid closes for a second at a time, so short pauses and more attempts get through. */
    private val gate = Throttle(600, 7, false)
    /** Account pages and history exist only in TronGrid's index. */
    private suspend fun index(p: String) = gate.run { Http.get("https://api.trongrid.io$p") }
    private suspend fun post(p: String, b: JsonObject): JsonElement = Http.first(urls(Net.TRON), patience = if (p == "/wallet/broadcasthex") 60_000 else 1_800) { u -> try { Http.post(u + p, b) } catch (e: kotlinx.serialization.SerializationException) { throw IOException("bad answer") } }
    private suspend fun view(from: String, contract: String, fn: String, arg: ByteArray = ByteArray(0)) = post("/wallet/triggerconstantcontract", buildJsonObject {
        put("owner_address", from); put("contract_address", contract); put("function_selector", fn); put("parameter", arg.hex()); put("visible", true)
    })

    suspend fun balances(a: String, tokens: List<Asset>): Map<String, BigInteger> = try {
        val d = index("/v1/accounts/$a")["data"][0]
        buildMap {
            put(Net.TRON.native.id, (d["balance"].long ?: 0).toBigInteger())
            tokens.forEach { put(it.id, BigInteger.ZERO) }
            d["trc20"].list.forEach { o -> (o as JsonObject).forEach { (k, v) -> put("TRON:$k", v.str!!.toBigInteger()) } }
        }
    } catch (e: IOException) {
        buildMap {
            put(Net.TRON.native.id, (post("/wallet/getaccount", buildJsonObject { put("address", a); put("visible", true) })["balance"].long ?: 0).toBigInteger())
            for (t in tokens) view(a, t.address!!, "balanceOf(address)", Addresses.tronToEvmBytes(a).leftPad(32))["constant_result"][0].str?.let { put(t.id, Abi.uint(it.unhex())) }
        }
    }

    suspend fun tokenInfo(contract: String): Asset? = runCatching {
        fun JsonElement.out() = this["constant_result"][0].str?.unhex()
        val sym = Abi.string(view(contract, contract, "symbol()").out())!!.tidy().take(16); val d = Abi.uint(view(contract, contract, "decimals()").out()!!).toInt()
        Asset(Net.TRON, contract, sym, Abi.string(view(contract, contract, "name()").out())?.tidy()?.take(40) ?: sym, d)
    }.getOrNull()

    suspend fun fees(from: String, to: String, asset: Asset, amount: BigInteger): List<Fee> {
        val res = post("/wallet/getaccountresource", buildJsonObject { put("address", from); put("visible", true) })
        val bandwidth = maxOf((res["freeNetLimit"].long ?: 0) - (res["freeNetUsed"].long ?: 0), (res["NetLimit"].long ?: 0) - (res["NetUsed"].long ?: 0))
        val size = if (asset.isNative) 270L else 350L
        var sun = if (bandwidth >= size) 0L else size * 1000
        var limit = 0L
        if (asset.isNative) {
            val exists = post("/wallet/getaccount", buildJsonObject { put("address", to); put("visible", true) })["address"].str != null
            if (!exists) sun = 1_100_000 // opening a new TRON account costs 1.1 TRX
        } else {
            val r = view(from, asset.address!!, "transfer(address,uint256)", Abi.transfer(Addresses.tronToEvmBytes(to).hex(true), amount).let { it.copyOfRange(4, it.size) })
            if (r["result"]["message"].str != null) throw WalletError.Reverted(runCatching { String(r["result"]["message"].str!!.unhex()) }.getOrNull())
            val energy = r["energy_used"].long ?: 65_000
            val price = post("/wallet/getchainparameters", buildJsonObject {})["chainParameter"].list.firstOrNull { it["key"].str == "getEnergyFee" }?.get("value").long ?: 100
            val free = (res["EnergyLimit"].long ?: 0) - (res["EnergyUsed"].long ?: 0)
            sun += (energy - free).coerceAtLeast(0) * price
            limit = energy * price * 13 / 10
        }
        val f = sun.toBigInteger()
        return listOf(Fee(Speed.NORMAL, f, f, 6, gas = limit.toBigInteger()))
    }

    suspend fun send(from: String, to: String, asset: Asset, amount: BigInteger, fee: Fee, key: ByteArray): String {
        val b = post("/wallet/getnowblock", buildJsonObject {}); val h = b["block_header"]["raw_data"]
        val ref = Tron.BlockRef(h["number"].long!!, b["blockID"].str!!, h["timestamp"].long!!)
        val now = System.currentTimeMillis()
        val raw = if (asset.isNative) Tron.transfer(from, to, amount.longValueExact(), ref, now) else Tron.tokenTransfer(from, to, asset.address!!, amount, fee.gas.toLong(), ref, now)
        val r = post("/wallet/broadcasthex", buildJsonObject { put("transaction", Tron.sign(raw, key).hex()) })
        if (!r["result"].bool) throw WalletError.Rejected(r["message"].str?.let { m -> runCatching { String(m.unhex()) }.getOrDefault(m) } ?: r["code"].str)
        return Tron.txId(raw)
    }

    suspend fun status(hash: String): Boolean? {
        val r = post("/wallet/gettransactioninfobyid", buildJsonObject { put("value", hash) })
        if (r["id"].str == null) return null
        return r["result"].str != "FAILED"
    }

    suspend fun history(a: String, known: (String) -> Asset?): List<Tx> {
        val native = index("/v1/accounts/$a/transactions?limit=25&only_confirmed=false")["data"].list.mapNotNull { t ->
            val c = t["raw_data"]["contract"][0]; if (c["type"].str != "TransferContract") return@mapNotNull null
            val v = c["parameter"]["value"]; val from = Addresses.tronHexToBase58(v["owner_address"].str!!); val to = Addresses.tronHexToBase58(v["to_address"].str!!); val amt = v["amount"].long ?: 0
            Tx(t["txID"].str!!, Net.TRON, if (from == a) TxKind.SEND else TxKind.RECEIVE, Net.TRON.native, amt.toBigInteger(), if (from == a) to else from, t["block_timestamp"].long ?: 0,
                if (t["ret"][0]["contractRet"].str == "SUCCESS") TxStatus.OK else TxStatus.FAILED, t["ret"][0]["fee"].long?.toBigInteger(), suspicious = from != a && amt < 10_000)
        }
        val tokens = index("/v1/accounts/$a/transactions/trc20?limit=25&only_confirmed=false")["data"].list.mapNotNull { t ->
            if (t["type"].str != "Transfer") return@mapNotNull null
            val i = t["token_info"]; val from = t["from"].str!!; val v = t["value"].str!!.toBigInteger(); val k = known(i["address"].str!!)
            Tx(t["transaction_id"].str!!, Net.TRON, if (from == a) TxKind.SEND else TxKind.RECEIVE, k ?: Asset(Net.TRON, i["address"].str, i["symbol"].str.orEmpty().tidy().take(16), i["name"].str.orEmpty().tidy().take(40), i["decimals"].long?.toInt() ?: 6), v,
                if (from == a) t["to"].str!! else from, t["block_timestamp"].long ?: 0, TxStatus.OK, suspicious = k == null || v.signum() == 0)
        }
        return native + tokens
    }
}

class TonChain(private val urls: (Net) -> List<String>) {
    /** Two services that know the same and answer differently. Both limit those who come without a key. */
    private val api = Throttle(300); private val center = Throttle(1_100)
    private suspend fun <T> ask(a: suspend (suspend (String) -> JsonElement) -> T, b: suspend (suspend (String) -> JsonElement) -> T): T = Http.first(urls(Net.TON), { it is WalletError }, 3_500) { u ->
        sane { if ("tonapi" in u) a { p -> api.run { Http.get(u + p) } } else b { p -> center.run { Http.get(u + p) } } } }
    private fun plain(raw: String?) = TonAddress.parse(raw.orEmpty())!!.text(false)
    private fun coin(raw: String?) = TonAddress.parse(raw.orEmpty())!!.text(true)

    suspend fun balances(a: String, tokens: List<Asset>): Map<String, BigInteger> = coroutineScope {
        val own = async { account(a).balance }
        val held = async { ask({ get -> get("/accounts/$a/jettons")["balances"]!!.jsonArray.map { it["jetton"]["address"].str to it["balance"].str } }, { get -> get("/v3/jetton/wallets?owner_address=$a&limit=500&exclude_zero_balance=true")["jetton_wallets"]!!.jsonArray.map { it["jetton"].str to it["balance"].str } }) }
        buildMap { put(Net.TON.native.id, own.await()); tokens.forEach { put(it.id, BigInteger.ZERO) }; held.await().forEach { (j, v) -> v!!.toBigInteger().let { if (it.signum() > 0) put("TON:${coin(j)}", it) } } }
    }

    private class Account(val balance: BigInteger, /** A contract is there; for a wallet that means it has already sent something. */ val active: Boolean, /** An exchange that finds out whose money it is by the comment. Null when nobody said. */ val memo: Boolean?)
    private suspend fun account(a: String): Account = ask({ get -> get("/accounts/$a").let { Account(it["balance"].str!!.toBigInteger(), it["status"].str == "active", it["memo_required"].bool) } },
        { get -> get("/v2/getWalletInformation?address=$a")["result"].let { Account(it["balance"].str!!.toBigInteger().max(BigInteger.ZERO), it["account_state"].str == "active", null) } })
    private suspend fun seqno(a: String): Long = ask({ get -> get("/wallet/$a/seqno")["seqno"].long!! }, { get -> get("/v2/getWalletInformation?address=$a")["result"]["seqno"].long!! })

    suspend fun tokenInfo(address: String): Asset? { val a = coin(address); return runCatching { api.run { Http.get("${Net.TON.rpc[0]}/jettons/$a") } }.onFailure { if (it is CancellationException) throw it }.getOrNull()?.get("metadata")?.let { m ->
        val sym = m["symbol"].str?.tidy()?.take(16)?.ifEmpty { null } ?: return null; Asset(Net.TON, a, sym, m["name"].str?.tidy()?.take(40) ?: sym, m["decimals"].long?.toInt()?.takeIf { it in 0..36 } ?: return null) } }

    /** Fees in TON hardly move, so they are not asked for. A token travels through two more contracts, takes some coins along for them and brings back what is left. */
    suspend fun fees(from: String, to: String, asset: Asset, memo: String?): List<Fee> = coroutineScope {
        val me = async { account(from) }; val him = account(to); if (him.memo == true && memo.isNullOrBlank()) throw WalletError.NoMemo()
        val first = if (me.await().active) 0L else 1_500_000L
        val (sum, most) = if (asset.isNative) 1_000_000L to 5_000_000L else 6_000_000L to GAS.toLong() + 5_000_000L
        listOf(Fee(Speed.NORMAL, BigInteger.valueOf(sum + first), BigInteger.valueOf(most + first), 10))
    }

    suspend fun send(from: String, to: String, asset: Asset, amount: BigInteger, all: Boolean, memo: String?, seed: ByteArray): String = coroutineScope {
        val target = TonAddress.parse(to) ?: throw WalletError.BadRecipient(); val me = TonAddress.parse(from)!!; val note = memo?.takeIf { it.isNotBlank() }
        val mine = async { account(from) }; val his = async { account(to) }
        val order = if (asset.isNative) Ton.Order(target, if (all) BigInteger.ZERO else amount, note?.let(Ton::comment), his.await().active, all)
            else { val pot = ask({ get -> get("/accounts/$from/jettons/${asset.address}")["wallet_address"]["address"].str!! }, { get -> get("/v3/jetton/wallets?owner_address=$from&jetton_address=${asset.address}&limit=1")["jetton_wallets"][0]["address"].str!! })
                Ton.Order(TonAddress.parse(pot) ?: throw IOException("bad answer"), GAS, Ton.jetton(target, me, amount, note), true) }
        if (his.await().memo == true && note == null) throw WalletError.NoMemo()
        val ready = mine.await().active; val s = Ton.sign(order, seed, if (ready) seqno(from) else 0, Clock.now() / 1000 + 300, !ready); push(s); s.hash
    }
    /** The number in the wallet's queue lets a payment through only once, so both services may be given the same one. */
    private suspend fun push(s: Ton.Signed) { val b = b64(s.boc); var refused: HttpError? = null; var unsure = false; var last: Exception = IOException()
        for (u in urls(Net.TON)) try { if ("tonapi" in u) Http.text("$u/blockchain/message", buildJsonObject { put("boc", b) }.toString()) else Http.post("$u/v2/sendBoc", buildJsonObject { put("boc", b) }).let { if (!it["ok"].bool) throw HttpError(500, it["error"].str.orEmpty()) }; return }
            catch (e: HttpError) { if (e.code == 429) last = e else refused = e }
            catch (e: java.net.UnknownHostException) { last = e } catch (e: java.net.ConnectException) { last = e }
            // It may have gone out, only the answer was lost. It is followed like a sent one: in five minutes it either is in the network or never will be.
            catch (e: IOException) { unsure = true; last = e }
        if (unsure) return; refused?.let { e -> throw WalletError.Rejected(runCatching { json.parseToJsonElement(e.body)["error"].str }.getOrNull() ?: e.body) }; throw last }

    suspend fun status(hash: String): Boolean? = try { ask({ get -> get("/events/$hash").let { e -> if (e["in_progress"].bool) null else e["actions"]!!.jsonArray.let { l -> l.isNotEmpty() && l.all { it["status"].str == "ok" } } } },
        { get -> get("/v3/traces?msg_hash=$hash&include_actions=true")["traces"]!!.jsonArray.firstOrNull()?.let { t -> if (t["is_incomplete"].bool) null else t["actions"].list.let { l -> l.isNotEmpty() && l.all { it["success"].bool } } } }) } catch (e: HttpError) { if (e.code == 404) null else throw e }

    /** [hash] is the number of the request that started it all: the same one the app knows its own payments by. */
    suspend fun history(a: String, known: (String) -> Asset?): List<Tx> = ask({ get -> get("/accounts/$a/events?limit=40&subject_only=true")["events"]!!.jsonArray.flatMap { e ->
        val hash = e["ext_msg_hash"].str ?: e["event_id"].str!!; val fee = (e["extra"].long ?: 0).let { if (it < 0) BigInteger.valueOf(-it) else null }; val scam = e["is_scam"].bool
        e["actions"].list.mapNotNull { x -> val t = x["type"].str!!; val v = x[t]; val fine = x["status"].str == "ok"; val state = if (e["in_progress"].bool) TxStatus.PENDING else if (fine) TxStatus.OK else TxStatus.FAILED
            when (t) {
                "TonTransfer" -> tx(a, hash, v["sender"]["address"].str, v["recipient"]["address"].str, Net.TON.native, v["amount"].str, v["comment"].str, e["timestamp"].long, state, fee, scam)
                "JettonTransfer" -> { val j = v["jetton"]; val id = coin(j["address"].str); val k = known(id)
                    tx(a, hash, v["sender"]["address"].str, v["recipient"]["address"].str, k ?: Asset(Net.TON, id, j["symbol"].str.orEmpty().tidy().take(16), j["name"].str.orEmpty().tidy().take(40), j["decimals"].long?.toInt() ?: 9), v["amount"].str, v["comment"].str, e["timestamp"].long, state, fee, scam || k == null) }
                else -> null
            } }.let(::joined) } },
        { get -> get("/v3/actions?account=$a&limit=40&sort=desc&action_type=ton_transfer&action_type=jetton_transfer")["actions"]!!.jsonArray.groupBy { it["trace_id"].str }.values.flatMap { l -> l.mapNotNull { x -> val v = x["details"]; val hash = (x["trace_external_hash_norm"].str ?: x["trace_id"].str!!).let { unb64(it).hex() }; val state = if (x["success"].bool) TxStatus.OK else TxStatus.FAILED
            when (x["type"].str) {
                "ton_transfer" -> tx(a, hash, v["source"].str, v["destination"].str, Net.TON.native, v["value"].str, v["comment"].str, x["end_utime"].long, state, null, false)
                "jetton_transfer" -> known(coin(v["asset"].str))?.let { k -> tx(a, hash, v["sender"].str, v["receiver"].str, k, v["amount"].str, v["comment"].str, x["end_utime"].long, state, null, false) }
                else -> null
            } }.let(::joined) } })

    private fun tx(a: String, hash: String, from: String?, to: String?, coin: Asset, sum: String?, words: String?, at: Long?, state: TxStatus, fee: BigInteger?, bad: Boolean): Tx? {
        val s = plain(from ?: return null); val r = plain(to ?: return null); val out = s == a; if (!out && r != a) return null; val v = sum!!.toBigInteger()
        // Crumbs with an advertisement in the comment are the usual spam here.
        val spam = bad || !out && coin.isNative && v < BigInteger.valueOf(10_000_000)
        return Tx(hash, Net.TON, if (out) TxKind.SEND else TxKind.RECEIVE, coin, v, if (out) r else s, at!! * 1000, state, fee.takeIf { out }, note = words?.tidy()?.take(PaymentLink.MEMO)?.takeIf { it.isNotEmpty() && !spam }, suspicious = spam)
    }
    /** One request may send the same coin several times over; the history has one line for it. */
    private fun joined(l: List<Tx>) = l.groupBy { it.id }.values.map { g -> if (g.size == 1) g[0] else g[0].copy(amount = g.fold(BigInteger.ZERO) { n, t -> n + t.amount }) }

    companion object { /** What goes along with a token to pay the contracts on its way. */ val GAS: BigInteger = BigInteger.valueOf(50_000_000) }
}

fun BigDecimal.trimmed(maxDecimals: Int): BigDecimal = setScale(minOf(scale(), maxDecimals).coerceAtLeast(0), RoundingMode.DOWN).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
