package ua.skhovok.wallet.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class HttpError(val code: Int, val body: String) : IOException("HTTP $code ${body.take(120)}")
class RpcError(message: String, val data: String? = null) : IOException(message)

val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
operator fun JsonElement?.get(i: Int): JsonElement? = (this as? JsonArray)?.getOrNull(i)
val JsonElement?.str: String? get() = (this as? JsonPrimitive)?.contentOrNull
val JsonElement?.long: Long? get() = str?.toBigDecimalOrNull()?.toLong()
val JsonElement?.dbl: Double? get() = str?.toDoubleOrNull()?.takeIf { it.isFinite() }
val JsonElement?.bool: Boolean get() = str == "true"
val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()

object Http {
    val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 16 }).build()
    private val JSON = "application/json".toMediaType()

    /**
     * [limit]: more than this many bytes are not read, so that no server can fill the memory. The answer is also taken apart by [read] away from
     * whoever asked: a long one takes a good part of a second, and on the thread that draws the screen that is a freeze. Whoever stops waiting frees the connection.
     */
    private suspend fun <T> ask(url: String, body: String?, type: String?, limit: Long, read: (String) -> T): T {
        val rq = Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", "Skhovok/1.0 Android")
        if (body != null) rq.post(body.toRequestBody(type?.toMediaType() ?: JSON)); val call = client.newCall(rq.build())
        return suspendCancellableCoroutine { c -> c.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { c.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) { c.resumeWith(runCatching { response.use { r ->
                    Clock.heard(r.headers.getDate("Date"), r.header("Age") != null)
                    if (r.body.source().request(limit + 1)) throw IOException("too long"); val t = r.body.string()
                    if (!r.isSuccessful) throw HttpError(r.code, t.take(500))
                    read(t) } }) }
            }) }
    }
    suspend fun text(url: String, body: String? = null, type: String? = null, limit: Long = 32L shl 20): String = ask(url, body, type, limit) { it }
    suspend fun get(url: String, limit: Long = 32L shl 20): JsonElement = ask(url, null, null, limit, json::parseToJsonElement)
    suspend fun post(url: String, body: JsonElement): JsonElement = ask(url, body.toString(), null, 32L shl 20, json::parseToJsonElement)

    /**
     * Asks the servers of the list for the same thing. The next one is asked when the one before has failed or keeps silent for [patience]; whoever answers first is right.
     * An error for which [final] is true is an answer too. A person's own node is given more time, because the others should hear from him only when it is down.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun <T> first(urls: List<String>, final: (Exception) -> Boolean = { false }, patience: Long = if (urls.size > 2) 7_000 else 1_800, ask: suspend (String) -> T): T {
        if (urls.isEmpty()) throw IOException("no node")
        return coroutineScope { val said = Channel<Result<T>>(Channel.UNLIMITED); var next = 0; var open = 0; var last: Exception = IOException("no node")
            fun go() { val u = urls[next++]; open++; launch { said.send(try { Result.success(ask(u)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }) } }
            go()
            while (true) {
                val r = select { said.onReceive { it }; if (next < urls.size) onTimeout(patience) { null } }
                if (r == null) { go(); continue }; open--
                if (r.isSuccess) { coroutineContext.cancelChildren(); return@coroutineScope r.getOrThrow() }
                val e = r.exceptionOrNull() as Exception; if (final(e) || e !is IOException) { coroutineContext.cancelChildren(); throw e }
                last = e; if (next < urls.size) go() else if (open == 0) throw last
            }
            @Suppress("UNREACHABLE_CODE") throw last }
    }

    /** An error about the node itself, which says nothing about the request. */
    fun refusal(msg: String) = listOf("block", "limit", "disabled", "unauthorized", "timeout", "internal").any { msg.contains(it, true) } && !msg.contains("gas limit", true) && !msg.contains("revert", true)

    /** What must not be asked of two nodes at once: each would pass the payment on, and an answer from the second could look like a refusal. */
    private val once = setOf("eth_sendRawTransaction", "sendTransaction")
    /** Calls a JSON-RPC node, and another one when it is down or slow. An answer with an error is final. */
    suspend fun rpc(urls: List<String>, method: String, params: JsonArray): JsonElement = first(urls, { it is RpcError && !refusal(it.message.orEmpty()) }, if (method in once) 60_000 else if (urls.size > 2) 7_000 else 1_800) { u ->
        try {
            val r = post(u, buildJsonObject { put("jsonrpc", "2.0"); put("id", 1); put("method", method); put("params", params) }); if (r !is JsonObject) throw IOException("bad answer")
            // Nodes refuse some calls for their own reasons; another node may still answer.
            r["error"]?.takeIf { it !is JsonNull }?.let { throw RpcError(it["message"].str ?: "error", it["data"].str) }; r["result"] ?: JsonNull
        } catch (e: kotlinx.serialization.SerializationException) { throw IOException("bad answer") }
    }
}

/** Spaces out calls to a service that limits anonymous users, and waits when it says "too many". */
class Throttle(private val gapMs: Long, private val tries: Int = 3, private val grow: Boolean = true) {
    private val lock = Mutex(); private var next = 0L
    suspend fun <T> run(block: suspend () -> T): T {
        var wait = 1200L
        repeat(tries) { n ->
            lock.withLock {
                val now = System.currentTimeMillis()
                if (next > now) delay(next - now)
                next = System.currentTimeMillis() + gapMs
            }
            try { return block() } catch (e: HttpError) { if (e.code != 429 || n == tries - 1) throw e; delay(wait); if (grow) wait *= 2 }
        }
        error("unreachable")
    }
}

fun params(vararg p: Any?): JsonArray = buildJsonArray { p.forEach { add(when (it) { is JsonElement -> it; is String -> JsonPrimitive(it); is Number -> JsonPrimitive(it); is Boolean -> JsonPrimitive(it); null -> JsonNull; else -> error("param") }) } }
