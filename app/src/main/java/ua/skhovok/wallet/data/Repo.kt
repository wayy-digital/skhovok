package ua.skhovok.wallet.data

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ua.skhovok.wallet.core.*
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.util.UUID

data class SendInput(val wallet: Wallet, val asset: Asset, val to: String, val amount: BigInteger, val max: Boolean = false, /** The network's fee comes out of the sum instead of on top of it. */ val inside: Boolean = false, val nft: Nft? = null, /** The coins leave for an exchange: what comes back and how much of it. */ val swap: Pair<Asset, BigInteger>? = null, /** Words for the recipient, on TON. */ val memo: String? = null)

/** A contract action waiting for the user's approval: exchange, deposit, dApp request, speed-up. */
data class EvmAction(
    val wallet: Wallet, val call: EvmCall, val kind: TxKind, val asset: Asset, val amount: BigInteger,
    val toAsset: Asset? = null, val toAmount: BigInteger? = null, val note: String? = null, val approve: BigInteger? = null, val nonce: Long? = null, val promise: Promise? = null,
    /** The collectible that is being bought, "contract:number", or "*" for one whose number is not known yet. Without it nothing is signed. */ val piece: String? = null,
)

class Repo(dir: File, val store: Store, val vault: Vault, val scope: CoroutineScope, wcFile: File, keys: DeviceKeys) {
    private val urls: (Net) -> List<String> = { n -> listOfNotNull(store.now.settings.customRpc[n]) + n.rpc }
    val evm = EvmChain(urls); val btc = BtcChain(urls); val sol = SolChain(urls); val tron = TronChain(urls); val ton = TonChain(urls)
    private val ltc = BtcChain(urls, Net.LITECOIN); private val doge = BtcChain(urls, Net.DOGECOIN)
    private fun coins(n: Net) = when (n) { Net.LITECOIN -> ltc; Net.DOGECOIN -> doge; else -> btc }
    val market = MarketApi(dir); val pictures = Pictures(dir); val tokens = TokenLists(dir); val anyCoin = AnyCoin(market); val earn = EarnApi(evm); val worth = Worth(dir)

    val wc by lazy { WalletConnect(this, wcFile, keys, ua.skhovok.wallet.BuildConfig.WC_PROJECT_ID) }

    private val _refreshing = MutableStateFlow(false); val refreshing: StateFlow<Boolean> = _refreshing
    private val _loadingActivity = MutableStateFlow(false); val loadingActivity: StateFlow<Boolean> = _loadingActivity
    private val _partial = MutableStateFlow<Set<Net>>(emptySet())
    /** Networks whose history could not be loaded in full the last time. */
    val partialActivity: StateFlow<Set<Net>> = _partial
    /** Networks that did not answer during the last refresh; the home screen says so instead of showing stale sums silently. */
    private val _offline = MutableStateFlow<Set<Net>>(emptySet()); val offline: StateFlow<Set<Net>> = _offline
    /** Called for every arrival and every settled operation, whether or not a screen is open. */
    var onGain: (Gain) -> Unit = {}; var onSettled: (Tx) -> Unit = {}; var onPrices: () -> Unit = {}
    /** Above zero while something is being signed or sent, when the app must not be replaced by a new version. */ val working = java.util.concurrent.atomic.AtomicInteger()
    val feed = Feed(store)
    init { scope.launch(Dispatchers.IO) { market.warm(); worth.warm() } }

    private val _settled = MutableSharedFlow<Tx>(extraBufferCapacity = 8); val settled: SharedFlow<Tx> = _settled

    // ------------------------------------------------------------ wallets

    private fun freshMark() = (0 until 12).firstOrNull { m -> store.now.wallets.none { it.mark == m } } ?: store.now.wallets.size
    private fun add(w: Wallet, secret: Secret?): Wallet {
        secret?.let { vault.put(w.id, it) }
        store.update { it.copy(wallets = it.wallets.filter { x -> x.id != w.id } + w, currentId = w.id) }; store.save()
        return w
    }
    private fun wallet(name: String, kind: WalletKind, addresses: Map<Family, String>, backedUp: Boolean, path: SolPath = SolPath.PHANTOM) =
        Wallet(UUID.randomUUID().toString(), name, kind, addresses, freshMark(), backedUp, path, System.currentTimeMillis())

    /** An already imported wallet with the same address, so that nothing is added twice. */
    fun duplicate(a: Map<Family, String>) = store.now.wallets.firstOrNull { w -> w.canSign && a.any { (f, x) -> w.addresses[f] == x } }

    suspend fun addMnemonic(name: String, words: List<String>, backedUp: Boolean) = withContext(Dispatchers.Default) {
        val k = KeySet.fromMnemonic(words); val a = k.addresses(); k.wipe()
        add(wallet(name, WalletKind.MNEMONIC, a, backedUp), Secret(words = words))
    }
    suspend fun addKey(name: String, family: Family, key: String) = withContext(Dispatchers.Default) {
        val k = KeySet.fromPrivateKey(family, key); val a = k.addresses(); k.wipe()
        add(wallet(name, WalletKind.KEY, a, true), Secret(key = key.trim(), family = family))
    }
    fun addWatch(name: String, family: Family, address: String) = add(wallet(name, WalletKind.WATCH, mapOf(family to address), true), null)

    fun editWallet(id: String, f: (Wallet) -> Wallet) { store.update { s -> s.copy(wallets = s.wallets.map { if (it.id == id) f(it) else it }) }; store.save() }
    fun removeWallet(id: String) {
        wc.dropWallet(id)
        if (store.now.wallets.first { it.id == id }.canSign) vault.remove(id)
        store.update { s -> val left = s.wallets.filter { it.id != id }; s.copy(wallets = left, currentId = if (s.currentId == id) left.firstOrNull()?.id else s.currentId, data = s.data - id, cards = s.cards - id, goals = s.goals.filter { it.walletId != id }, safes = s.safes.filter { it.walletId != id }) }
        store.save()
    }
    suspend fun setSolPath(w: Wallet, p: SolPath) = withContext(Dispatchers.Default) {
        val k = KeySet.fromMnemonic(vault.get(w.id).words!!, p); val a = k.addresses(); k.wipe()
        editWallet(w.id) { it.copy(solPath = p, addresses = a) }
    }

    private fun keysOf(s: Secret, path: SolPath) = s.words?.let { KeySet.fromMnemonic(it, path) } ?: KeySet.fromPrivateKey(s.family!!, s.key!!)

    /** Keys that lie in the vault while the list of wallets has lost them, say after its file was damaged, get their wallets back. */
    suspend fun rescue(): Int = withContext(Dispatchers.Default) {
        val lost = vault.ids - store.now.wallets.map { it.id }.toSet(); var n = 0
        for (id in lost) runCatching { val s = vault.get(id); val a = keysOf(s, SolPath.PHANTOM).let { k -> k.addresses().also { k.wipe() } }
            val w = Wallet(id, "№ ${store.now.wallets.size + 1}", if (s.words != null) WalletKind.MNEMONIC else WalletKind.KEY, a, freshMark(), false, SolPath.PHANTOM, System.currentTimeMillis()); store.update { if (it.wallets.any { x -> x.id == id }) it else it.copy(wallets = it.wallets + w, currentId = it.currentId ?: id) }; n++ }
        if (n > 0) store.save(); n
    }

    /** Networks added after a wallet was made get their addresses from its phrase the next time the app is open. */
    suspend fun widen(): Int = withContext(Dispatchers.Default) { var n = 0
        for (w in store.now.wallets) if (w.kind == WalletKind.MNEMONIC && w.addresses.size < Family.entries.size) runCatching { val a = keysOf(vault.get(w.id), w.solPath).let { k -> k.addresses().also { k.wipe() } }
            // What is already known must come out the same, or the phrase is not this wallet's.
            if (w.addresses.all { (f, x) -> a[f] == x }) { store.update { s -> s.copy(wallets = s.wallets.map { if (it.id == w.id) it.copy(addresses = a) else it }) }; n++ } }
        if (n > 0) { store.save(); refresh() }; n
    }

    suspend fun <T> withKeys(w: Wallet, block: suspend (KeySet) -> T): T {
        check(w.canSign) { "watch-only" }
        val s = vault.get(w.id)
        val k = withContext(Dispatchers.Default) { keysOf(s, w.solPath) }
        try { return block(k) } finally { k.wipe() }
    }

    suspend fun backup(password: String) = Backup.seal(Backup.Content(store.now.wallets.map { Backup.Item(it, if (it.canSign) vault.get(it.id) else null) }, store.now.contacts, store.now.customAssets), password)
    /** Adds every wallet from a backup file and returns how many were new. */
    fun restore(c: Backup.Content): Int {
        var n = 0
        for (i in c.items) {
            // A copy made before new networks were added knows fewer addresses of the same wallet.
            if (store.now.wallets.any { w -> w.canSign == (i.secret != null) && i.wallet.addresses.isNotEmpty() && i.wallet.addresses.all { (f, a) -> w.addresses[f] == a } }) continue
            // The addresses are worked out anew from the keys: a file made by someone else could show his address as yours.
            val a = i.secret?.let { s -> keysOf(s, i.wallet.solPath).let { k -> k.addresses().also { k.wipe() } } } ?: i.wallet.addresses.filter { (f, x) -> Addresses.normalize(f, x) != null }; if (a.isEmpty()) continue
            add(i.wallet.copy(id = UUID.randomUUID().toString(), addresses = a, kind = if (i.secret == null) WalletKind.WATCH else if (i.secret.words != null) WalletKind.MNEMONIC else WalletKind.KEY, mark = freshMark(), backedUp = true), i.secret); n++
        }
        store.update { s -> s.copy(contacts = (s.contacts + c.contacts).distinctBy { it.address }, customAssets = (s.customAssets + c.customAssets).distinctBy { it.id }) }; store.save()
        return n
    }

    // ------------------------------------------------------------ balances and prices

    fun known(net: Net): (String) -> Asset? {
        val m = HashMap<String, Asset>()
        fun key(a: String) = if (net.family == Family.EVM) a.lowercase() else a
        tokens.cached(net)?.forEach { l -> l.asset.address?.let { m[key(it)] = l.asset } }
        (store.now.customAssets + Catalog.tokens).filter { it.net == net }.forEach { m[key(it.address!!)] = it }
        return { m[key(it)] }
    }

    /** [brief] leaves out tokens that are neither held nor common: the constant watch asks often, and every token makes the question longer. */
    suspend fun balances(w: Wallet, net: Net, brief: Boolean = false): Map<String, BigInteger> {
        val s = store.now; val a = w.address(net)!!; val held = s.data[w.id]?.balances.orEmpty(); val list = s.assets(w).filter { it.net == net && (!brief || net.family != Family.EVM || it.isNative || it.symbol in COMMON || (held[it.id]?.signum() ?: 0) > 0 || it.id in s.pinnedAssets) }
        return when (net.family) {
            Family.EVM -> evm.balances(net, a, list)
            Family.BTC, Family.LTC, Family.DOGE -> mapOf(net.native.id to coins(net).balance(a))
            Family.SOL -> list.associate { it.id to BigInteger.ZERO } + sol.balances(a)
            Family.TRON -> tron.balances(a, list.filter { !it.isNative })
            Family.TON -> ton.balances(a, list.filter { !it.isNative })
        }
    }

    private val checks = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()
    /** Waits until every arrival noticed so far has been checked and told about. */
    suspend fun settleGains() = checks.toList().joinAll()

    /** Writes fresh balances down and follows up on those that grew. */
    fun take(w: Wallet, net: Net, b: Map<String, BigInteger>) {
        val grown = synchronized(checks) {
            val old = store.now.data[w.id]?.balances.orEmpty(); if (b.any { (k, v) -> old[k] != v }) store.walletData(w.id) { it.copy(balances = it.balances + b) }
            b.filter { (k, v) -> old[k]?.let { o -> v > o && moves(k, o, v) } == true }.map { (k, v) -> Triple(k, old.getValue(k), v) }
        }
        for ((id, was, now) in grown) scope.launch(Dispatchers.Default) { gain(w, net, id, was, now) }.also { j -> checks += j; j.invokeOnCompletion { checks -= j } }
    }
    /** Nodes lag behind one another, and right after a payment one of them may still show the old, larger sum. So growth is asked about again, and what the person did himself is left to its own notice. */
    private suspend fun gain(w: Wallet, net: Net, id: String, was: BigInteger, now: BigInteger) {
        val a = store.now.assets(w).firstOrNull { it.id == id } ?: return; val at = System.currentTimeMillis()
        if (store.now.data[w.id]?.activity.orEmpty().any { it.local && at - it.time < 300_000 && (it.asset.id == id || it.toAsset?.id == id || it.net == net && a.isNative) }) return
        // Where this wallet has just paid, the nodes get longer to agree.
        val calm = store.now.data[w.id]?.activity.orEmpty().none { it.net == net && it.kind != TxKind.RECEIVE && at - it.time < 3_600_000 }
        delay(if (calm) 3_000 else RECHECK); val again = runCatching { balances(w, net)[id] }.onFailure { if (it is CancellationException) throw it }.getOrNull(); if (again != null && again < now) return
        val usd = a.priceKey?.let { store.now.prices[it] }?.usd?.times(a.amount(now - was).toDouble())
        // Dust and tokens nobody has a price for are how scammers get noticed.
        if (if (usd != null) usd < .01 else id !in Catalog.byId && !a.isNative) return
        onGain(Gain(w, a, now - was))
    }

    /** What lies on someone else's address. Nothing of it is written down. */
    class Peek(val coins: List<Holding>, val silent: List<Net>, val asked: Int) { val sum: Double? get() = coins.mapNotNull { it.value }.let { v -> if (v.isEmpty() && coins.isNotEmpty()) null else v.sum() } }
    suspend fun peek(f: Family, address: String): Peek = coroutineScope {
        val w = Wallet("", "", WalletKind.WATCH, mapOf(f to address)); val nets = store.now.netsFor(w).filter { !it.test }
        val got = nets.map { n -> async { n to runCatching { balances(w, n) }.onFailure { if (it is CancellationException) throw it }.getOrNull() } }.awaitAll()
        val all = store.now.assets(w).associateBy { it.id }; val have = got.flatMap { (_, b) -> b.orEmpty().filter { it.value.signum() > 0 }.mapNotNull { (id, v) -> all[id]?.let { it to v } } }
        if (have.isNotEmpty()) refreshPrices(have.map { it.first }); val s = store.now
        Peek(have.map { (a, v) -> Holding(a, v, s.price(a)?.let { it * a.amount(v).toDouble() }, s.price(a), s.change(a)) }.sortedByDescending { it.value ?: 0.0 }, got.filter { it.second == null }.map { it.first }, nets.size)
    }

    // Reading what the networks answer is work, and none of it belongs on the thread that draws the screen.
    @Volatile private var job: Job? = null
    fun refresh(byHand: Boolean = false) { if (job?.isActive != true) job = scope.launch(Dispatchers.Default) { refreshNow(byHand) } }
    private var missed: Set<Net> = emptySet()

    suspend fun refreshNow(byHand: Boolean = false) {
        val w = store.now.wallet ?: return
        _refreshing.value = true
        try {
            coroutineScope {
                launch { refreshPrices(store.now.assets(w)) }
                val bad = store.now.netsFor(w).map { net ->
                    async {
                        try { val b = balances(w, net); take(w, net, b); null } catch (e: Exception) { if (e is CancellationException) throw e; net }
                    }
                }.awaitAll().filterNotNull().toSet()
                // One missed answer is no news and would only make the screen blink: a network is named after two in a row, or when the user asked.
                _offline.value = if (byHand || store.now.walletData.updatedAt == 0L) bad else bad intersect missed; missed = bad
                if (bad.size < store.now.netsFor(w).size) store.walletData(w.id) { it.copy(updatedAt = System.currentTimeMillis()) }
            }
        } finally { _refreshing.value = false }
    }

    /** Checks one network only: used while waiting for a purchase to arrive. */
    suspend fun refreshNet(net: Net) { val w = store.now.wallet ?: return; runCatching { balances(w, net) }.onSuccess { b -> take(w, net, b) }.onFailure { if (it is CancellationException) throw it } }

    suspend fun refreshPrices(assets: List<Asset>) {
        // Both at once, and written down together: every change of the state draws the screen anew.
        coroutineScope { val fx = async { runCatching { market.rates() }.getOrNull() }; val p = runCatching { market.prices(assets.mapNotNull { it.priceKey }) }.getOrNull(); val r = fx.await()
            currentCoroutineContext().ensureActive(); store.update { s -> if (r == null && p == null) s else s.copy(fx = r ?: s.fx, prices = if (p == null) s.prices else s.prices + p) } }
    }

    // ------------------------------------------------------------ activity

    @Volatile private var activityJob: Job? = null
    private val activityLock = Mutex()
    fun refreshActivity(only: Net? = null) { if (activityJob?.isActive != true) activityJob = scope.launch(Dispatchers.Default) { _loadingActivity.value = true; try { activityLock.withLock { loadActivity(only) } } finally { _loadingActivity.value = false } } }

    /**
     * Keeps the open screen up to date without the user noticing: balances are asked for every few seconds, and only a network
     * where something moved has its history read again. Nothing is written when nothing changed, so nothing redraws.
     */
    suspend fun live(): Unit = withContext(Dispatchers.Default) {
        val w = store.now.wallet ?: return@withContext; if (System.currentTimeMillis() - store.now.walletData.updatedAt > 45_000) refresh()
        refreshActivity(); activityJob?.join(); val moved = HashMap<Net, Int>(); var round = 0
        while (true) {
            delay(PULSE); round++; val s = store.now; if (s.wallet?.id != w.id) return@withContext; val d = s.walletData
            val nets = s.netsFor(w).filter { n -> (n.family == Family.EVM || round % 3 == 0) && (d.balances.any { (k, v) -> v.signum() > 0 && k.startsWith(n.name + ":") } || d.activity.any { it.net == n }) }
            nets.map { n -> async { runCatching { balances(w, n) }.onFailure { if (it is CancellationException) throw it }.getOrNull()?.let { b -> if (b.any { (k, v) -> d.balances[k] != v }) take(w, n, b); n.takeIf { b.any { (k, v) -> moves(k, d.balances[k], v) } } } } }.awaitAll().filterNotNull().forEach { moved[it] = 6 }
            // The explorer and the older blocks lag behind the balance, so a movement is looked for until it shows up.
            for (n in moved.keys.toList()) { fun ids() = store.now.data[w.id]?.activity.orEmpty().filter { it.net == n }.map { it.id }.toSet()
                val before = ids(); activityLock.withLock { loadActivity(n) }; val left = moved.getValue(n) - 1; if (ids() != before || left == 0) moved -= n else moved[n] = left }
            if (round % 5 == 0) { refreshPrices(s.assets(w)); onPrices() }; if (round % 10 == 0) refresh(); if (round % 25 == 0) refreshActivity()
        }
    }

    /** Whether a balance changed by a transfer. Deposits and stETH grow by themselves all the time, and that is not one. */
    internal fun moves(id: String, old: BigInteger?, new: BigInteger): Boolean {
        if (old == null || old == new) return old != new && new.signum() > 0
        val steady = id.endsWith(":native") || Catalog.byId[id]?.let { it.symbol != "stETH" } == true
        return steady || new < old || (new - old) * BigInteger.valueOf(10_000) > old
    }

    private suspend fun loadActivity(only: Net?) = coroutineScope {
        val s = store.now; val w = s.wallet ?: return@coroutineScope; val d = s.walletData
        val nets = if (only != null) mutableListOf(only) else s.netsFor(w).filter { n ->
            n.family != Family.EVM || d.activity.any { it.net == n } || s.assets(w).any { it.net == n && (d.balances[it.id]?.signum() ?: 0) > 0 } || n.name in d.scanned
        }.toMutableList()
        // A network with nothing left on it may still have a history: everything could have been sold or sent away.
        if (only == null) nets += (s.netsFor(w) - nets.toSet()).map { n -> async { n.takeIf { runCatching { evm.used(n, w.address(n)!!) }.getOrDefault(false) } } }.awaitAll().filterNotNull()
        nets.map { net ->
            launch {
                val a = w.address(net)!!
                if (net.family == Family.EVM && !net.test) runCatching { tokens.of(net) }
                val k = known(net)
                var whole = true
                val list = runCatching { when (net.family) { Family.EVM -> evm.history(net, a, Catalog.tokens.filter { it.net == net }, d.scanned[net.name] ?: 0, k).let { f ->
                    whole = f.whole; if (f.whole && f.upTo > 0) store.walletData(w.id) { it.copy(activity = merge(it.activity, f.list, net), scanned = it.scanned + (net.name to f.upTo)) }; f.list }; Family.BTC, Family.LTC, Family.DOGE -> coins(net).history(a); Family.TON -> ton.history(a, k); Family.SOL -> sol.history(a, k); Family.TRON -> tron.history(a, k) } }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                // What was read in full a while ago is still whole: a single refusal since then changes nothing worth telling.
                val now = System.currentTimeMillis(); val fine = list != null && whole
                if (fine) store.walletData(w.id) { it.copy(readAt = it.readAt + (net.name to now)) }
                _partial.update { if (!fine && now - (store.now.data[w.id]?.readAt?.get(net.name) ?: 0) > 1_800_000) it + net else it - net }
                // Tokens added by hand are not followed by the full reading, and it may be unavailable altogether.
                val extra = s.customAssets.any { it.net == net }
                if (net.family == Family.EVM && (list == null || !whole || (extra && store.now.data[w.id]?.scanned?.containsKey(net.name) == true))) runCatching { evm.recent(net, a, s.assets(w).filter { it.net == net }) }.onSuccess { l ->
                    store.walletData(w.id) { d -> val have = d.activity.map { it.hash.lowercase() }.toSet() + list.orEmpty().map { it.hash.lowercase() }; d.copy(activity = merge(d.activity, l.filter { it.hash.lowercase() !in have }, net)) } }
                if (list == null || !whole) {
                    if (list == null) return@launch
                }
                val found = list.filter { !it.suspicious && it.kind == TxKind.RECEIVE && !it.asset.isNative && it.asset.id !in Catalog.byId }.map { it.asset }.distinctBy { it.id }
                if (found.any { f -> store.now.customAssets.none { it.id == f.id } }) store.update { st -> st.copy(customAssets = (st.customAssets + found).distinctBy { it.id }) }
                store.walletData(w.id) { it.copy(activity = merge(it.activity, list, net)) }
            }
        }.joinAll()
        if (only == null) store.walletData(w.id) { it.copy(historyAt = System.currentTimeMillis()) }
    }

    /** Keeps this phone's richer records (an exchange, a deposit) over the plain ones from an explorer. */
    private fun merge(old: List<Tx>, fresh: List<Tx>, net: Net): List<Tx> {
        val mine = old.filter { it.local && it.net == net }.map { t -> val f = fresh.firstOrNull { it.hash.equals(t.hash, true) }; if (f != null && t.status != TxStatus.PENDING && t.fee == null && f.fee != null) t.copy(fee = f.fee) else t }
        val hashes = mine.map { it.hash.lowercase() }.toSet()
        val seen = fresh.map { it.hash.lowercase() }.toSet()
        return (mine + fresh.filter { it.hash.lowercase() !in hashes || it.kind == TxKind.RECEIVE && mine.any { m -> m.hash.equals(it.hash, true) && m.kind == TxKind.SWAP && m.toAsset?.id != it.asset.id } } +
            old.filter { it.net != net || !it.local && it.hash.lowercase() !in seen }).distinctBy { it.id }.sortedByDescending { it.time }.take(400).let(::markForgeries)
    }

    /**
     * Right after a payment, scammers send dust or a zero transfer from an address that starts and ends like the real one,
     * hoping it gets copied from the history next time. Such entries are treated as spam.
     */
    private fun markForgeries(l: List<Tx>): List<Tx> {
        val real = (l.filter { it.kind == TxKind.SEND && it.amount.signum() > 0 && !it.suspicious }.map { it.other } + store.now.contacts.map { it.address }).distinct()
        return l.map { t -> if (!t.suspicious && !t.local && (t.kind == TxKind.RECEIVE || t.amount.signum() == 0) && real.none { it.equals(t.other, true) } && real.any { similar(it, t.other) }) t.copy(suspicious = true) else t }
    }

    /** For what was sent by others with this wallet's signature. */
    fun note(w: Wallet, t: Tx) = record(w, t)
    private fun record(w: Wallet, t: Tx) { store.walletData(w.id) { it.copy(activity = (listOf(t) + it.activity).distinctBy { x -> x.id }) }; store.save(); track() }

    private var tracker: Job? = null
    /** Follows unconfirmed transactions until each one is settled. */
    fun track() {
        if (tracker?.isActive == true) return
        tracker = scope.launch(Dispatchers.Default) {
            while (true) {
                val open = store.now.data.flatMap { (id, d) -> d.activity.filter { it.local && it.status == TxStatus.PENDING }.map { id to it } }
                if (open.isEmpty()) break
                checkOpen()
                delay(if (open.all { it.second.net in listOf(Net.BITCOIN, Net.LITECOIN, Net.DOGECOIN) }) 45_000 else 5_000)
            }
        }
    }
    val waiting get() = store.now.data.values.any { d -> d.activity.any { it.local && it.status == TxStatus.PENDING } }
    /** Asks once about every unconfirmed transaction. */
    suspend fun checkOpen() { for ((id, t) in store.now.data.flatMap { (id, d) -> d.activity.filter { it.local && it.status == TxStatus.PENDING }.map { id to it } }) runCatching { check(id, t) }.onFailure { if (it is CancellationException) throw it } }
    private suspend fun <T> busy(f: suspend () -> T): T { working.incrementAndGet(); try { return f() } finally { working.decrementAndGet() } }
    private suspend fun check(id: String, t: Tx) {
        var fee = t.fee; var hash = t.hash; val age = System.currentTimeMillis() - t.time
        val ok = if (t.op != null) Payer.look(evm, t.net, t.op, age)?.let { fee = it.paid ?: fee; hash = it.hash; it.ok } else when (t.net.family) {
            Family.EVM -> evm.receipt(t.net, t.hash)?.let { fee = it.second; it.first }
            Family.BTC, Family.LTC, Family.DOGE -> coins(t.net).status(t.hash); Family.TON -> ton.status(t.hash); Family.SOL -> sol.status(t.hash); Family.TRON -> tron.status(t.hash)
        }
        // A Solana, TRON or TON transaction that is not in a block within minutes never will be.
        val dead = ok == null && ((t.net.family == Family.SOL && age > 150_000) || (t.net.family in listOf(Family.TRON, Family.TON) && age > 700_000) ||
            (t.net.family == Family.EVM && t.evm != null && age > 600_000 && evm.missing(t.net, t.hash, store.now.wallets.first { it.id == id }.address(t.net)!!, t.evm.nonce)))
        // An EVM one is gone when another transaction has taken its place in the queue.
        val replaced = ok == null && t.evm != null && store.now.data[id]!!.activity.any { it.hash != t.hash && it.net == t.net && it.evm?.nonce == t.evm.nonce && it.status == TxStatus.OK }
        if (ok == null && !dead && !replaced) return
        // The open app and the background check may both be watching; only the first to know tells.
        synchronized(checks) { if (store.now.data[id]?.activity?.firstOrNull { it.id == t.id }?.status != TxStatus.PENDING) return
        val done = t.copy(status = if (ok == true) TxStatus.OK else TxStatus.FAILED, fee = fee, hash = hash)
        // The same payment may have been read from the network already, under its real number.
        store.walletData(id) { d -> d.copy(activity = if (replaced) d.activity.filter { it.id != t.id } else d.activity.filter { t.op == null || it.local || !it.hash.equals(hash, true) }.map { if (it.id == t.id) done else it }) }
        if (!replaced) { _settled.tryEmit(done); onSettled(done) } }
        if (id == store.now.wallet?.id) { val w = store.now.wallet!!; for (n in setOfNotNull(t.net, t.toAsset?.net)) runCatching { take(w, n, balances(w, n)) } }
    }

    // ------------------------------------------------------------ sending

    private fun call(i: SendInput, amount: BigInteger = i.amount): EvmCall = when {
        i.nft != null -> EvmCall(i.asset.net, i.nft.contract, BigInteger.ZERO, i.wallet.address(i.asset.net)!!.let { me -> if (i.nft.many) Abi.manyTransfer(me, i.to, i.nft.tokenId) else Abi.nftTransfer(me, i.to, i.nft.tokenId) })
        i.asset.isNative -> EvmCall(i.asset.net, i.to, amount, ByteArray(0))
        else -> EvmCall(i.asset.net, i.asset.address!!, BigInteger.ZERO, Abi.transfer(i.to, amount))
    }

    suspend fun quote(i: SendInput): List<Fee> {
        val from = i.wallet.address(i.asset.net)!!
        val fees = when (i.asset.net.family) {
            Family.EVM -> if (i.asset.isNative) evm.fees(from, call(i, if (i.max) BigInteger.ONE else i.amount)) else { val some = free(i.wallet, i.asset)
                evmFees(i.wallet, i.asset.net, BigInteger.ZERO, i.asset.takeIf { i.nft == null }, { coin, keep -> listOf(call(i, if (i.nft == null && coin.id == i.asset.id) i.amount.min(some - keep).also { if (it.signum() <= 0) throw WalletError.FeeOverSum(i.asset.net) } else i.amount)) }) { evm.fees(from, call(i)) } }
            Family.BTC, Family.LTC, Family.DOGE -> coins(i.asset.net).fees(from, i.to, i.amount, sweeps(i))
            Family.TON -> ton.fees(from, i.to, i.asset, i.memo)
            // A little less will arrive, and the least a new Solana account may hold is counted from that.
            Family.SOL -> sol.fees(from, i.to, i.asset, if (i.inside && i.asset.isNative) (i.amount - BigInteger.valueOf(10_000)).max(BigInteger.ZERO) else i.amount)
            Family.TRON -> tron.fees(from, i.to, i.asset, i.amount)
        }
        return fees
    }

    /** The usual fee, or the same payment with the fee taken out of a dollar coin when there is not enough of the network's own. */
    private suspend fun evmFees(w: Wallet, net: Net, value: BigInteger, first: Asset?, calls: (Asset, BigInteger) -> List<EvmCall>, own: suspend () -> List<Fee>): List<Fee> {
        val has = store.now.data[w.id]?.balances?.get(net.native.id)?.let { free(w, net.native) }; val coin = Payer.coin(store.now, w, net, first)
        if (has == null || coin == null || value > has) return own()
        val plain = if (has.signum() == 0) null else try { own() } catch (e: WalletError.NoGas) { null }
        if (plain != null && has >= plain[Speed.NORMAL.ordinal].max + value) return plain
        return try { Payer.fees(this, w.address(net)!!, coin) { keep -> calls(coin, keep) } } catch (e: CancellationException) { throw e } catch (e: WalletError) { throw e } catch (e: Exception) { plain ?: throw WalletError.NoPayer(coin) }
    }
    /** The fee of an exchange or a deposit, and whether the contract has to be allowed first in an operation of its own. */
    suspend fun quote(a: EvmAction): Pair<List<Fee>, Boolean> { val net = a.call.net; val me = a.wallet.address(net)!!; val before = approvals(a, me)
        // Before the allowance exists the main call cannot be estimated, so a typical amount of gas is used for the preview.
        val f = evmFees(a.wallet, net, a.call.value, a.asset, { _, _ -> before + a.call }) { evm.fees(me, if (before.isEmpty()) a.call else a.call.copy(gasLimit = BigInteger.valueOf(when (a.kind) { TxKind.SWAP -> 420_000L; TxKind.BUY -> 600_000L; else -> 330_000L }))) }
        return f to (before.isNotEmpty() && f[0].coin == null) }
    private suspend fun approvals(a: EvmAction, me: String): List<EvmCall> { if (a.approve == null || a.asset.isNative) return emptyList(); val net = a.call.net; val have = evm.allowance(net, a.asset.address!!, me, a.call.to)
        return if (have >= a.approve) emptyList() else allowances(a, have).map { EvmCall(net, a.asset.address, BigInteger.ZERO, Abi.approve(a.call.to, it)) } }
    /** How much of a token has to stay behind for the fee of a swap or a transfer, when the fee will come out of it. */
    suspend fun keep(w: Wallet, a: Asset): BigInteger = if (a.isNative || a.net.family != Family.EVM || (store.now.data[w.id]?.balances?.get(a.net.native.id) ?: return BigInteger.ZERO) >= FeeCoin.enough(a.net) || Payer.coin(store.now, w, a.net, a)?.id != a.id) BigInteger.ZERO else Payer.keep(this, a)

    fun balance(w: Wallet, a: Asset): BigInteger = store.now.data[w.id]?.balances?.get(a.id) ?: BigInteger.ZERO

    fun free(w: Wallet, a: Asset): BigInteger = store.now.free(w, a)
    /** "All" empties the address only when nothing of the coin is in the safe. */
    private fun sweeps(i: SendInput) = i.max && store.now.locked(i.wallet, i.asset).signum() == 0

    /** What the recipient gets. On a network coin the fee can come out of the amount, and with "all" it has to. Other coins never pay it: the network takes only its own. */
    fun finalAmount(i: SendInput, fee: Fee): BigInteger = when {
        i.nft != null || fee.paidIn(i.asset.net).id != i.asset.id -> i.amount
        i.max -> free(i.wallet, i.asset) - (if (i.asset.net.family == Family.EVM) fee.max else fee.total)
        // Next to the whole balance, the most the fee may grow to has to fit in as well.
        i.inside -> (i.amount - fee.total).min(free(i.wallet, i.asset) - fee.max)
        else -> i.amount
    }

    /** Throws a [WalletError] the user can act on when the balance does not cover the amount and the fee. */
    fun verify(i: SendInput, fee: Fee) {
        val coin = fee.paidIn(i.asset.net); val native = balance(i.wallet, coin); val amount = finalAmount(i, fee)
        // A token sent to its own contract is the commonest way to lose it for good.
        if (i.nft == null && i.asset.address?.let { Addresses.normalize(i.asset.net.family, it) ?: it }?.equals(i.to, true) == true || i.nft?.contract?.equals(i.to, true) == true) throw WalletError.BadRecipient()
        // The safe is told apart from an empty wallet: the money is there, only not for spending.
        val spare = free(i.wallet, coin)
        if (i.nft != null || i.asset.id != coin.id) {
            if (i.nft == null && balance(i.wallet, i.asset) < amount) throw WalletError.NotEnough()
            if (i.nft == null && free(i.wallet, i.asset) < amount) throw WalletError.InSafe(i.asset)
            if (native < fee.max) throw if (fee.coin != null) WalletError.NotEnough() else WalletError.NoGas(i.asset.net)
            if (spare < fee.max) throw WalletError.InSafe(coin)
        } else {
            if (i.inside && !i.max) { if (native < i.amount) throw WalletError.NotEnough(); if (spare < i.amount) throw WalletError.InSafe(i.asset); if (i.amount <= fee.total) throw WalletError.FeeOverSum(i.asset.net)
                if (i.asset.net.family in listOf(Family.BTC, Family.LTC, Family.DOGE)) Btc.kind(i.asset.net.family).dust.let { d -> if (amount <= BigInteger.valueOf(d)) throw WalletError.TooSmall("${d.toBigDecimal().movePointLeft(8).stripTrailingZeros().toPlainString()} ${i.asset.symbol}") } }
            val need = amount + (if (i.max) BigInteger.ZERO else fee.max)
            if (amount.signum() <= 0) throw if (spare < native) WalletError.InSafe(i.asset) else if (fee.coin != null) WalletError.FeeOverSum(i.asset.net) else WalletError.NoGas(i.asset.net)
            if (native < need) throw WalletError.NotEnough()
            if (spare < need) throw WalletError.InSafe(i.asset)
            if (i.asset.net == Net.SOLANA) { val left = native - amount - fee.max; if (left.signum() > 0 && left < BigInteger.valueOf(890_880)) throw WalletError.MustLeave("0.00089088 SOL") }
        }
    }

    /**
     * Sending and writing it down happen as one step: the screen that started it may close or lock in between, and a payment
     * that has left the phone must never be missing from the history.
     */
    suspend fun send(i: SendInput, fee: Fee): Tx { verify(i, fee); return busy {
        val out = finalAmount(i, fee); val coin = fee.paidIn(i.asset.net); if (fee.coin != null) alone(i.wallet, i.asset.net)
        guard(i.wallet, i.asset.net, if (i.nft != null) mapOf(coin to fee.max) else if (i.asset.id == coin.id) mapOf(coin to out + fee.max) else mapOf(i.asset to out, coin to fee.max))
        withContext(NonCancellable) { sendAndRecord(i, fee) } } }

    /** Bundles go one after another: a second one would take the place of the first. */
    private fun alone(w: Wallet, net: Net) { if (store.now.data[w.id]?.activity?.any { it.op != null && it.net == net && it.status == TxStatus.PENDING } == true) throw WalletError.Wait() }

    /** The last look before a signature: nothing of what is put away may leave. Asks a node, because the sum on the screen may be out of date. */
    suspend fun guard(w: Wallet, net: Net, gives: Map<Asset, BigInteger>) {
        val due = gives.filter { (a, v) -> v.signum() > 0 && store.now.locked(w, a).signum() > 0 }; if (due.isEmpty()) return
        val have = balances(w, net); val s = store.now; val d = s.data[w.id] ?: WalletData()
        for ((a, v) in due) if ((have[a.id] ?: throw java.io.IOException("no balance")) - d.leaving(a) - s.locked(w, a) < v) throw WalletError.InSafe(a)
    }
    /** What a site asks for is tried out on a node first, when there is a safe in that network: the request itself may not say what it takes. */
    private suspend fun guard(a: EvmAction, from: String) {
        val net = a.call.net; val kept = store.now.shut(a.wallet).map { it.asset }.filter { it.net == net }.distinctBy { it.id }; if (kept.isEmpty() || a.call.data.isEmpty()) return
        val r = evm.rehearse(from, listOf(a.call)) ?: throw WalletError.InSafe(kept.first()); if (!r.ok) return
        for (k in kept) { val t = k.address?.lowercase().orEmpty()
            if (r.permits.any { it.token == t && (it.amount == null || it.amount > free(a.wallet, k)) }) throw WalletError.InSafe(k)
            guard(a.wallet, net, mapOf(k to (r.moved[t] ?: BigInteger.ZERO).negate())) }
    }
    /** The coin from the safe that a signature for [net] speaks of, if there is one. */
    fun inSafe(w: Wallet, net: Net, words: String): Asset? = store.now.shut(w).map { it.asset }.firstOrNull { it.net == net && it.address != null && words.contains(it.address, true) }

    private suspend fun sendAndRecord(i: SendInput, fee: Fee): Tx {
        val net = i.asset.net; val from = i.wallet.address(net)!!; val amount = finalAmount(i, fee)
        var meta: EvmMeta? = null; var sent = amount; var paid = fee.total
        val hash = withKeys(i.wallet) { k ->
            val key = k.key(net.family)
            when (net.family) {
                Family.EVM -> if (fee.coin != null) Payer.send(this, fee, listOf(call(i, amount)), key) else evm.send(from, call(i, amount), fee, key).also { meta = it.second }.first
                Family.BTC, Family.LTC, Family.DOGE -> coins(net).send(from, i.to, amount, sweeps(i), fee, key).let { sent = it.second; paid = it.third; it.first }
                Family.SOL -> sol.send(from, i.to, i.asset, amount, fee, key)
                Family.TRON -> tron.send(from, i.to, i.asset, amount, fee, key)
                Family.TON -> ton.send(from, i.to, i.asset, amount, i.asset.isNative && sweeps(i), i.memo, key)
            }
        }
        val tx = Tx(hash, net, if (i.nft != null) TxKind.NFT else if (i.swap != null) TxKind.SWAP else TxKind.SEND, i.asset, if (i.nft != null) BigInteger.ONE else sent, i.to, System.currentTimeMillis(), TxStatus.PENDING, paid, note = i.nft?.let { it.name ?: "${it.collection} #${it.tokenId}" } ?: i.memo?.ifBlank { null }, evm = meta, local = true, toAsset = i.swap?.first, toAmount = i.swap?.second, feeAsset = fee.coin, op = hash.takeIf { fee.coin != null })
        record(i.wallet, tx)
        return tx
    }

    /** Runs an exchange or deposit: allows the exact amount first when needed, waits for that, then sends the main call. */
    suspend fun execute(a: EvmAction, speed: Speed, seen: Fee? = null, step: (String) -> Unit = {}): Tx = busy { run(a, speed, seen, step) }.also { if (a.kind == TxKind.BUY && a.piece != null) hold(a.wallet, a.call.net, a.piece.substringBefore(':'), BigInteger(a.piece.substringAfter(':'))) }
    private suspend fun run(a: EvmAction, speed: Speed, seen: Fee?, step: (String) -> Unit): Tx {
        val net = a.call.net; val from = a.wallet.address(net)!!
        // The fee is asked for again right before each signature. It may drift, but not grow several times over what the person agreed to.
        fun calm(f: Fee) = f.also { if (seen != null && (it.maxFee > seen.maxFee * BigInteger.valueOf(3) || it.gas > (seen.gas * BigInteger.valueOf(3)).max(BigInteger.valueOf(3_000_000)))) throw WalletError.FeeJumped() }
        if (a.promise != null) rehearsal(a, from) else if (a.approve == null && a.kind in setOf(TxKind.SEND, TxKind.APPROVE, TxKind.CONTRACT)) guard(a, from)
        val gives = (if (a.asset.isNative || a.kind == TxKind.WITHDRAW) emptyMap() else mapOf(a.asset to a.amount)) + (net.native to a.call.value)
        guard(a.wallet, net, gives)
        if (seen?.coin != null) { step("main"); alone(a.wallet, net); val coin = seen.coin; val calls = approvals(a, from) + a.call
            val f = Payer.fees(this, from, coin) { calls }[speed.ordinal]; if (f.max > seen.max * BigInteger.TWO) throw WalletError.FeeJumped()
            val due = f.max + (gives[coin] ?: BigInteger.ZERO); if (evm.balances(net, from, listOf(coin)).values.first() < due) throw WalletError.NotEnough(); guard(a.wallet, net, gives + (coin to due))
            return withKeys(a.wallet) { k -> withContext(NonCancellable) { val h = Payer.send(this@Repo, f, calls, k.key(Family.EVM))
                Tx(h, net, a.kind, a.asset, a.amount, a.call.to, System.currentTimeMillis(), TxStatus.PENDING, f.total, a.toAsset, a.toAmount, a.note, local = true, feeAsset = coin, op = h).also { record(a.wallet, it) } } } }
        return withKeys(a.wallet) { k ->
            val key = k.key(Family.EVM)
            if (a.approve != null && !a.asset.isNative) {
                val token = a.asset.address!!; val have = evm.allowance(net, token, from, a.call.to)
                if (have < a.approve) {
                    step("approve")
                    for (x in allowances(a, have)) {
                        val c = EvmCall(net, token, BigInteger.ZERO, Abi.approve(a.call.to, x)); val f = calm(evm.fees(from, c)[speed.ordinal])
                        if (balance(a.wallet, net.native) < f.max) throw WalletError.NoGas(net)
                        val h = withContext(NonCancellable) { evm.send(from, c, f, key).also { (h, m) -> record(a.wallet, Tx(h, net, TxKind.APPROVE, a.asset, x, a.call.to, System.currentTimeMillis(), TxStatus.PENDING, f.total, evm = m, local = true)) }.first }
                        if (evm.waitReceipt(net, h) != true) throw WalletError.Rejected("approve")
                    }
                }
            }
            step("main")
            var fee: Fee? = null
            // A node may lag a block behind the approval, so the check is repeated for a few seconds.
            for (n in 0..4) try { fee = calm(evm.fees(from, a.call)[speed.ordinal]); break } catch (e: WalletError.Reverted) { if (n == 4 || a.approve == null) throw e; delay(2500) }
            val f = fee!!
            if (evm.balances(net, from, listOf(net.native)).values.first() < f.max + a.call.value) throw WalletError.NoGas(net)
            guard(a.wallet, net, mapOf(net.native to a.call.value + f.max))
            withContext(NonCancellable) { val (h, m) = evm.send(from, a.call, f, key, a.nonce)
                Tx(h, net, a.kind, a.asset, a.amount, a.call.to, System.currentTimeMillis(), TxStatus.PENDING, f.total, a.toAsset, a.toAmount, a.note, m, local = true).also { record(a.wallet, it) } }
        }
    }

    /** Remembers a collectible, so that it is found even when no explorer lists it. */
    fun hold(w: Wallet, net: Net, contract: String, id: BigInteger) = store.walletData(w.id) { it.copy(held = it.held + "${net.name}:${contract.lowercase()}:$id") }
    /** USDT on Ethereum accepts a new allowance only after the old one is set to zero. */
    private fun allowances(a: EvmAction, have: BigInteger) = if (have.signum() > 0 && a.call.net == Net.ETHEREUM && a.asset.symbol == "USDT") listOf(BigInteger.ZERO, a.approve!!) else listOf(a.approve!!)

    /** Tries an exchange out on a node first. What the exchange's server promised and what a node says would happen have to agree. */
    internal suspend fun rehearsal(a: EvmAction, from: String) {
        val net = a.call.net; val p = a.promise!!
        val r = evm.rehearse(from, approvals(a, from) + a.call); if (r == null) { check(!p.must) { "cannot be checked" }; return }
        if (!r.ok) throw WalletError.Reverted(null); check(p.kept(a, r) && (a.piece == null || a.piece in r.came || a.piece == "*" && r.came.size == 1)) { "does something else" }
    }

    /** Replaces a stuck transaction: the same one with a higher fee, or an empty one to yourself that cancels it. */
    suspend fun replace(t: Tx, cancel: Boolean): Tx {
        val m = t.evm!!; val w = store.now.data.entries.first { e -> e.value.activity.any { it.id == t.id } }.key.let { id -> store.now.wallets.first { it.id == id } }
        val from = w.address(t.net)!!
        val c = if (cancel) EvmCall(t.net, from, BigInteger.ZERO, ByteArray(0)) else EvmCall(t.net, m.to, m.value, m.data.unhex(), m.gas)
        val now = evm.fees(from, c)[Speed.FAST.ordinal]
        fun up(v: BigInteger) = v.multiply(BigInteger.valueOf(125)).divide(BigInteger.valueOf(100)) + BigInteger.ONE
        val f = now.copy(tip = now.tip.max(up(m.tip)), maxFee = now.maxFee.max(up(m.maxFee)))
        return withContext(NonCancellable) {
            val (h, meta) = withKeys(w) { evm.send(from, c, f, it.key(Family.EVM), m.nonce) }
            val tx = if (cancel) Tx(h, t.net, TxKind.CONTRACT, t.net.native, BigInteger.ZERO, from, System.currentTimeMillis(), TxStatus.PENDING, now.total, note = "cancel", evm = meta, local = true) else t.copy(hash = h, time = System.currentTimeMillis(), evm = meta, fee = now.total)
            record(w, tx); tx
        }
    }

    suspend fun findToken(net: Net, address: String): Asset? = when (net.family) {
        Family.EVM -> known(net)(address) ?: evm.tokenInfo(net, address)
        Family.TRON -> known(net)(address) ?: tron.tokenInfo(address)
        Family.SOL -> known(net)(address) ?: searchSolana(address).firstOrNull { it.address == address } ?: sol.decimals(address)?.let { Asset(net, address, address.take(4), address.take(8), it) }
        Family.TON -> TonAddress.parse(address)?.text(true)?.let { known(net)(it) ?: ton.tokenInfo(it) }
        Family.BTC, Family.LTC, Family.DOGE -> null
    }
    private suspend fun searchSolana(q: String) = Http.get("https://lite-api.jup.ag/tokens/v2/search?query=${java.net.URLEncoder.encode(q, "UTF-8")}").list.take(20).mapNotNull { t ->
        Asset(Net.SOLANA, t["id"].str ?: return@mapNotNull null, t["symbol"].str.orEmpty().tidy().take(16), t["name"].str.orEmpty().tidy().take(40), t["decimals"].long?.toInt() ?: return@mapNotNull null, t["icon"].str)
    }
    suspend fun searchTokens(net: Net, q: String): List<Asset> {
        val t = q.trim(); if (t.isEmpty()) return emptyList()
        if (Addresses.normalize(net.family, t) != null) return listOfNotNull(findToken(net, t))
        if (net == Net.SOLANA) return runCatching { searchSolana(t) }.getOrDefault(emptyList())
        return tokens.of(net).map { it.asset }.filter { it.symbol.contains(t, true) || it.name.contains(t, true) }
            .sortedWith(compareByDescending<Asset> { it.symbol.equals(t, true) }.thenByDescending { it.id in Catalog.byId }.thenByDescending { it.symbol.startsWith(t, true) }.thenBy { it.symbol.length }).take(40)
    }
    fun addToken(a: Asset) = store.update { s -> s.copy(customAssets = if (a.id in Catalog.byId) s.customAssets else (s.customAssets + a).distinctBy { it.id }, pinnedAssets = s.pinnedAssets + a.id, hiddenAssets = s.hiddenAssets - a.id) }

    /** Address poisoning: scammers send dust from an address whose ends look like one you use. */
    fun lookalike(address: String): String? {
        val mine = store.now.contacts.map { it.address } + store.now.data.values.flatMap { d -> d.activity.filter { it.kind == TxKind.SEND && !it.suspicious && it.amount.signum() > 0 }.map { it.other } } + store.now.wallets.flatMap { it.addresses.values }
        return mine.firstOrNull { similar(it, address) }
    }
    private fun similar(a: String, b: String): Boolean { val head = if (b.startsWith("0x")) 5 else if (b.startsWith("ltc1")) 7 else if (b.length == 48) 6 else 4
        return !a.equals(b, true) && a.take(head).equals(b.take(head), true) && a.takeLast(4).equals(b.takeLast(4), true) }
    fun usedBefore(address: String) = store.now.data.values.any { d -> d.activity.any { it.kind == TxKind.SEND && !it.suspicious && it.amount.signum() > 0 && it.other.equals(address, true) } }
}

/** How often an open screen asks whether anything has changed. */
private const val PULSE = 12_000L
private const val RECHECK = 9_000L
private val COMMON = setOf("USDT", "USDC", "DAI", "WETH", "WBTC")

/** Money that came to a wallet. */
data class Gain(val wallet: Wallet, val asset: Asset, val amount: BigInteger)
