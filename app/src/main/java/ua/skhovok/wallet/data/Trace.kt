package ua.skhovok.wallet.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger

/**
 * History without an explorer. Nodes remember what an account held at any past block, so every movement can be found by
 * halving: wherever the balances or the number of sent transactions differ between two blocks, something happened in between.
 */
class Trace(private val evm: EvmChain) {
    /** @param upTo the last block looked at @param whole false when old states were not available */
    class Found(val list: List<Tx>, val upTo: Long, val whole: Boolean)
    private class Gap(val lo: Long, val before: String, val hi: Long, val after: String)

    private val turn = AtomicInteger()
    /** Free nodes count requests per second. */
    private val pace = Throttle(110, 1)

    /** Calls several methods at once, up to ten in one request: free nodes accept no more. */
    private suspend fun ask(net: Net, calls: List<Pair<String, JsonArray>>, nodes: List<String> = NODES[net] ?: net.rpc): List<JsonElement> = coroutineScope {
        val gate = Semaphore(3); calls.chunked(10).map { c -> async { gate.withPermit { some(nodes, c) } } }.awaitAll().flatten()
    }
    private suspend fun some(nodes: List<String>, calls: List<Pair<String, JsonArray>>): List<JsonElement> {
        val out = arrayOfNulls<JsonElement>(calls.size); val start = turn.getAndIncrement(); var last = "no node"
        for (n in 0 until maxOf(6, 3 * nodes.size)) {
            val open = out.indices.filter { out[it] == null }; if (open.isEmpty()) break
            if (n >= nodes.size) delay(700L * (n / nodes.size))
            try {
                val body = open.map { i -> buildJsonObject { put("jsonrpc", "2.0"); put("id", i); put("method", calls[i].first); put("params", calls[i].second) } }
                val r = pace.run { Http.post(nodes[(start + n) % nodes.size], if (body.size == 1) body[0] else JsonArray(body)) }
                for (x in (r as? JsonArray) ?: listOf(r)) { val i = x["id"].long?.toInt(); val v = x["result"]
                    if (i != null && i in out.indices && v != null && v !is JsonNull) out[i] = v else x["error"]["message"].str?.let { last = it } }
            } catch (e: IOException) { last = e.message.orEmpty() } catch (e: kotlinx.serialization.SerializationException) { last = "bad answer" }
        }
        if (out.any { it == null }) throw IOException(last)
        return out.map { it!! }
    }

    private fun Long.hx() = "0x" + toString(16)

    /** Everything that moved [owner]'s coin or [tokens] after block [from], newest first, at most [LIMIT] blocks with changes. */
    suspend fun history(net: Net, owner: String, tokens: List<Asset>, from: Long, known: (String) -> Asset?): Found {
        // stETH grows by itself every day, which would look like a movement.
        val watched = listOf(net.native) + tokens.filter { it.address != null && it.symbol != "stETH" }
        val data = Abi.aggregate3(watched.map { a -> if (a.isNative) EvmChain.MULTICALL to Abi.ethBalance(owner) else a.address!! to Abi.balanceOf(owner) }).hex(true)
        suspend fun states(blocks: List<Long>): Map<Long, String> {
            val r = ask(net, blocks.flatMap { b -> listOf("eth_call" to params(buildJsonObject { put("to", EvmChain.MULTICALL); put("data", data) }, b.hx()), "eth_getTransactionCount" to params(owner, b.hx())) })
            return blocks.withIndex().associate { (i, b) ->
                val v = r[2 * i].str!!.let { if (it.length > 2) Abi.decodeAggregate3(it.unhex()).map(Abi::uint) else watched.map { BigInteger.ZERO } }
                b to (v + r[2 * i + 1].str!!.hexToBig()).joinToString(",")
            }
        }
        val last = evm.rpc(net, "eth_blockNumber").str!!.hexToBig().toLong() - 3; var whole = true
        val nothing = (watched.map { BigInteger.ZERO } + BigInteger.ZERO).joinToString(","); val floor = START[net] ?: 0
        // Before the network's first readable block the account counts as empty.
        val lo = from.takeIf { it > floor } ?: floor; if (lo >= last) return Found(emptyList(), lo, true)
        val ends = states(listOf(last, lo).filter { it > 0 }); val now = ends.getValue(last); val first = ends[lo] ?: nothing
        if (first == now) return Found(emptyList(), last, true)
        var gaps = listOf(Gap(lo, first, last, now))
        val until = System.currentTimeMillis() + 40_000; var failed = false
        // The newest gaps go first, so that when a node gives up, what is missing is the oldest part.
        while (true) {
            val open = gaps.filter { it.hi - it.lo > 1 }.take(6).toSet(); if (open.isEmpty() || gaps.indexOfFirst { it in open } >= LIMIT) break
            val mid = if (System.currentTimeMillis() > until) null else try { states(open.map { (it.lo + it.hi) / 2 }) } catch (e: IOException) { null }
            if (mid == null) { failed = true; break }
            gaps = gaps.flatMap { g -> if (g !in open) return@flatMap listOf(g); val m = (g.lo + g.hi) / 2; val s = mid.getValue(m)
                listOf(Gap(m, s, g.hi, g.after), Gap(g.lo, g.before, m, s)).filter { it.before != it.after } }
        }
        gaps = gaps.filter { it.hi - it.lo <= 1 }.take(LIMIT); if (failed) { whole = false; if (gaps.isEmpty()) throw IOException("the nodes are busy") }
        val list = coroutineScope { val gate = Semaphore(3); gaps.map { g -> async { gate.withPermit { try { read(net, owner, g, known) } catch (e: IOException) { whole = false; emptyList() } } } }.awaitAll().flatten() }
        return Found(list, last, whole)
    }

    /** What exactly happened to [owner] in the block after [g]'s start. */
    private suspend fun read(net: Net, owner: String, g: Gap, known: (String) -> Asset?): List<Tx> {
        val me = owner.lowercase(); val topic = "0x" + "0".repeat(24) + me.removePrefix("0x"); val b = g.hi.hx()
        fun logs(vararg t: JsonElement) = "eth_getLogs" to params(buildJsonObject { put("fromBlock", b); put("toBlock", b); put("topics", JsonArray(t.toList())) })
        val any = net.rpc + NODES[net].orEmpty()
        val r = ask(net, listOf("eth_getBlockByNumber" to params(b, true), logs(JsonPrimitive(TRANSFER), JsonPrimitive(topic)), logs(JsonPrimitive(TRANSFER), JsonNull, JsonPrimitive(topic))), any)
        val time = r[0]["timestamp"].str!!.hexToBig().toLong() * 1000; val out = ArrayList<Tx>(); val coin = net.native
        fun native(s: String) = s.substringBefore(',').toBigInteger()
        var rest = native(g.after) - native(g.before); val txs = r[0]["transactions"].list
        val sent = txs.filter { it["from"].str.equals(me, true) }
        for (t in sent) {
            val c = ask(net, listOf("eth_getTransactionReceipt" to params(t["hash"].str)), any).first(); val ok = c["status"].str == "0x1"; val value = t["value"].str!!.hexToBig()
            val fee = (c["gasUsed"].str ?: "0x0").hexToBig() * (c["effectiveGasPrice"].str ?: "0x0").hexToBig() + (c["l1Fee"].str ?: "0x0").hexToBig()
            if (ok) rest += value; rest += fee
            evm.describe(net, owner, t["hash"].str!!, t["to"].str.orEmpty(), value, t["input"].str.orEmpty(), time, if (ok) TxStatus.OK else TxStatus.FAILED, fee)?.let { out += it }
        }
        for (t in txs) if (t["to"].str.equals(me, true) && !t["from"].str.equals(me, true)) { val v = t["value"].str!!.hexToBig(); if (v.signum() == 0 || v > rest) continue
            rest -= v; out += Tx(t["hash"].str!!, net, TxKind.RECEIVE, coin, v, Addresses.checksum(t["from"].str!!.unhex()), time, TxStatus.OK) }
        // Coins paid out by a contract leave no entry of their own; after an own call they are that call's result.
        if (rest.signum() > 0 && sent.size == 1) out += Tx(sent[0]["hash"].str!!, net, TxKind.RECEIVE, coin, rest, Addresses.checksum((sent[0]["to"].str ?: owner).unhex()), time, TxStatus.OK)
        for (l in (r[1].list + r[2].list).distinctBy { it["logIndex"].str }) {
            val t = l["topics"].list; val v = l["data"].str?.takeIf { it.length > 2 }?.hexToBig(); val a = l["address"].str; if (t.size != 3 || v == null || a == null) continue
            val mine = t[1].str.equals(topic, true); val k = known(a)
            val asset = k ?: runCatching { evm.tokenInfo(net, Addresses.checksum(a.unhex())) }.getOrNull() ?: continue
            out += Tx(l["transactionHash"].str!!, net, if (mine) TxKind.SEND else TxKind.RECEIVE, asset, v, Addresses.checksum(t[if (mine) 2 else 1].str!!.takeLast(40).unhex()), time, TxStatus.OK, suspicious = k == null || v.signum() == 0)
        }
        return out
    }

    companion object {
        private const val LIMIT = 24
        /** Free nodes that keep old states. */
        private fun blast(n: String) = "https://$n.public.blastapi.io"
        private val NODES = mapOf(
            Net.BASE to listOf("https://mainnet.base.org", "https://base-public.nodies.app", blast("base-mainnet")),
            Net.OPTIMISM to listOf("https://mainnet.optimism.io", "https://optimism-public.nodies.app", blast("optimism-mainnet")),
            Net.ARBITRUM to listOf(blast("arbitrum-one"), "https://arbitrum-one-public.nodies.app"),
            Net.POLYGON to listOf("https://rpc-mainnet.matic.quiknode.pro", blast("polygon-mainnet")),
            Net.BNB to listOf(blast("bsc-mainnet")),
            Net.ETHEREUM to listOf("https://ethereum-public.nodies.app", blast("eth-mainnet")),
            Net.AVALANCHE to listOf("https://api.avax.network/ext/bc/C/rpc"),
        )
        /** Arbitrum's present form starts here; nothing can be asked about earlier blocks. */
        private val START = mapOf(Net.ARBITRUM to 22_207_820L)

        /** A payment out and a payment in under one transaction are an exchange, shown as one entry. */
        fun join(l: List<Tx>): List<Tx> = l.groupBy { it.hash.lowercase() }.values.flatMap { g ->
            val got = g.filter { it.kind == TxKind.RECEIVE && !it.suspicious && it.amount.signum() > 0 }; val gave = g.filter { (it.kind == TxKind.SEND || it.kind == TxKind.CONTRACT) && !it.suspicious && it.amount.signum() > 0 && it.status == TxStatus.OK }
            val own = g.firstOrNull { it.fee != null }
            if (got.size != 1 || gave.size != 1 || own == null || got[0].asset.id == gave[0].asset.id) g
            else listOf(gave[0].copy(kind = TxKind.SWAP, other = own.other, fee = own.fee, toAsset = got[0].asset, toAmount = got[0].amount)) + g.filter { it !== got[0] && it !== gave[0] && it.amount.signum() > 0 }
        }
    }
}
