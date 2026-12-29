package ua.skhovok.wallet.data

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import ua.skhovok.wallet.core.*
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@Serializable data class Peer(val name: String, val url: String, val icon: String? = null) {
    val host: String get() = url.substringAfter("://").substringBefore('/').substringBefore('?')
}
/** What WalletConnect's Verify service says about the site behind a request. */
@Serializable enum class Trust { VERIFIED, UNKNOWN, MISMATCH, SCAM }

@Serializable
data class WcSession(
    val topic: String, val key: String, val self: String, val peer: Peer, val walletId: String, val chains: List<Long>,
    /** Unix time in seconds. */ val expiry: Long, val since: Long, val trust: Trust = Trust.UNKNOWN,
)

/** A site asks to connect. The answer is the chosen wallet, or null for a refusal. */
class Proposal(val id: Long, val peer: Peer, val trust: Trust, val nets: List<Net>, val problem: Boolean) { val answer = CompletableDeferred<Wallet?>() }

enum class Pairing { WAITING, EXPIRED, OLD, OFFLINE, REFUSED, CLOSED }

/** Connection to WalletConnect's relay: a JSON-RPC socket that passes sealed messages between a site and the wallet. */
class Relay(private val projectId: String, private val seed: ByteArray, private val scope: CoroutineScope, private val host: String, private val onOpen: suspend () -> Unit, private val onMessage: suspend (topic: String, message: String, attestation: String?) -> Unit) {
    private val client = Http.client.newBuilder().pingInterval(25, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
    private val socket = MutableStateFlow<WebSocket?>(null); private val waiting = ConcurrentHashMap<Long, CompletableDeferred<JsonElement>>(); private val counter = AtomicLong(System.currentTimeMillis() * 1_000_000)
    private var loop: Job? = null
    val online: Flow<Boolean> = socket.map { it != null }
    /** Set when the relay turns the app away, which waiting will not fix. */
    val refused = MutableStateFlow(false)

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            var pause = 1000L
            while (isActive) { val began = System.currentTimeMillis(); runCatching { session() }.onFailure { if (it is CancellationException) throw it }; if (System.currentTimeMillis() - began > 30_000) pause = 1000; delay(pause); pause = (pause * 2).coerceAtMost(30_000) }
        }
    }
    fun stop() { loop?.cancel(); loop = null }
    val running get() = loop?.isActive == true

    private suspend fun session() = coroutineScope {
        val closed = CompletableDeferred<Unit>(); val inbox = Channel<JsonElement>(Channel.UNLIMITED)
        val token = WcCrypto.relayToken(seed, "wss://$host", System.currentTimeMillis() / 1000)
        val ws = client.newWebSocket(Request.Builder().url("wss://$host/?auth=$token&projectId=$projectId&ua=wc-2/skhovok-1.1").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { refused.value = false; socket.value = webSocket }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val j = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return
                if (j["method"] != null) inbox.trySend(j) else j["id"].long?.let { id -> waiting.remove(id)?.let { w -> if (j["error"] != null) w.completeExceptionally(RpcError(j["error"]["message"].str ?: "relay")) else w.complete(j["result"] ?: JsonNull) } }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { if (code == 3000 || code == 4001) refused.value = true; webSocket.close(1000, null); closed.complete(Unit) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.complete(Unit) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (response?.code in setOf(401, 403)) refused.value = true; closed.complete(Unit) }
        })
        try {
            val hello = launch { socket.filterNotNull().first(); onOpen() }
            val reader = launch { for (j in inbox) {
                val data = j["params"]["data"]
                if (j["method"].str == "irn_subscription") { ws.send(buildJsonObject { put("id", j["id"]!!); put("jsonrpc", "2.0"); put("result", true) }.toString()); runCatching { onMessage(data["topic"].str!!, data["message"].str!!, data["attestation"].str) }.onFailure { if (it is CancellationException) throw it } }
            } }
            closed.await(); hello.cancel(); reader.cancel()
        } finally { socket.value = null; ws.cancel(); val lost = IOException("closed"); waiting.keys.toList().forEach { waiting.remove(it)?.completeExceptionally(lost) } }
    }

    suspend fun rpc(method: String, params: JsonObject): JsonElement {
        repeat(3) { n ->
            try {
                return withTimeout(20_000) {
                    val ws = socket.filterNotNull().first(); val id = counter.incrementAndGet(); val w = CompletableDeferred<JsonElement>(); waiting[id] = w
                    if (!ws.send(buildJsonObject { put("id", id); put("jsonrpc", "2.0"); put("method", method); put("params", params) }.toString())) { waiting.remove(id); throw IOException("closed") }
                    w.await()
                }
            } catch (e: TimeoutCancellationException) { throw IOException("timeout") } catch (e: RpcError) { throw e } catch (e: IOException) { if (n == 2) throw e }
        }
        throw IOException("closed")
    }
}

/**
 * The wallet's side of WalletConnect v2 (Sign API), for Ethereum and compatible networks.
 *
 * Sites get an address and may only ask; every signature and payment goes through an [Ask] sheet.
 * Session keys are kept on disk sealed with the phone's hardware key.
 */
class WalletConnect(private val repo: Repo, private val file: File, private val keys: DeviceKeys, projectId: String, private val now: () -> Long = System::currentTimeMillis) {
    @Serializable private data class Link(val key: String, val until: Long)
    @Serializable private data class Disk(val seed: String = WcCrypto.random(32).hex(), val sessions: List<WcSession> = emptyList(), val links: Map<String, Link> = emptyMap(), val seen: List<Long> = emptyList())

    private val work = CoroutineScope(repo.scope.coroutineContext + Dispatchers.Default.limitedParallelism(1))
    private val disk = MutableStateFlow(runCatching { json.decodeFromString<Disk>(String(Aes.open(keys.main(), unb64(file.readText()), "wc"))) }.getOrElse { Disk() })
    private val relay = Relay(projectId, disk.value.seed.unhex(), work, "relay.walletconnect.org", ::subscribeAll, ::receive)
    private val replies = ConcurrentHashMap<Long, CompletableDeferred<JsonElement>>()
    private val bridge = DappBridge(repo)

    val sessions: StateFlow<List<WcSession>> = disk.map { it.sessions }.stateIn(work, SharingStarted.Eagerly, disk.value.sessions)
    val asks: StateFlow<Ask?> = bridge.asks
    private val _proposal = MutableStateFlow<Proposal?>(null); val proposal: StateFlow<Proposal?> = _proposal
    private val _pairing = MutableStateFlow<Pairing?>(null); val pairing: StateFlow<Pairing?> = _pairing
    /** One event after each answer given to a site, so that the phone can return to the browser it came from. */
    private val _answered = MutableSharedFlow<Unit>(extraBufferCapacity = 4); val answered: SharedFlow<Unit> = _answered
    /** Called when a request arrives, with the site's name: used for a notice while the app is in the background. */
    var onRequest: (String) -> Unit = {}
    val online: Flow<Boolean> = relay.online

    private fun edit(f: (Disk) -> Disk) { disk.update(f); runCatching { writeAtomic(file, b64(Aes.seal(keys.main(), json.encodeToString(disk.value).toByteArray(), "wc"))) } }

    // ------------------------------------------------------------ life cycle

    private var visible = false; private var rest: Job? = null
    fun foreground(on: Boolean) {
        visible = on; rest?.cancel()
        // A few extra minutes let a site on a computer reach the wallet right after the phone is put down.
        if (on) wake() else rest = work.launch { delay(180_000); relay.stop() }
    }
    internal fun stopNow() { rest?.cancel(); relay.stop() }
    private fun wake() {
        val t = now() / 1000
        if (disk.value.sessions.any { it.expiry <= t } || disk.value.links.any { it.value.until <= t }) edit { d -> d.copy(sessions = d.sessions.filter { it.expiry > t }, links = d.links.filter { it.value.until > t }) }
        if (disk.value.sessions.isNotEmpty() || disk.value.links.isNotEmpty()) relay.start()
    }
    private suspend fun subscribeAll() {
        val topics = disk.value.sessions.map { it.topic } + disk.value.links.keys
        if (topics.isNotEmpty()) relay.rpc("irn_batchSubscribe", buildJsonObject { putJsonArray("topics") { topics.forEach { add(it) } } })
        // Sessions last a week; the wallet renews those that are used.
        val t = now() / 1000
        for (s in disk.value.sessions) if (s.expiry - t < 5 * 86_400) runCatching { val e = t + WEEK; request(s.topic, s.key, "wc_sessionExtend", buildJsonObject { put("expiry", e) }, 86_400, 1106); edit { d -> d.copy(sessions = d.sessions.map { if (it.topic == s.topic) it.copy(expiry = e) else it }) } }
    }

    // ------------------------------------------------------------ messages

    private val ids = AtomicLong(System.currentTimeMillis() * 1000)
    private suspend fun publish(topic: String, key: String, body: JsonObject, ttl: Int, tag: Int) {
        relay.rpc("irn_publish", buildJsonObject { put("topic", topic); put("message", WcCrypto.seal(key.unhex(), body.toString())); put("ttl", ttl); put("prompt", false); put("tag", tag) })
    }
    /** Sends a request and gives back a handle on its answer. */
    private suspend fun request(topic: String, key: String, method: String, params: JsonObject, ttl: Int, tag: Int): CompletableDeferred<JsonElement> {
        val id = ids.incrementAndGet(); val w = CompletableDeferred<JsonElement>(); replies[id] = w
        publish(topic, key, buildJsonObject { put("id", id); put("jsonrpc", "2.0"); put("method", method); put("params", params) }, ttl, tag); return w
    }
    private suspend fun reply(topic: String, key: String, id: Long, result: JsonElement, tag: Int, ttl: Int = 300) = publish(topic, key, buildJsonObject { put("id", id); put("jsonrpc", "2.0"); put("result", result) }, ttl, tag)
    private suspend fun refuse(topic: String, key: String, id: Long, code: Int, text: String, tag: Int) = publish(topic, key, buildJsonObject { put("id", id); put("jsonrpc", "2.0"); putJsonObject("error") { put("code", code); put("message", text) } }, 300, tag)

    private suspend fun receive(topic: String, message: String, attestation: String?) {
        val session = disk.value.sessions.firstOrNull { it.topic == topic }; val key = session?.key ?: disk.value.links[topic]?.key ?: return
        val j = json.parseToJsonElement(WcCrypto.open(key.unhex(), message)); val id = j["id"].long ?: return; val method = j["method"].str
        if (method == null) { replies.remove(id)?.let { w -> val e = j["error"]; if (e != null && e !is JsonNull) w.completeExceptionally(RpcError(e["message"].str ?: "error")) else w.complete(j["result"] ?: JsonNull) }; return }
        // The relay repeats messages after a reconnect.
        if (id in disk.value.seen) return
        if (method != "wc_sessionAuthenticate") edit { it.copy(seen = (it.seen + id).takeLast(200)) }
        val p = j["params"]; val yes = JsonPrimitive(true)
        if (session == null) when (method) {
            "wc_sessionPropose" -> work.launch { runCatching { propose(topic, key, id, p, message, attestation) }.onFailure { _proposal.value = null; if (it is CancellationException) throw it; _pairing.value = Pairing.OFFLINE } }
            "wc_pairingPing" -> reply(topic, key, id, yes, 1003, 30)
            "wc_pairingDelete" -> { reply(topic, key, id, yes, 1001, 86_400); unlink(topic) }
            // One-click sign-in is optional: such sites send an ordinary proposal alongside, and that one is answered.
            else -> Unit
        } else when (method) {
            "wc_sessionRequest" -> work.launch { runCatching { serve(session, id, p, message, attestation) }.onFailure { if (it is CancellationException) throw it } }
            "wc_sessionPing" -> reply(topic, key, id, yes, 1115, 30)
            "wc_sessionEvent" -> reply(topic, key, id, yes, 1111)
            "wc_sessionDelete" -> { runCatching { reply(topic, key, id, yes, 1113, 86_400) }; forget(session) }
            else -> Unit
        }
    }

    // ------------------------------------------------------------ connecting

    private var watch: Job? = null
    fun pair(uri: String) {
        // Sites that are connected already keep working: money may lie there.
        if (repo.store.now.closed(Part.SITES) != null) { _pairing.value = Pairing.CLOSED; return }
        val m = Regex("^wc:([0-9a-f]{64})@(\\d+)\\??(.*)$").find(uri.trim())
        if (m == null) { _pairing.value = if (uri.contains("@1")) Pairing.OLD else Pairing.EXPIRED; return }
        val (topic, version, query) = m.destructured; val q = query.split('&').mapNotNull { it.split('=').takeIf { x -> x.size == 2 }?.let { x -> x[0] to x[1] } }.toMap()
        if (version != "2") { _pairing.value = Pairing.OLD; return }
        val key = q["symKey"]?.takeIf { it.length == 64 && it.isHex() } ?: return // a link without a key only brings the wallet to the front
        val t = now() / 1000; val until = q["expiryTimestamp"]?.toLongOrNull() ?: (t + 300)
        if (until <= t) { _pairing.value = Pairing.EXPIRED; return }
        _pairing.value = Pairing.WAITING; edit { d -> d.copy(links = d.links.filter { it.value.until > t } + (topic to Link(key, until))) }; relay.start()
        watch?.cancel(); watch = work.launch {
            val ok = runCatching { relay.rpc("irn_subscribe", buildJsonObject { put("topic", topic) }) }.isSuccess
            if (!ok) { unlink(topic); _pairing.value = if (relay.refused.value) Pairing.REFUSED else Pairing.OFFLINE; return@launch }
            delay(30_000); if (_pairing.value == Pairing.WAITING) { unlink(topic); _pairing.value = Pairing.EXPIRED }
        }
    }
    fun closePairing() { watch?.cancel(); _pairing.value = null }
    private suspend fun unlink(topic: String) { edit { it.copy(links = it.links - topic) }; settleDown() }
    private fun settleDown() { if (disk.value.sessions.isEmpty() && disk.value.links.isEmpty()) work.launch { delay(5000); if (disk.value.sessions.isEmpty() && disk.value.links.isEmpty()) relay.stop() } }

    private fun peer(m: JsonElement?) = Peer(m["name"].str.orEmpty().tidy().take(60), m["url"].str.orEmpty().tidy().take(200), m["icons"].list.firstNotNullOfOrNull { i -> i.str?.takeIf { it.startsWith("https://") } })

    private class Wish(val chains: Set<String>, val methods: Set<String>, val events: Set<String>)
    private fun wishes(j: JsonElement?): Map<String, Wish> = (j as? JsonObject).orEmpty().entries.groupBy { it.key.substringBefore(':') }.mapValues { (_, l) ->
        fun all(k: String) = l.flatMap { it.value[k].list.mapNotNull { x -> x.str } }.toSet()
        Wish(l.filter { ':' in it.key }.map { it.key }.toSet() + all("chains"), all("methods"), all("events"))
    }

    private suspend fun propose(link: String, linkKey: String, id: Long, p: JsonElement?, message: String, attestation: String?) {
        watch?.cancel()
        val must = wishes(p["requiredNamespaces"]); val may = wishes(p["optionalNamespaces"]); val site = peer(p["proposer"]["metadata"]); val trust = verify(site, message, attestation)
        val mine = repo.store.now.nets.filter { it.family == Family.EVM }; fun net(c: String) = c.removePrefix("eip155:").toLongOrNull()?.let { Net.byChainId(it) }?.takeIf { it in mine }
        val need = must["eip155"]?.chains.orEmpty(); val problem = must.keys.any { it != "eip155" } || need.any { net(it) == null } || (must["eip155"] == null && may["eip155"] == null)
        val asked = need + may["eip155"]?.chains.orEmpty(); val nets = asked.mapNotNull(::net).distinct().sortedBy { it.ordinal }
        val pr = Proposal(id, site, trust, nets, problem || nets.isEmpty()); _pairing.value = null; _proposal.value?.answer?.complete(null); _proposal.value = pr; if (!visible) onRequest(site.name)
        val until = (p["expiryTimestamp"].long ?: (now() / 1000 + 300)) * 1000 - now()
        val w = withTimeoutOrNull(until.coerceIn(1000, 300_000)) { pr.answer.await() }
        if (w == null || pr.problem) { _proposal.value = null; refuse(link, linkKey, id, if (pr.problem) 5100 else 5000, if (pr.problem) "Unsupported chains" else "User rejected", 1120); unlink(link); _answered.emit(Unit); return }

        val secret = WcCrypto.random(32); val self = WcCrypto.publicKey(secret).hex(); val key = WcCrypto.sharedKey(secret, p["proposer"]["publicKey"].str!!.unhex()); secret.fill(0)
        val topic = WcCrypto.topic(key); val expiry = now() / 1000 + WEEK; val me = w.addresses.getValue(Family.EVM); val relayInfo = buildJsonObject { put("protocol", "irn") }
        val s = WcSession(topic, key.hex(), self, site, w.id, nets.map { it.chainId }, expiry, now(), trust)
        try {
            edit { it.copy(sessions = it.sessions + s) }
            relay.rpc("irn_subscribe", buildJsonObject { put("topic", topic) })
            reply(link, linkKey, id, buildJsonObject { put("relay", relayInfo); put("responderPublicKey", self) }, 1101)
            val done = request(topic, s.key, "wc_sessionSettle", buildJsonObject {
                put("relay", relayInfo); put("expiry", expiry)
                putJsonObject("controller") { put("publicKey", self); putJsonObject("metadata") { put("name", "Skhovok"); put("description", "Self-custody wallet"); put("url", ua.skhovok.wallet.BuildConfig.SITE); putJsonArray("icons") {}; putJsonObject("redirect") { put("native", "skhovok://") } } }
                putJsonObject("namespaces") { putJsonObject("eip155") {
                    putJsonArray("chains") { nets.forEach { add("eip155:${it.chainId}") } }; putJsonArray("accounts") { nets.forEach { add("eip155:${it.chainId}:$me") } }
                    // A method the site insists on is listed even if unsupported: the call itself is then refused, instead of the whole connection.
                    putJsonArray("methods") { (METHODS + must["eip155"]?.methods.orEmpty()).distinct().forEach { add(it) } }; putJsonArray("events") { (EVENTS + must["eip155"]?.events.orEmpty()).distinct().forEach { add(it) } }
                } }
            }, 300, 1102)
            withTimeout(20_000) { done.await() }
        } catch (e: Exception) {
            _proposal.value = null; edit { d -> d.copy(sessions = d.sessions.filter { it.topic != topic }) }
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            _pairing.value = Pairing.OFFLINE; return
        }
        _proposal.value = null; unlink(link); _answered.emit(Unit)
    }

    // ------------------------------------------------------------ serving requests

    private suspend fun serve(s: WcSession, id: Long, p: JsonElement?, message: String, attestation: String?) {
        val rq = p["request"]; val method = rq["method"].str.orEmpty(); val args = rq["params"].list; val chain = p["chainId"].str?.removePrefix("eip155:")?.toLongOrNull()
        val until = rq["expiryTimestamp"].long?.let { it * 1000 - now() }; if (until != null && until <= 0) return
        val w = repo.store.now.wallets.firstOrNull { it.id == s.walletId }; val net = chain?.takeIf { it in s.chains }?.let { Net.byChainId(it) }?.takeIf { it in repo.store.now.nets }
        val out = try {
            if (w == null) throw DappError(4100, "Wallet removed"); if (net == null) throw DappError(4901, "Chain not connected")
            if (method == "wallet_switchEthereumChain" || method == "wallet_addEthereumChain") {
                val to = args.firstOrNull()["chainId"].str?.hexToBig()?.toLong(); if (to == null || to !in s.chains) throw DappError(4902, "Unrecognized chain")
                request(s.topic, s.key, "wc_sessionEvent", buildJsonObject { putJsonObject("event") { put("name", "chainChanged"); put("data", to) }; put("chainId", "eip155:$to") }, 300, 1110); JsonNull
            } else {
                val trust = verify(s.peer, message, attestation).let { if (it == Trust.UNKNOWN) s.trust else it }
                if (!visible && method in METHODS) onRequest(s.peer.name)
                withTimeoutOrNull((until ?: 300_000).coerceAtMost(600_000)) { bridge.act(DappBridge.Context("https://" + s.peer.host, w, net, s.peer, trust), method, args) } ?: throw DappError(8000, "Request expired")
            }
        } catch (e: DappError) { refuse(s.topic, s.key, id, e.code, e.message.orEmpty(), 1109); _answered.emit(Unit); return }
            catch (e: CancellationException) { throw e } catch (e: Exception) { refuse(s.topic, s.key, id, -32603, "Internal error", 1109); return }
        reply(s.topic, s.key, id, out, 1109); _answered.emit(Unit)
    }

    private fun forget(s: WcSession) { edit { d -> d.copy(sessions = d.sessions.filter { it.topic != s.topic }) }; settleDown() }
    fun disconnect(s: WcSession) {
        // The site is told if the relay can be reached; the phone forgets the session either way.
        forget(s); relay.start(); work.launch { runCatching { publish(s.topic, s.key, buildJsonObject { put("id", ids.incrementAndGet()); put("jsonrpc", "2.0"); put("method", "wc_sessionDelete"); putJsonObject("params") { put("code", 6000); put("message", "User disconnected") } }, 86_400, 1112) }; settleDown() }
    }
    fun dropWallet(id: String?) = disk.value.sessions.filter { id == null || it.walletId == id }.forEach(::disconnect)

    // ------------------------------------------------------------ who is asking

    private var verifyKey: Pair<String, String>? = null
    /**
     * A site calls itself whatever it likes, so its name proves nothing. The Verify service signs the web address the
     * request really came from, and that is compared with the address the site claims.
     */
    private suspend fun verify(site: Peer, message: String, attestation: String?): Trust {
        if (attestation.isNullOrEmpty()) return Trust.UNKNOWN
        suspend fun check(fresh: Boolean): JsonObject? {
            if (fresh || verifyKey == null) verifyKey = runCatching { withTimeout(6000) { Http.get("https://verify.walletconnect.org/v3/public-key")["publicKey"].let { it["x"].str!! to it["y"].str!! } } }.getOrNull()
            return verifyKey?.let { WcCrypto.verifyEs256(attestation, it.first, it.second) }
        }
        return judge(site, check(false) ?: check(true), sha256(message.toByteArray()).hex(), now() / 1000)
    }

    companion object {
        private const val WEEK = 7 * 86_400L
        val METHODS = listOf("eth_sendTransaction", "personal_sign", "eth_signTypedData_v4", "eth_signTypedData", "wallet_switchEthereumChain")
        val EVENTS = listOf("chainChanged", "accountsChanged")

        fun judge(site: Peer, proof: JsonObject?, messageHash: String, nowSeconds: Long): Trust = when {
            proof == null || proof["id"].str != messageHash || (proof["exp"].long ?: 0) < nowSeconds -> Trust.UNKNOWN
            proof["isScam"].bool -> Trust.SCAM
            !proof["isVerified"].bool -> Trust.UNKNOWN
            Peer("", proof["origin"].str.orEmpty()).host.equals(site.host, true) -> Trust.VERIFIED
            else -> Trust.MISMATCH
        }

        /** Finds a pairing link in what was scanned, pasted or opened: "wc:…" itself or "skhovok://wc?uri=…". */
        fun link(raw: String): String? {
            val t = raw.trim()
            if (t.startsWith("wc:")) return t
            if (!t.startsWith("skhovok:")) return null
            return t.substringAfter("uri=", "").substringBefore('&').takeIf { it.isNotEmpty() }?.let { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }?.takeIf { it.startsWith("wc:") } ?: ""
        }
    }
}
