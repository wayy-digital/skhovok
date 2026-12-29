package ua.skhovok.wallet.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/** What the author asks for a picture, in one of the dollar coins, signed by him. Whoever pays that much gets the picture; nothing else can be done with it. */
@Serializable data class Offer(val coin: String, val start: Long, val end: Long, val salt: String, val counter: String, val sig: String = "", /** Skhovok's share in hundredths of a percent; none in offers signed before 1.30.0. */ val cut: Int = 0)
/** A picture of one's own: new, ok, no, live, off, sold. What is after [uri] is known to this phone first and to the site only when the picture goes on sale. */
@Serializable data class Own(val id: String, val at: Long = 0, val name: String = "", val who: String = "", val cents: Long = 0, val state: String = "new", val reply: String = "", val uri: String = "",
    val net: String = "", val contract: String = "", val token: String = "", val wallet: String = "", /** The operation that makes it an NFT. */ val made: String = "", val offers: List<Offer> = emptyList(), /** The answer the person knows about. */ val told: String = "")
@Serializable data class Studio(val list: List<Own> = emptyList(), val asked: Long = 0, val who: String = "")
/** Somebody's picture on sale: whose, what the network has to say about it, and the signed offers. */
data class OwnSale(val id: String, val me: String, val uri: String, val offers: List<Offer>)

/**
 * Pictures people bring themselves. The site's owner looks at each one first. Then the phone makes it an NFT through Zora's factory, in a collection that
 * belongs to the author, and signs what he wants for it. Buying goes through Seaport: the money moves from the buyer straight to the author.
 */
object Atelier {
    const val FACTORY = "0x777777C338d93e2C7adf08D102d45CA7CC4Ed021"; const val SEAPORT = "0x0000000000000068F116a894984e2DB1123eB395"
    /** Fingerprint of a collection made by the factory; the same in every network. */
    private const val PRINT = "0x92d803b0b727b7c6b76468b2ba093a986d03acede4ce3f77971429c0d6ea2a06"
    val nets = listOf(Net.BASE, Net.ARBITRUM, Net.OPTIMISM, Net.ETHEREUM); const val MOST = 95_000; private const val LIFE = 90 * 86_400L; private const val SINGLE = "0xc3d58168c5ae7397731d063d5bbf3d657854427343f4c083240f7aacaa2d0f62"
    private val ZERO = "0x" + "0".repeat(40); private fun n(v: Long) = Abi.word(BigInteger.valueOf(v)); private fun sel(s: String) = keccak256(s.toByteArray()).copyOf(4)
    /** Values that are written in place, and those whose place is written instead. */
    private fun pack(vararg a: Any): ByteArray { var tail = ByteArray(0); val head = a.map { if (it is Far) { val at = n(32L * a.size + tail.size); tail += it.b; at } else it as ByteArray }; return head.fold(ByteArray(0)) { x, y -> x + y } + tail }
    private class Far(val b: ByteArray)
    private fun str(t: String) = Far(Abi.bytes(t.toByteArray())); private fun raw(b: ByteArray) = Far(Abi.bytes(b)); private fun list(l: List<ByteArray>) = Far(n(l.size.toLong()) + pack(*l.map { Far(it) }.toTypedArray()))
    private fun bytes(l: List<ByteArray>) = list(l.map { Abi.bytes(it) })

    // ---- making
    private fun piece(uri: String) = sel("setupNewToken(string,uint256)") + pack(str(uri), n(1)); private fun mint(me: String, id: BigInteger) = sel("adminMint(address,uint256,uint256,bytes)") + pack(Abi.word(me), Abi.word(id), n(1), raw(ByteArray(0)))
    internal fun first(who: String, me: String, uri: String) = sel("createContract(string,string,(uint32,uint32,address),address,bytes[])") + pack(str(""), str(who), n(0), n(0), Abi.word(me), Abi.word(me), bytes(listOf(piece(uri), mint(me, BigInteger.ONE))))
    internal fun next(me: String, uri: String, id: BigInteger) = sel("multicall(bytes[])") + pack(bytes(listOf(sel("assumeLastTokenIdMatches(uint256)") + Abi.word(id - BigInteger.ONE), piece(uri), mint(me, id))))
    internal suspend fun real(evm: EvmChain, net: Net, contract: String) = evm.rpc(net, "eth_getCode", contract, "latest").str?.let { keccak256(it.unhex()).hex(true) } == PRINT
    internal suspend fun uri(evm: EvmChain, net: Net, contract: String, id: BigInteger) = Abi.string(evm.call(net, contract, Abi.manyUri(id)))
    /** The action that makes [x] an NFT: in the author's collection in that network, or in a new one. */
    suspend fun making(repo: Repo, w: Wallet, x: Own, net: Net): EvmAction { val me = w.address(net)!!; val had = repo.store.now.studio.list.firstOrNull { it.contract.isNotEmpty() && it.net == net.name && it.wallet == w.id }?.contract?.takeIf { real(repo.evm, net, it) }
        val call = if (had == null) EvmCall(net, FACTORY, BigInteger.ZERO, first(x.who, me, x.uri)) else EvmCall(net, had, BigInteger.ZERO, next(me, x.uri, Abi.uint(repo.evm.call(net, had, sel("nextTokenId()")))))
        return EvmAction(w, call, TxKind.MINT, net.native, BigInteger.ZERO, note = x.name, promise = Promise(null, true), piece = "*") }
    private suspend fun found(repo: Repo, net: Net, hash: String, me: String): Pair<String, BigInteger>? { val r = repo.evm.rpc(net, "eth_getTransactionReceipt", hash); return r["logs"].list.firstNotNullOfOrNull { l -> val t = l["topics"].list.map { it.str.orEmpty() }
        if (t.size == 4 && t[0] == SINGLE && t[2].takeLast(40).all { it == '0' } && t[3].takeLast(40).equals(me.drop(2), true)) Addresses.checksum(l["address"].str!!.unhex()) to BigInteger(l["data"].str!!.drop(2).take(64), 16) else null } }

    // ---- offers
    /** Who is paid how much out of the price: the author, and Skhovok if the offer says so. */
    private fun paid(cents: Long, me: String, o: Offer): List<Pair<String, BigInteger>> { val all = amount(cents); val ours = Cut.of(all, o.cut); return if (ours.signum() == 0) listOf(me to all) else listOf(me to all - ours, Cut.to to ours) }
    /** What is left to the author of the price in cents. */
    fun left(cents: Long, cut: Int): Double = (amount(cents) - Cut.of(amount(cents), cut)).toDouble() / 1e6
    private fun amount(cents: Long) = BigInteger.valueOf(cents) * BigInteger.valueOf(10_000)
    fun coin(net: Net, s: String) = Payer.coins.firstOrNull { it.net == net && it.symbol == s && it.decimals == 6 }
    private fun typed(net: Net, me: String, contract: String, id: BigInteger, cents: Long, o: Offer) = buildJsonObject {
        fun JsonObjectBuilder.type(name: String, vararg f: Pair<String, String>) = putJsonArray(name) { f.forEach { (a, b) -> addJsonObject { put("name", a); put("type", b) } } }
        val item = arrayOf("itemType" to "uint8", "token" to "address", "identifierOrCriteria" to "uint256", "startAmount" to "uint256", "endAmount" to "uint256")
        putJsonObject("types") { type("OrderComponents", "offerer" to "address", "zone" to "address", "offer" to "OfferItem[]", "consideration" to "ConsiderationItem[]", "orderType" to "uint8", "startTime" to "uint256", "endTime" to "uint256", "zoneHash" to "bytes32", "salt" to "uint256", "conduitKey" to "bytes32", "counter" to "uint256"); type("OfferItem", *item); type("ConsiderationItem", *item, "recipient" to "address") }
        put("primaryType", "OrderComponents"); putJsonObject("domain") { put("name", "Seaport"); put("version", "1.6"); put("chainId", net.chainId); put("verifyingContract", SEAPORT) }
        putJsonObject("message") { val nil = "0x" + "0".repeat(64); put("offerer", me); put("zone", ZERO); put("orderType", 0); put("startTime", o.start.toString()); put("endTime", o.end.toString()); put("zoneHash", nil); put("salt", o.salt); put("conduitKey", nil); put("counter", o.counter)
            putJsonArray("offer") { addJsonObject { put("itemType", 3); put("token", contract); put("identifierOrCriteria", id.toString()); put("startAmount", "1"); put("endAmount", "1") } }
            putJsonArray("consideration") { paid(cents, me, o).forEach { (who, sum) -> addJsonObject { put("itemType", 1); put("token", coin(net, o.coin)!!.address); put("identifierOrCriteria", "0"); put("startAmount", sum.toString()); put("endAmount", sum.toString()); put("recipient", who) } } } }
    }.toString()
    /** The same order the way the contract takes it. [last] is how many are paid when buying, and the author's counter when taking off sale. */
    private fun order(net: Net, me: String, contract: String, id: BigInteger, cents: Long, o: Offer, last: BigInteger): ByteArray { val pays = paid(cents, me, o); val nil = ByteArray(32)
        return pack(Abi.word(me), nil, Far(n(1) + n(3) + Abi.word(contract) + Abi.word(id) + n(1) + n(1)), Far(pays.fold(n(pays.size.toLong())) { b, (who, sum) -> b + n(1) + Abi.word(coin(net, o.coin)!!.address!!) + nil + Abi.word(sum) + Abi.word(sum) + Abi.word(who) }), nil, n(o.start), n(o.end), nil, Abi.word(BigInteger(o.salt)), nil, Abi.word(last)) }
    private const val SHAPE = "(address,address,(uint8,address,uint256,uint256,uint256)[],(uint8,address,uint256,uint256,uint256,address)[],uint8,uint256,uint256,bytes32,uint256,bytes32,uint256)"

    /** What a buyer signs. The picture has to be the one that was looked at, in a collection that nobody can swap for another. */
    suspend fun buying(repo: Repo, w: Wallet, x: NftSale, pay: Asset): EvmAction { val own = x.own!!; val net = x.net; val o = own.offers.firstOrNull { coin(net, it.coin)?.id == pay.id } ?: throw WalletError.Unclear(); val now = System.currentTimeMillis() / 1000; val cents = x.price.movePointRight(2).longValueExact()
        if (o.end < now + 60) throw WalletError.Sold(); if (o.cut != 0 && o.cut != Cut.PICTURE) throw WalletError.Unclear(); if (try { !real(repo.evm, net, x.contract) || uri(repo.evm, net, x.contract, x.token) != own.uri } catch (e: RpcError) { true }) throw WalletError.Unclear()
        val data = sel("fulfillOrder(($SHAPE,bytes),bytes32)") + pack(Far(pack(Far(order(net, own.me, x.contract, x.token, cents, o, BigInteger.valueOf(paid(cents, own.me, o).size.toLong()))), raw(o.sig.unhex()))), ByteArray(32))
        return EvmAction(w, EvmCall(net, SEAPORT, BigInteger.ZERO, data), TxKind.BUY, pay, amount(cents), note = x.name, approve = amount(cents), promise = Promise(null, true), piece = x.id) }

    // ---- one's own shelf
    private fun edit(repo: Repo, id: String, f: (Own) -> Own) = repo.store.update { s -> s.copy(studio = s.studio.copy(list = s.studio.list.map { if (it.id == id) f(it) else it })) }
    fun piece(s: AppState, id: String) = s.studio.list.firstOrNull { it.id == id }
    fun wallet(s: AppState, x: Own) = s.wallets.firstOrNull { it.id == x.wallet }
    fun net(x: Own) = nets.firstOrNull { it.name == x.net }
    /** Networks in which this wallet could pay for making a picture. */
    fun open(s: AppState, w: Wallet) = nets.filter { n -> n in s.nets && w.address(n) != null && (s.free(w, n.native).signum() > 0 || Payer.coins.any { it.net == n && s.free(w, it) >= it.raw(java.math.BigDecimal("0.05")) }) }

    /** Small enough to be kept for good for nothing, without the place and the time that cameras write into photos. */
    fun shrink(src: ByteArray): ByteArray? { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(src, 0, src.size, o); if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var side = 1400; val b = BitmapFactory.decodeByteArray(src, 0, src.size, BitmapFactory.Options().apply { inSampleSize = maxOf(1, Integer.highestOneBit(maxOf(1, maxOf(o.outWidth, o.outHeight) / side))) })?.let { turned(src, it) } ?: return null
        while (side >= 500) { val k = side / maxOf(b.width, b.height).toFloat(); val x = if (k < 1) Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true) else b; val flat = Bitmap.createBitmap(x.width, x.height, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(x, 0f, 0f, null) } }
            for (q in listOf(92, 85, 78, 70)) { val out = ByteArrayOutputStream(); flat.compress(Bitmap.CompressFormat.JPEG, q, out); if (out.size() <= MOST) return out.toByteArray() }; side = side * 4 / 5 }
        return null }
    private fun turned(src: ByteArray, b: Bitmap): Bitmap { val a = runCatching { when (android.media.ExifInterface(src.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f } }.getOrDefault(0f)
        return if (a == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(a) }, true) }

    @Serializable private data class Answer(val id: String = "", val list: List<Own> = emptyList())
    class Refused(val why: String) : java.io.IOException(why)
    private suspend fun ask(repo: Repo, what: String, more: JsonObjectBuilder.() -> Unit = {}): Answer { val key = Owner.key(repo.store)
        val r = try { json.decodeFromString<Answer>(Http.text("${repo.pictures.base}/api/nft", buildJsonObject { put("do", what); put("key", key); more() }.toString())) } catch (e: HttpError) { throw if (e.code == 409) Refused(Regex("\"error\":\"(\\w+)\"").find(e.body)?.groupValues?.get(1).orEmpty()) else e }
        repo.store.update { s -> val had = s.studio.list.associateBy { it.id }; s.copy(studio = s.studio.copy(asked = System.currentTimeMillis(), list = r.list.map { x -> val h = had[x.id]; val say = x.copy(reply = Owner.safe(x.reply), wallet = h?.wallet.orEmpty(), made = h?.made.orEmpty(), offers = if (x.state == "live" || x.state == "off") h?.offers.orEmpty() else emptyList(), told = h?.told ?: x.state)
            if (x.contract.isEmpty() && h != null) say.copy(net = h.net, contract = h.contract, token = h.token) else say })) }; return r }
    suspend fun refresh(repo: Repo) { if (repo.store.now.voice.key != null && repo.store.now.studio.asked > 0) ask(repo, "mine") }
    /** Sends a picture to be looked at and keeps a copy of it here. */
    suspend fun send(repo: Repo, dir: File, pic: ByteArray, name: String, who: String, cents: Long): String { val id = ask(repo, "send") { put("name", name.trim()); put("who", who.trim()); put("cents", cents); put("pic", java.util.Base64.getEncoder().encodeToString(pic)) }.id
        withContext(Dispatchers.IO) { runCatching { dir.mkdirs(); File(dir, "$id.jpg").writeBytes(pic) } }; repo.store.update { it.copy(studio = it.studio.copy(who = who.trim())) }; return id }

    private suspend fun over(repo: Repo, w: Wallet, id: String): Tx { for (i in 0 until 1500) { val t = repo.store.now.data[w.id]?.activity?.firstOrNull { it.id == id } ?: throw WalletError.Unclear(); if (t.status == TxStatus.OK) return t; if (t.status == TxStatus.FAILED) throw WalletError.Reverted(null); delay(400) }; throw WalletError.Wait() }
    /**
     * Makes the picture an NFT and puts it on sale. Each step looks first whether it has been done already, so after a closed app or a lost connection it goes on from
     * where it stopped. [seen] is the fee the person agreed to: what follows the first step costs less and may not cost more.
     */
    suspend fun sell(repo: Repo, w: Wallet, id: String, net: Net, cents: Long, speed: Speed, seen: Fee?, step: (Int) -> Unit) { var x = piece(repo.store.now, id)!!; val me = w.address(net)!!
        if (x.contract.isEmpty()) { step(1)
            val lost = x.made.isNotEmpty() && repo.store.now.data[w.id]?.activity?.firstOrNull { it.id == x.made }?.status.let { it == null || it == TxStatus.FAILED }
            if (x.made.isEmpty() || lost) { val t = repo.execute(making(repo, w, x, net), speed, seen); edit(repo, id) { it.copy(made = t.id, net = net.name, wallet = w.id) }; x = piece(repo.store.now, id)!! }
            val t = over(repo, w, x.made); var got: Pair<String, BigInteger>? = null; for (i in 0..9) { got = runCatching { found(repo, net, t.hash, me) }.getOrNull(); if (got != null) break; delay(2000) }; val (c, n) = got ?: throw WalletError.Wait()
            edit(repo, id) { it.copy(contract = c, token = n.toString()) }; repo.hold(w, net, c, n); x = piece(repo.store.now, id)!! }
        step(2)
        if (!Abi.uint(repo.evm.call(net, x.contract, sel("isApprovedForAll(address,address)") + Abi.word(me) + Abi.word(SEAPORT))).equals(BigInteger.ONE)) {
            val a = EvmAction(w, EvmCall(net, x.contract, BigInteger.ZERO, sel("setApprovalForAll(address,bool)") + Abi.word(SEAPORT) + n(1)), TxKind.APPROVE, net.native, BigInteger.ZERO, note = x.name); val f = repo.quote(a).first.first { it.speed == speed }; if (seen != null && f.total > seen.total * BigInteger.TWO) throw WalletError.FeeJumped()
            over(repo, w, repo.execute(a, speed, f).id) }
        step(3); val now = System.currentTimeMillis() / 1000; val counter = Abi.uint(repo.evm.call(net, SEAPORT, sel("getCounter(address)") + Abi.word(me))); val token = BigInteger(x.token); val rnd = SecureRandom()
        val offers = repo.withKeys(w) { k -> val key = k.key(Family.EVM); listOf("USDC", "USDT").filter { coin(net, it) != null }.map { c -> val o = Offer(c, now - 60, now + LIFE, BigInteger(120, rnd).toString(), counter.toString(), cut = Cut.PICTURE); o.copy(sig = EvmMessage.sign(key, TypedData(typed(net, me, x.contract, token, cents, o)).hash())) } }
        edit(repo, id) { it.copy(offers = offers, cents = cents) }
        ask(repo, "live") { put("id", id); put("net", net.name); put("contract", x.contract); put("token", x.token); put("me", me); put("cents", cents); putJsonArray("offers") { offers.forEach { o -> addJsonObject { put("coin", o.coin); put("start", o.start); put("end", o.end); put("salt", o.salt); put("counter", o.counter); put("sig", o.sig); put("cut", o.cut) } } } }; repo.pictures.fresh() }

    /** Tells the network that the signed offers are void. Without that somebody who has kept them could still buy. */
    fun voiding(w: Wallet, x: Own): EvmAction { val net = net(x)!!; val me = w.address(net)!!; return EvmAction(w, EvmCall(net, SEAPORT, BigInteger.ZERO, sel("cancel($SHAPE[])") + pack(list(x.offers.map { order(net, me, x.contract, BigInteger(x.token), x.cents, it, BigInteger(it.counter)) }))), TxKind.CONTRACT, net.native, BigInteger.ZERO, note = x.name) }
    suspend fun off(repo: Repo, w: Wallet, x: Own, speed: Speed, seen: Fee) { over(repo, w, repo.execute(voiding(w, x), speed, seen).id); ask(repo, "off") { put("id", x.id) } }
}
