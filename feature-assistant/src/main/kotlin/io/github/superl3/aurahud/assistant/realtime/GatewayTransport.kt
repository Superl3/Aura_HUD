package io.github.superl3.aurahud.assistant.realtime

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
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
                    }
                    if (!response.isSuccessful) throw RealtimeFailure(RealtimeIssue.NETWORK)
                    val body = response.body ?: throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                    val source = body.source()
                    if (source.request(4097)) throw RealtimeFailure(RealtimeIssue.PROTOCOL)
                    val value = JSONObject(source.readUtf8()).optString("ticket")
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

private class GatewaySocket : WebSocketListener(), RealtimeTransport {
    private val messages = Channel<String>(24)
    override val events = messages.receiveAsFlow()
    val opened = CompletableDeferred<Unit>()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false
    fun attach(ws: WebSocket) { socket = ws; if (closed) ws.cancel() }
    override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
    override fun onMessage(webSocket: WebSocket, text: String) {
        if (text.length > 512_000 || !messages.trySend(text).isSuccess) {
            messages.close(RealtimeFailure(RealtimeIssue.BACKPRESSURE)); close()
        }
    }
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
            else -> RealtimeIssue.NETWORK
        }
        val failure = RealtimeFailure(issue)
        opened.completeExceptionally(failure)
        messages.close(failure)
    }
    override fun send(json: String): Boolean {
        val ws = socket ?: return false
        return !closed && json.length <= 512_000 && ws.queueSize() + json.toByteArray(Charsets.UTF_8).size <= 384_000L && ws.send(json)
    }
    override fun close() {
        closed = true
        socket?.cancel()
        messages.close()
        opened.cancel()
    }
}
