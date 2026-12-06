package io.github.superl3.aurahud.transport.wire

import io.github.superl3.aurahud.transport.CompanionAuxiliary
import io.github.superl3.aurahud.transport.ApprovedGatewayProxy
import io.github.superl3.aurahud.transport.ConnectRequest
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import java.util.Base64
import java.security.MessageDigest
import io.github.superl3.aurahud.contract.*
import java.io.*
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.net.ssl.*
import org.junit.Assert.*
import org.junit.Test

class AuxiliaryRegressionTest {
    private fun <T> worker(block: () -> T): FutureTask<T> =
        FutureTask(block).also { Thread(it).apply { isDaemon = true; start() } }

    @Test fun auh4IsExplicitAndRejectsOldMagicBeforeSecretApproval() {
        val secret = ByteArray(32) { 7 }
        val output = ByteArrayOutputStream()
        Wire.authenticateClient(DataInputStream(ByteArrayInputStream(byteArrayOf(0x41,0x55,0x48,0x34))),
            DataOutputStream(output), secret, auxiliaryProtocol = true)
        val accepted = ByteArrayOutputStream()
        var approved = 0
        Wire.authenticateServer(DataInputStream(ByteArrayInputStream(output.toByteArray())),
            DataOutputStream(accepted), auxiliaryProtocol = true) { approved++; Wire.same(secret, it) }
        assertArrayEquals(byteArrayOf(0x41,0x55,0x48,0x34), accepted.toByteArray())
        val old = output.toByteArray().apply { this[3] = 0x33 }
        val oldInput = ByteArrayInputStream(old)
        val reject = ByteArrayOutputStream()
        val mismatch = assertThrows(ProtocolNegotiationException::class.java) {
            Wire.authenticateServer(DataInputStream(oldInput), DataOutputStream(reject),
                auxiliaryProtocol = true) { approved++; true }
        }
        assertEquals(CompanionProtocolNotice.INCOMPATIBLE, mismatch.notice)
        assertEquals(32, oldInput.available()) // no old-version secret even read
        assertEquals(Wire.VERSION_REJECTED, DataInputStream(reject.toByteArray().inputStream()).readInt())
        val received = assertThrows(ProtocolNegotiationException::class.java) {
            Wire.authenticateClient(DataInputStream(reject.toByteArray().inputStream()),
                DataOutputStream(ByteArrayOutputStream()), secret, auxiliaryProtocol = true)
        }
        assertEquals(CompanionProtocolNotice.INCOMPATIBLE, received.notice)
        assertEquals(1, approved)

    }

    @Test fun olderServerSilentCloseIsUnconfirmedAndNeverDowngrades() {
        val secret = ByteArray(32) { 7 }
        val sent = ByteArrayOutputStream()
        val failure = assertThrows(ProtocolNegotiationException::class.java) {
            Wire.authenticateClient(DataInputStream(ByteArray(0).inputStream()),
                DataOutputStream(sent), secret, auxiliaryProtocol = true)
        }
        assertEquals(CompanionProtocolNotice.UNCONFIRMED, failure.notice)
        assertEquals(36, sent.size())
        assertEquals(0x41554834, DataInputStream(sent.toByteArray().inputStream()).readInt())
        val unknown = ByteArrayOutputStream().also { DataOutputStream(it).writeInt(0x12345678) }
        assertThrows(IOException::class.java) {
            Wire.authenticateServer(DataInputStream(unknown.toByteArray().inputStream()),
                DataOutputStream(ByteArrayOutputStream()), auxiliaryProtocol = true) {
                fail("unrecognized magic reached secret approval");false
            }
        }
    }

    @Test fun offerIsBoundedAndNotReplayedOrAcceptedTwice() {
        val offer = Payload.Auxiliary(AuxKind.RECORDING, 4343, UUID.randomUUID(), 1024)
        val parsed = Wire.decode(Wire.encode(offer)) as Payload.Auxiliary
        assertEquals(offer.nonce, parsed.nonce)
        assertEquals(offer.kind, parsed.kind)
        assertEquals(offer.port, parsed.port)
        assertEquals(1024L, parsed.length)
        assertThrows(IllegalArgumentException::class.java) { Payload.Auxiliary(AuxKind.AI, 0, UUID.randomUUID(), gatewayHost = "gateway.example.test") }
        assertThrows(IllegalArgumentException::class.java) {
            Payload.Auxiliary(AuxKind.RECORDING, 1, UUID.randomUUID(), MAX_RECORDING_BYTES + 1)
        }
        val tx = Mailbox()
        tx.beginSession()
        assertTrue(tx.enqueue(offer))
        val frame = tx.snapshot().single()
        val rx = Mailbox(history = 2)
        var delivered = 0
        assertTrue(rx.accept(frame) { delivered++; true })
        repeat(8) { rev ->
            val snapshot = Payload.Snapshot(rev + 1L, emptyList())
            assertTrue(rx.accept(Wire.Frame.Data(UUID.randomUUID(), Wire.encode(snapshot))) { true })
        }
        assertTrue(rx.accept(frame) { delivered++; true })
        assertEquals(1, delivered)
        tx.beginSession()
        assertTrue(tx.snapshot().isEmpty())
        val id = tx.enqueueTracked(offer)!!
        tx.discard(id)
        assertTrue(tx.snapshot().isEmpty())
    }

    @Test fun consentIsOneShotKindBoundAndExpires() {
        var now = 0L
        val consent = AuxiliaryConsent { now }
        assertFalse(consent.consume(AuxKind.AI))
        consent.arm(AuxKind.AI)
        assertFalse(consent.consume(AuxKind.RECORDING))
        assertEquals(AuxKind.AI, consent.pending())
        assertTrue(consent.consume(AuxKind.AI))
        assertFalse(consent.consume(AuxKind.AI))
        consent.arm(AuxKind.RECORDING)
        now = 59_999_999_999
        assertEquals(AuxKind.RECORDING, consent.pending())
        now++
        assertNull(consent.pending())
        consent.arm(AuxKind.AI)
        assertFalse(AuxiliaryConsent { now }.consume(AuxKind.AI))
        consent.clear()
        assertFalse(consent.consume(AuxKind.AI))
    }

    @Test fun recordingChecksExactLengthDigestTruncationAndCommitAck() {
        val bytes = ByteArray(180_123) { (it * 17).toByte() }
        val out = ByteArrayOutputStream()
        RecordingWire.send(ByteArrayInputStream(bytes), bytes.size.toLong(), DataOutputStream(out),
            DataInputStream(ByteArrayInputStream(byteArrayOf(1))))
        val wire = out.toByteArray()
        val received = ByteArrayOutputStream()
        RecordingWire.receive(DataInputStream(ByteArrayInputStream(wire)), received, bytes.size.toLong())
        assertArrayEquals(bytes, received.toByteArray())
        val corrupt = wire.copyOf().apply { this[100] = (this[100].toInt() xor 1).toByte() }
        assertThrows(IOException::class.java) {
            RecordingWire.receive(DataInputStream(ByteArrayInputStream(corrupt)), ByteArrayOutputStream(), bytes.size.toLong())
        }
        assertThrows(EOFException::class.java) {
            RecordingWire.receive(DataInputStream(ByteArrayInputStream(wire.copyOf(wire.size - 1))),
                ByteArrayOutputStream(), bytes.size.toLong())
        }
        assertThrows(IOException::class.java) {
            RecordingWire.receive(DataInputStream(ByteArrayInputStream(wire)), ByteArrayOutputStream(), bytes.size.toLong() + 1)
        }
        assertThrows(IOException::class.java) {
            RecordingWire.send(ByteArrayInputStream(bytes), bytes.size.toLong(), DataOutputStream(ByteArrayOutputStream()),
                DataInputStream(ByteArrayInputStream(byteArrayOf(0))))
        }
        assertThrows(IOException::class.java) {
            RecordingWire.send(ByteArrayInputStream(bytes + byteArrayOf(0)), bytes.size.toLong(),
                DataOutputStream(ByteArrayOutputStream()), DataInputStream(ByteArrayInputStream(byteArrayOf(1))))
        }
    }

    @Test fun closingGenerationUnblocksRecordingWaitingForCommit() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { tx ->
                server.accept().use { rx ->
                    val resources = LaneResources()
                    assertTrue(resources.own(tx))
                    val bytes = ByteArray(130_000) { 42 }
                    val sending = worker {
                        runCatching {
                            RecordingWire.send(ByteArrayInputStream(bytes), bytes.size.toLong(),
                                DataOutputStream(tx.outputStream), DataInputStream(tx.inputStream))
                        }.isFailure
                    }
                    val target = ByteArrayOutputStream()
                    rx.soTimeout = 5000
                    RecordingWire.receive(DataInputStream(rx.inputStream), target, bytes.size.toLong())
                    assertArrayEquals(bytes, target.toByteArray())
                    assertFalse(sending.isDone)
                    resources.close()
                    assertTrue(sending.get(3, TimeUnit.SECONDS))
                    val late = Socket()
                    assertFalse(resources.own(late))
                    assertTrue(late.isClosed)
                }
            }
        }
    }

    private fun <T> tlsFixture(block: (SSLContext, ByteArray, SSLContext, X509TrustManager) -> T): T {
        val directory = Files.createTempDirectory("aurahud-aux-fixture").toFile()
        try {
            val store = File(directory, "fixture.p12")
            val javaBin = File(System.getProperty("java.home"), "bin/keytool").let {
                if (it.exists()) it else File(it.path + ".exe")
            }
            val password = "fixture-test-only".toCharArray()
            val process = ProcessBuilder(javaBin.absolutePath, "-genkeypair", "-alias", "fixture",
                "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA",
                "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,dns:gateway.example.test", "-validity", "2", "-storetype", "PKCS12",
                "-keystore", store.absolutePath, "-storepass", String(password), "-keypass", String(password),
                "-noprompt").redirectErrorStream(true).redirectOutput(File(directory, "keytool.txt")).start()
            try {
                assertTrue(process.waitFor(20, TimeUnit.SECONDS))
                assertEquals(0, process.exitValue())
            } finally { if (process.isAlive) process.destroyForcibly() }
            val ks = KeyStore.getInstance("PKCS12")
            store.inputStream().use { ks.load(it, password) }
            val pin = Wire.fingerprint(ks.getCertificate("fixture").encoded)
            val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            km.init(ks, password)
            val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tm.init(ks)
            val server = SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
            val client = SSLContext.getInstance("TLS").apply { init(null, tm.trustManagers, null) }
            return block(server, pin, client, tm.trustManagers.filterIsInstance<X509TrustManager>().single())
        } finally { directory.deleteRecursively() }
    }

    private fun awaitOffer(mailbox: Mailbox): Payload.Auxiliary {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
        while (System.nanoTime() < deadline) {
            mailbox.snapshot().map { Wire.decode(it.bytes) }.filterIsInstance<Payload.Auxiliary>()
                .firstOrNull()?.let { return it }
            Thread.sleep(10)
        }
        error("No auxiliary offer")
    }

    @Test fun freshPinnedLaneRejectsWrongNonceAndOldCloseCannotCancelNewReservation() = tlsFixture { tls, pin, _, _ ->
        val loop = InetAddress.getLoopbackAddress()
        val mailbox = Mailbox()
        val code = PairCode.generate(pin)
        ServerSocket(0, 1, loop).use { controlListener ->
            Socket(loop, controlListener.localPort).use { phoneControl ->
                controlListener.accept().use { puckControl ->
                    CompanionAuxiliary(puckControl, tls, mailbox).use { owner ->
                        val group = owner.reserve(AuxKind.AI, "gateway.example.test")
                        val request = group.reserveLane()
                        val opening = worker { request.open() }
                        val offer = awaitOffer(mailbox)
                        fun phone() = (Tls.client(pin).socketFactory.createSocket(loop, offer.port) as SSLSocket)
                            .also { Tls.verifyPinned(it, code) }
                        phone().use { rejected ->
                            assertThrows(IOException::class.java) {
                                AuxHandshake.client(DataInputStream(rejected.inputStream),
                                    DataOutputStream(rejected.outputStream), UUID.randomUUID())
                            }
                        }
                        phone().use { accepted ->
                            val out = DataOutputStream(accepted.outputStream)
                            AuxHandshake.client(DataInputStream(accepted.inputStream), out, offer.nonce)
                            out.writeByte(1); out.flush()
                            val lane = opening.get(5, TimeUnit.SECONDS)
                            assertTrue(mailbox.snapshot().isEmpty())
                            lane.outputStream.write(37); lane.outputStream.flush()
                            assertEquals(37, accepted.inputStream.read())
                            request.close()
                            assertTrue(lane.isClosed)
                        }
                        group.close()
                        mailbox.discardPending()
                        val next = owner.reserve(AuxKind.RECORDING)
                        val nextLane = next.reserveLane(10)
                        group.close()
                        assertEquals(AuxKind.RECORDING, owner.kind())
                        assertFalse(nextLane.closed())
                        next.close()
                        assertThrows(IOException::class.java) { nextLane.open() }
                        // Cancel while accept is blocked: listener close wakes the IO worker.
                        val pendingGroup = owner.reserve(AuxKind.AI, "gateway.example.test")
                        val pending = pendingGroup.reserveLane()
                        val blocked = worker { runCatching { pending.open() }.isFailure }
                        awaitOffer(mailbox)
                        pendingGroup.close()
                        assertTrue(blocked.get(3, TimeUnit.SECONDS))
                        assertTrue(mailbox.snapshot().map { Wire.decode(it.bytes) }.none { it is Payload.Auxiliary })
                        // Auxiliary failure/cancel has not closed the independent control socket.
                        phoneControl.outputStream.write(91)
                        assertEquals(91, puckControl.inputStream.read())
                    }
                }
            }
        }
    }


    @Test fun gatewayHostAndGroupAreBoundedAndRejectPrivateEgress() {
        assertEquals("gateway.example.test", GatewayOrigin.host("https://Gateway.Example.Test/"))
        listOf("http://gateway.example.test", "https://user@gateway.example.test",
            "https://gateway.example.test:8443", "https://gateway.example.test/path",
            "https://gateway.example.test/?x=1", "https://127.0.0.1", "https://localhost",
            "https://[::1]", "https://gateway.example.test#fragment").forEach {
            assertNull(it, GatewayOrigin.host(it))
        }
        listOf("10.1.2.3", "127.0.0.1", "192.168.1.1", "169.254.1.2", "100.64.0.1", "::1", "fc00::1")
            .forEach { assertFalse(it, GatewayOrigin.publicAddress(InetAddress.getByName(it))) }
        assertTrue(GatewayOrigin.publicAddress(InetAddress.getByName("8.8.8.8")))
        val group = UUID.randomUUID()
        val gate = AuxiliaryGroupGate(group, AuxKind.AI, "gateway.example.test", 0)
        fun offer(index: Int, host: String = "gateway.example.test", id: UUID = group) =
            Payload.Auxiliary(AuxKind.AI, 1234, UUID.randomUUID(), group = id, index = index, gatewayHost = host)
        assertFalse(gate.accepts(offer(1), 0))
        assertFalse(gate.accepts(offer(0, "wrong.example.test"), 0))
        assertFalse(gate.accepts(offer(0, id = UUID.randomUUID()), 0))
        assertTrue(gate.accepts(offer(0), 0))
        assertFalse(gate.accepts(offer(0), 1))
        assertFalse(gate.accepts(offer(1), 150_000_000_000L))
        assertTrue(gate.accepts(offer(1), 149_999_999_999L))
        assertTrue(gate.allUsed())
        assertFalse(gate.accepts(offer(1), 1))
    }

    @Test fun connectParserRejectsWrongHostAuthAndDoesNotConsumeTlsBytes() {
        val authority = "gateway.example.test:443"
        val auth = "Basic fixture"
        fun parse(request: String) =
            ConnectRequest.read(ByteArrayInputStream(request.toByteArray()), authority, auth)
        assertEquals(ConnectRequest.Decision.AUTH, parse("CONNECT $authority HTTP/1.1\r\nHost: $authority\r\n\r\n"))
        assertEquals(ConnectRequest.Decision.DENIED, parse("CONNECT wrong.example.test:443 HTTP/1.1\r\nProxy-Authorization: $auth\r\n\r\n"))
        assertEquals(ConnectRequest.Decision.DENIED, parse("CONNECT $authority HTTP/1.1\r\nContent-Length: 1\r\nProxy-Authorization: $auth\r\n\r\n"))
        assertEquals(ConnectRequest.Decision.AUTH, parse("CONNECT $authority HTTP/1.1\r\nProxy-Authorization: $auth\r\nProxy-Authorization: $auth\r\n\r\n"))
        val input = ByteArrayInputStream(("CONNECT $authority HTTP/1.1\r\nHost: $authority\r\nProxy-Authorization: $auth\r\n\r\n").toByteArray() + byteArrayOf(22,3,3))
        assertEquals(ConnectRequest.Decision.OK, ConnectRequest.read(input, authority, auth))
        assertEquals(22, input.read())
    }

    private fun headers(input: InputStream): List<String> {
        val buffer = ByteArrayOutputStream()
        var suffix = 0
        while (buffer.size() < 16384) {
            val b = input.read()
            if (b < 0) throw EOFException("Fixture header")
            buffer.write(b)
            suffix = (suffix shl 8) or b
            if (suffix == 0x0d0a0d0a)
                return buffer.toString("US-ASCII").removeSuffix("\r\n\r\n").split("\r\n")
        }
        throw IOException("Fixture header too large")
    }

    @Test fun actualOkHttpTicketAndWebSocketPassThroughTwoPinnedOpaqueLanes(): Unit =
        tlsFixture { tls, pin, trusted, trust ->
            val loop = InetAddress.getLoopbackAddress()
            val mailbox = Mailbox()
            val host = "gateway.example.test"
            ServerSocket(0, 1, loop).use { controlListener ->
                Socket(loop, controlListener.localPort).use { phoneControl ->
                    controlListener.accept().use { puckControl ->
                        CompanionAuxiliary(puckControl, tls, mailbox).use { owner ->
                            val operation = owner.reserve(AuxKind.AI, host)
                            ApprovedGatewayProxy(operation).use { proxy ->
                                val localProxy = proxy.start()
                                val gateway = tls.serverSocketFactory.createServerSocket(0, 2, loop) as SSLServerSocket
                                gateway.use {
                                    gateway.soTimeout = 10000
                                    val gatewayTask = worker {
                                        repeat(2) { i ->
                                            (gateway.accept() as SSLSocket).use { server ->
                                                server.soTimeout = 10000
                                                server.startHandshake()
                                                val lines = headers(server.inputStream)
                                                val out = server.outputStream
                                                if (i == 0) {
                                                    assertTrue(lines.first().startsWith("POST /ticket HTTP/1.1"))
                                                    val content = lines.first { it.startsWith("Content-Length:", true) }.substringAfter(':').trim().toInt()
                                                    DataInputStream(server.inputStream).readFully(ByteArray(content))
                                                    val body = "{\"ticket\":\"synthetic-fixture\"}".toByteArray()
                                                    out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.size + "\r\nConnection: close\r\n\r\n").toByteArray())
                                                    out.write(body); out.flush()
                                                } else {
                                                    assertTrue(lines.first().startsWith("GET /realtime HTTP/1.1"))
                                                    val key = lines.first { it.startsWith("Sec-WebSocket-Key:", true) }.substringAfter(':').trim()
                                                    val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                                                        .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                                                    out.write(("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray())
                                                    val message = "{\"type\":\"synthetic\"}".toByteArray()
                                                    out.write(byteArrayOf(0x81.toByte(), message.size.toByte()))
                                                    out.write(message); out.flush()
                                                    // Wait for client to close/cancel without interpreting private bytes.
                                                    runCatching { while (server.inputStream.read() >= 0) Unit }
                                                }
                                            }
                                        }
                                    }
                                    val phoneTask = worker {
                                        val groupId = AtomicReference<UUID>()
                                        val bridges = ArrayList<FutureTask<Unit>>()
                                        repeat(2) { index ->
                                            val offer = awaitOffer(mailbox)
                                            assertEquals(index, offer.index)
                                            assertEquals(host, offer.gatewayHost)
                                            if (index == 0) groupId.set(offer.group) else assertEquals(groupId.get(), offer.group)
                                            val lane = Tls.client(pin).socketFactory.createSocket(loop, offer.port) as SSLSocket
                                            Tls.verifyPinned(lane, PairCode.generate(pin))
                                            val output = DataOutputStream(lane.outputStream)
                                            AuxHandshake.client(DataInputStream(lane.inputStream), output, offer.nonce)
                                            val remote = Socket(loop, gateway.localPort)
                                            output.writeByte(1); output.flush()
                                            bridges.add(worker { OpaqueTlsRelay.bridge(lane, remote) })
                                            // Wait for this exact offer to be removed before reading the next.
                                            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                                            while (mailbox.snapshot().any { (Wire.decode(it.bytes) as? Payload.Auxiliary)?.nonce == offer.nonce }) {
                                                check(System.nanoTime() < deadline)
                                                Thread.sleep(10)
                                            }
                                        }
                                        bridges.forEach { it.get(15, TimeUnit.SECONDS) }
                                    }
                                    val client = OkHttpClient.Builder().proxy(localProxy)
                                        .proxyAuthenticator { _, response ->
                                            if (response.request.header("Proxy-Authorization") != null) null
                                            else response.request.newBuilder().header("Proxy-Authorization", proxy.proxyAuthorization).build()
                                        }
                                        .sslSocketFactory(trusted.socketFactory, trust)
                                        .protocols(listOf(Protocol.HTTP_1_1))
                                        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                                        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                                        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
                                        .build()
                                    try {
                                        val request = Request.Builder().url("https://$host/ticket")
                                            .post("{}".toRequestBody("application/json".toMediaType())).build()
                                        client.newCall(request).execute().use {
                                            assertEquals(200, it.code)
                                            assertTrue(it.body!!.string().contains("synthetic-fixture"))
                                        }
                                        val arrived = CountDownLatch(1)
                                        val message = AtomicReference<String>()
                                        val failure = AtomicReference<Throwable>()
                                        val websocket = client.newWebSocket(Request.Builder().url("https://$host/realtime").build(),
                                            object : WebSocketListener() {
                                                override fun onMessage(webSocket: WebSocket, text: String) {
                                                    message.set(text); arrived.countDown()
                                                }
                                                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                                                    failure.set(t); arrived.countDown()
                                                }
                                            })
                                        try {
                                            assertTrue(arrived.await(10, TimeUnit.SECONDS))
                                            assertNull(failure.get())
                                            assertEquals("{\"type\":\"synthetic\"}", message.get())
                                        } finally { websocket.cancel() }
                                        phoneTask.get(15, TimeUnit.SECONDS)
                                        gatewayTask.get(15, TimeUnit.SECONDS)
                                    } finally {
                                        client.dispatcher.executorService.shutdownNow()
                                        client.connectionPool.evictAll()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
}
