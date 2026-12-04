package io.github.superl3.aurahud.transport.wire

import io.github.superl3.aurahud.contract.*
import java.io.*
import java.net.ServerSocket
import java.net.InetAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class WireTest {
    private fun notification() = Payload.Core(CompanionMessage.Notification(NotificationData(
        "opaque", "Demo", "테스트", "Sample", 42, DataOrigin.DEVICE)))
    @Test fun codeRoundTripAndWrongSecret() {
        val code = PairCode.generate(ByteArray(32) { 1 })
        val parsed = PairCode.parse(code.encode())
        assertTrue(Wire.same(code.pin, parsed.pin))
        assertTrue(Wire.same(code.secret, parsed.secret))
        assertFalse(Wire.same(code.secret, PairCode.generate(code.pin).secret))
        assertFalse(code.toString().contains(code.encode()))
        assertThrows(IllegalArgumentException::class.java) { PairCode.parse("AH1-") }
    }
    @Test fun notificationAndTextRoundTrip() {
        val n = (Wire.decode(Wire.encode(notification())) as Payload.Core).message as CompanionMessage.Notification
        assertEquals("테스트", n.data.title)
        assertEquals(DataOrigin.COMPANION, n.data.origin)
        val t = Wire.decode(Wire.encode(Payload.Text(TextKind.TELEPROMPTER, "한글\nEnglish"))) as Payload.Text
        assertEquals(TextKind.TELEPROMPTER, t.kind)
        assertEquals("한글\nEnglish", t.text)
    }
    @Test fun dashboardNullsAndDismiss() {
        val d = CompanionMessage.Dashboard(DashboardData(5, null, null, DataOrigin.DEVICE))
        val out = (Wire.decode(Wire.encode(Payload.Core(d))) as Payload.Core).message as CompanionMessage.Dashboard
        assertNull(out.data.batteryPercent)
        assertNull(out.data.notificationCount)
        val dismiss = CompanionMessage.DismissNotification("opaque")
        assertEquals(dismiss, (Wire.decode(Wire.encode(Payload.Core(dismiss))) as Payload.Core).message)
    }
    @Test fun malformedOversizeAndMockRejected() {
        assertThrows(IllegalArgumentException::class.java) { Wire.encode(Payload.Text(TextKind.MEMO, "a".repeat(4097))) }
        assertThrows(IllegalArgumentException::class.java) { Wire.encode(Payload.Core(CompanionMessage.Notification(FakeData.notification()))) }
        assertThrows(IOException::class.java) { Wire.decode(byteArrayOf(99)) }
        val valid = Wire.encode(notification())
        assertThrows(IllegalArgumentException::class.java) { Wire.decode(valid + byteArrayOf(0)) }
        val invalid = ByteArrayOutputStream().also {
            DataOutputStream(it).apply { writeByte(1); writeLong(0); writeLong(0); writeInt(Int.MAX_VALUE) }
        }
        assertThrows(IOException::class.java) { Wire.read(DataInputStream(ByteArrayInputStream(invalid.toByteArray()))) }
    }
    @Test fun serverRejectsWrongSecretBeforeAck() {
        val secret = ByteArray(32) { 3 }
        val output = ByteArrayOutputStream()
        val request = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(0x41554831); write(ByteArray(32)) } }
        assertThrows(IOException::class.java) {
            Wire.authenticateServer(DataInputStream(ByteArrayInputStream(request.toByteArray())), DataOutputStream(output)) {
                Wire.same(secret, it)
            }
        }
        assertEquals(0, output.size())
    }
    @Test fun duplicateAndRetryMailbox() {
        val sender = Mailbox(capacity = 1)
        val receiver = Mailbox()
        assertTrue(sender.enqueue(notification()))
        assertFalse(sender.enqueue(notification()))
        val frame = sender.snapshot().single()
        assertEquals(frame.id, sender.snapshot().single().id)
        var accepted = 0
        assertFalse(receiver.accept(frame) { false })
        assertTrue(receiver.accept(frame) { accepted++; true })
        assertTrue(receiver.accept(frame) { accepted++; true })
        assertEquals(1, accepted)
        sender.acknowledge(UUID.randomUUID())
        assertEquals(1, sender.snapshot().size)
        sender.acknowledge(frame.id)
        assertTrue(sender.snapshot().isEmpty())
        assertTrue(sender.enqueue(notification()))
        sender.discardPending()
        assertTrue(sender.snapshot().isEmpty())
    }
    // Loopback uses the actual framed protocol, not Android TLS or a device test.
    @Test fun loopbackBidirectionalAuthenticatedFrames() {
        val a = Mailbox()
        val b = Mailbox()
        val received = CountDownLatch(2)
        val calls = AtomicInteger(0)
        val secret = ByteArray(32) { 7 }
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val serverThread = Thread {
                server.accept().use { socket ->
                    socket.soTimeout = 3000
                    val input = DataInputStream(socket.inputStream)
                    val output = DataOutputStream(socket.outputStream)
                    Wire.authenticateServer(input, output) { Wire.same(secret, it) }
                    runCatching { WireSession(socket, input, output, a) {
                        calls.incrementAndGet(); received.countDown(); true
                    }.run() }
                }
            }.apply { isDaemon = true; start() }
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 3000
                val input = DataInputStream(socket.inputStream)
                val output = DataOutputStream(socket.outputStream)
                Wire.authenticateClient(input, output, secret)
                assertTrue(a.enqueue(notification()))
                assertTrue(b.enqueue(Payload.Text(TextKind.MEMO, "memo")))
                val clientThread = Thread {
                    runCatching { WireSession(socket, input, output, b) {
                        calls.incrementAndGet(); received.countDown(); true
                    }.run() }
                }.apply { isDaemon = true; start() }
                assertTrue(received.await(5, TimeUnit.SECONDS))
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while ((a.snapshot().isNotEmpty() || b.snapshot().isNotEmpty()) && System.nanoTime() < deadline) Thread.sleep(10)
                assertTrue(a.snapshot().isEmpty())
                assertTrue(b.snapshot().isEmpty())
                assertEquals(2, calls.get())
                socket.close()
                clientThread.join(1500)
                serverThread.join(1500)
            }
        }
    }
    @Test fun fakeTransportIsOfflineAndExplicitlyMock() = runTest {
        val fake = FakeCompanionTransport()
        assertTrue(fake.send(CompanionMessage.DismissNotification("x")) is ProviderResult.Unavailable)
        val result = fake.connect(CompanionPeer("phone")) as ProviderResult.Success
        assertEquals(DataOrigin.MOCK, result.origin)
        fake.disconnect()
        assertEquals(ConnectionState.DISCONNECTED, fake.connection.value)
    }
}
