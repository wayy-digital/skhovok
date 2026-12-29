package ua.skhovok.wallet.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.math.BigInteger

/** Something a site wants. The user sees it on a sheet and answers. */
sealed class Ask(val origin: String) {
    val answer = CompletableDeferred<Boolean>()
    /** Set by the sheet when a transaction was sent, or to explain why it was not. */
    var hash: String? = null; var failure: Exception? = null
    /** Who asks and for which wallet. */
    var context: DappBridge.Context? = null
    class Message(origin: String, val text: String, val readable: Boolean) : Ask(origin)
    class Typed(origin: String, val data: TypedData, val pretty: String) : Ask(origin) {
        /** Signatures that let someone move tokens without any transaction on the user's side. */
        val spends get() = data.spends
    }
    class Send(origin: String, val action: EvmAction, val what: Abi.Call?, val token: Asset?, /** The token is on a checked list, so its name can be believed. */ val sure: Boolean = true) : Ask(origin)
}

class DappError(val code: Int, message: String) : Exception(message)

/** Answers a connected site's requests. Nothing that signs or moves money happens without an [Ask] approved by the user. */
class DappBridge(private val repo: Repo) {
    val asks = MutableStateFlow<Ask?>(null)
    private val one = Mutex(); private val queue = java.util.concurrent.atomic.AtomicInteger()
    private suspend fun ask(a: Ask, c: Context): Boolean {
        // A site cannot wear the person down with an endless row of requests.
        if (queue.incrementAndGet() > 3) { queue.decrementAndGet(); throw DappError(-32005, "Too many requests") }
        try { return one.withLock { a.context = c; asks.value = a; try { a.answer.await() } finally { asks.value = null } } } finally { queue.decrementAndGet() }
    }
    private fun refuse(): Nothing = throw DappError(4001, "User rejected the request")

    class Context(val origin: String, val wallet: Wallet, val net: Net, val peer: Peer? = null, val trust: Trust = Trust.UNKNOWN)

    /** Signs or sends after the user's approval. */
    suspend fun act(c: Context, method: String, p: List<JsonElement>): JsonElement {
        val origin = c.origin; val w = c.wallet; val net = c.net
        fun own(w: Wallet, a: String?) { if (!a.equals(w.addresses[Family.EVM], true)) throw DappError(4100, "Unknown account") }
        return when (method) {
            "personal_sign" -> {
                val swapped = p.getOrNull(0).str.equals(w.addresses[Family.EVM], true); own(w, p.getOrNull(if (swapped) 0 else 1).str)
                val raw = p.getOrNull(if (swapped) 1 else 0).str ?: throw DappError(-32602, "No message")
                val bytes = if (raw.startsWith("0x") && raw.length % 2 == 0 && (raw.length == 2 || raw.isHex())) raw.unhex() else raw.toByteArray()
                val text = String(bytes); val ok = text.toByteArray().contentEquals(bytes) && text.none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' } && !text.isSly()
                if (!w.canSign || !ask(Ask.Message(origin, if (ok) text else bytes.hex(true), ok), c)) refuse()
                JsonPrimitive(repo.withKeys(w) { EvmMessage.sign(it.key(Family.EVM), EvmMessage.personalHash(bytes)) })
            }
            "eth_signTypedData_v4", "eth_signTypedData_v3", "eth_signTypedData" -> {
                own(w, p.getOrNull(0).str); val raw = p.getOrNull(1).let { if (it is JsonObject) it.toString() else it.str } ?: throw DappError(-32602, "No data")
                val data = try { TypedData(raw).also { it.hash() } } catch (e: Exception) { throw DappError(-32602, "Bad typed data") }
                // An address that pays fees in dollars carries out bundles signed by its owner, and a site has no business handing him one.
                if (data.primaryType == "PackedUserOperation" || data.contract.equals(Payer.ENTRY, true)) throw DappError(4200, "Not supported")
                // A signature for another network than the one shown would mislead the user.
                if (data.chainId != null && data.chainId != net.chainId) throw DappError(4901, "Chain does not match the active one")
                if (!w.canSign || !ask(Ask.Typed(origin, data, pretty.encodeToString(JsonObject.serializer(), data.signed)), c)) refuse()
                // The sheet does not let such a signature through either; this is the lock behind the door.
                if (data.spends && repo.inSafe(w, net, raw) != null) refuse()
                JsonPrimitive(repo.withKeys(w) { EvmMessage.sign(it.key(Family.EVM), data.hash()) })
            }
            "eth_sendTransaction" -> {
                val t = p.firstOrNull(); own(w, t["from"].str)
                t["chainId"].str?.let { if (it.hexToBig().toLong() != net.chainId) throw DappError(4901, "Chain does not match the active one") }
                val to = t["to"].str?.let { Addresses.normalize(Family.EVM, it.lowercase()) } ?: throw DappError(-32602, "Contract creation is not supported")
                val value = t["value"].str?.let { v -> runCatching { v.hexToBig() }.getOrNull()?.takeIf { it.signum() >= 0 && it.bitLength() <= 256 } ?: throw DappError(-32602, "Bad value") } ?: BigInteger.ZERO; val data = (t["data"].str ?: t["input"].str)?.unhex() ?: ByteArray(0)
                // For the same reason: a call to one's own address would carry out whatever is inside.
                if (data.isNotEmpty() && to.equals(w.addresses[Family.EVM], true)) throw DappError(4200, "Not supported")
                val what = Abi.describe(data)
                // A permission through Permit2 names the token inside the call; for all others the token is the contract that is called.
                val coin = if (what is Abi.Call.Approve && what.token != null) what.token.takeIf { to.equals(PERMIT2, true) } else to.takeIf { what is Abi.Call.Transfer || what is Abi.Call.Approve }
                val token = coin?.let { runCatching { repo.tokens.of(net) }; repo.known(net)(it) ?: runCatching { repo.evm.tokenInfo(net, it) }.getOrNull() }
                val host = origin.removePrefix("https://")
                val act = when {
                    what is Abi.Call.Transfer && token != null -> EvmAction(w, EvmCall(net, to, value, data), TxKind.SEND, token, what.amount, note = host)
                    what is Abi.Call.Approve && token != null -> EvmAction(w, EvmCall(net, to, value, data), TxKind.APPROVE, token, what.amount, note = host)
                    else -> EvmAction(w, EvmCall(net, to, value, data), if (data.isEmpty()) TxKind.SEND else TxKind.CONTRACT, net.native, value, note = host)
                }
                val a = Ask.Send(origin, act, what, token, token != null && (token.id in Catalog.byId || repo.tokens.cached(net)?.any { it.asset.id == token.id } == true))
                if (!w.canSign || !ask(a, c)) refuse()
                JsonPrimitive(a.hash ?: throw DappError(-32000, a.failure?.message ?: "Not sent"))
            }
            else -> throw DappError(4200, "Method not supported: $method")
        }
    }

    private companion object { const val PERMIT2 = "0x000000000022D473030F116dDEE9F6B43aC78BA3"; val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " } }
}
