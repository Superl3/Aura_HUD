package io.github.superl3.aurahud.assistant.realtime

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import okio.ByteString
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Gateway endpoint is operator-configured HTTPS, not model/user-generated URL.
 * Pairing credential is supplied in memory by E3/M3. No OpenAI key on Android.
 * Only the gateway's one-use short-lived ticket is sent to its WebSocket route. */
class GatewayConnector(
    gatewayOrigin: String,
    private val pairingCredential: () -> String?,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS).build()
) : RealtimeConnector {
    private val origin = gatewayOrigin.toHttpUrl().also {
        require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
            it.encodedPath == "/" && it.query == null && it.fragment == null)
    }
    override suspend fun connect(): RealtimeTransport {
        val credential = pairingCredential()?.takeIf { it.length in 24..256 && it.all { c -> c.code in 33..126 } }
            ?: throw RealtimeFailure(RealtimeIssue.AUTH)
        val ticket = runInterruptible(Dispatchers.IO) {
            val request = Request.Builder().url(origin.newBuilder().addPathSegment("ticket").build())
                .header("Authorization", "Bearer " + credential)
                .post("{}".toRequestBody("application/json".toMediaType())).build()
            try {
                client.newCall(request).execute().use { response ->
                    when (response.code) {
                        401, 403 -> throw RealtimeFailure(RealtimeIssue.AUTH)
                        429 -> throw RealtimeFailure(RealtimeIssue.RATE_LIMIT)
                        400,404 -> throw RealtimeFailure(RealtimeIssue.CONFIGURATION)
                    }
                    if (!response.isSuccessful) throw RealtimeFailure(RealtimeIssue.NETWORK)
                    val body = response.body ?: throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                    val source = body.source()
                    if (source.request(4097)) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                    val value = try { JSONObject(source.readUtf8()).optString("ticket") }
                        catch (_: org.json.JSONException) { throw RealtimeFailure(RealtimeIssue.PROTOCOL) }
                    if (!value.matches(Regex("[A-Za-z0-9_-]{32,128}"))) throw RealtimeFailure(RealtimeIssue.AUTH)
                    value
                }
            } catch (e: RealtimeFailure) { throw e }
            catch (_: java.io.IOException) { throw RealtimeFailure(RealtimeIssue.NETWORK) }
        }
        val connection = GatewaySocket()
        val request = Request.Builder().url(origin.newBuilder().addPathSegment("realtime").build())
            .header("Authorization", "Bearer " + ticket).build()
        connection.attach(client.newWebSocket(request, connection))
        try { withTimeout(8_000) { connection.opened.await() }; return connection }
        catch (e: CancellationException) { connection.close(); throw e }
        catch (e: Exception) { connection.close(); throw e }
    }
}

internal class GatewaySocket : WebSocketListener(), RealtimeTransport {
    private val queuedBytes = AtomicLong()
    private val fatal = AtomicReference<RealtimeFailure?>()
    private val messages = Channel<Pair<String,Long>>(4096,
        onUndeliveredElement = { queuedBytes.addAndGet(-it.second) })
    override val events = flow {
        try {
            for ((text,size) in messages) {
                queuedBytes.addAndGet(-size)
                fatal.get()?.let { throw it }
                emit(text)
            }
        } finally { messages.cancel() }
    }
    val opened = CompletableDeferred<Unit>()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false
    fun attach(ws: WebSocket) { socket = ws; if (closed) ws.cancel() }
    override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
    private fun abort(issue:RealtimeIssue) {
        val failure=RealtimeFailure(issue)
        fatal.compareAndSet(null,failure)
        closed=true
        messages.close(failure)
        socket?.cancel()
    }
    override fun onMessage(webSocket: WebSocket, text: String) {
        if(closed) return
        if(text.length>512_000) { abort(RealtimeIssue.PROTOCOL); return }
        val size = text.toByteArray(Charsets.UTF_8).size.toLong()
        if(size>512_000) { abort(RealtimeIssue.PROTOCOL); return }
        if(queuedBytes.addAndGet(size)>8_000_000) {
            queuedBytes.addAndGet(-size)
            abort(RealtimeIssue.BACKPRESSURE)
            return
        }
        if (!messages.trySend(text to size).isSuccess) {
            queuedBytes.addAndGet(-size)
            if(!closed) abort(RealtimeIssue.BACKPRESSURE)
        }
    }
    override fun onMessage(webSocket:WebSocket,bytes:ByteString) { abort(RealtimeIssue.PROTOCOL) }
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(code, null)
        messages.close(RealtimeFailure(RealtimeIssue.NETWORK))
    }
    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        messages.close(RealtimeFailure(RealtimeIssue.NETWORK))
    }
    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        val issue = when (response?.code) {
            401, 403 -> RealtimeIssue.AUTH
            429 -> RealtimeIssue.RATE_LIMIT
            // This status is the gateway's upgrade, not the upstream model.
            400,404 -> RealtimeIssue.CONFIGURATION
            else -> RealtimeIssue.NETWORK
        }
        val failure = RealtimeFailure(issue)
        opened.completeExceptionally(failure)
        messages.close(failure)
    }
    // All producer calls are serialized by the controller on Main. OkHttp's
    // queue only decreases on its writer thread; an already enqueued image
    // cannot be recalled or reordered. Reserve control capacity independently.
    private var visualPending = false
    override fun send(json: String): Boolean = sendBounded(json,384_000L)
    override fun sendVisual(json:String):Boolean {
        if((socket?.queueSize() ?: Long.MAX_VALUE)>32_000L) return false
        val sent=sendBounded(json,320_000L)
        if(sent) visualPending=true
        return sent
    }
    override fun sendAudio(json:String):AudioSendResult {
        val ws=socket ?: return AudioSendResult.REJECTED
        if(closed || json.length>512_000) return AudioSendResult.REJECTED
        val queued=ws.queueSize()
        if(queued==0L) visualPending=false
        val size=json.toByteArray(Charsets.UTF_8).size
        // A PCM append is at most 4,800 raw bytes (about 6.5KB on wire).
        // Do not turn a malformed/oversized required event into an omission.
        if(size>7_000) return AudioSendResult.REJECTED
        if(visualPending || queued+size>96_000L) return AudioSendResult.CONGESTED
        return if(ws.send(json)) AudioSendResult.ACCEPTED else AudioSendResult.REJECTED
    }
    private fun sendBounded(json:String,budget:Long):Boolean {
        val ws = socket ?: return false
        return !closed && json.length <= 512_000 &&
            ws.queueSize() + json.toByteArray(Charsets.UTF_8).size <= budget && ws.send(json)
    }
    override fun close() {
        closed = true
        socket?.cancel()
        messages.cancel()
        opened.cancel()
    }
}
