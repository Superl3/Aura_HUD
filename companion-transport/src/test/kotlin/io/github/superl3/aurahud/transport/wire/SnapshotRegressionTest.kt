package io.github.superl3.aurahud.transport.wire

import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** Production AUH2 frames, publisher, mailbox and authenticated inbox over loopback.
 * Android notification source and TLS/Keystore/NSD device callbacks are separate gates. */
class SnapshotRegressionTest {
    private val secret = ByteArray(32) { 7 }
    private fun item(id: String, origin: DataOrigin = DataOrigin.DEVICE) =
        NotificationData(id, "Synthetic", "Fixture", null, 123, origin)
    private fun snapshot(revision: Long, vararg ids: String): Payload =
        Wire.decode(Wire.encode(Payload.Snapshot(revision, ids.map { item(it) })))
    private fun connect(sender: Mailbox, body: (DataInputStream, DataOutputStream) -> Unit) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            listener.soTimeout = 3000
            val task = FutureTask {
                listener.accept().use { socket ->
                    socket.soTimeout = 3000
                    val input = DataInputStream(socket.inputStream)
                    val output = DataOutputStream(socket.outputStream)
                    Wire.authenticateServer(input, output, snapshotProtocol = true) { Wire.same(secret, it) }
                    body(input, output)
                }
            }
            val server = Thread(task).apply { isDaemon = true; start() }
            Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { socket ->
                socket.soTimeout = 3000
                val input = DataInputStream(socket.inputStream)
                val output = DataOutputStream(socket.outputStream)
                Wire.authenticateClient(input, output, secret, snapshotProtocol = true)
                runCatching { WireSession(socket, input, output, sender) { false }.run() }
            }
            task.get(5, TimeUnit.SECONDS)
            server.join(1000)
            assertFalse(server.isAlive)
        }
    }
    @Test fun incompleteSnapshotThenOfflineRemovalReconnectsWithAuthoritativeEmpty() {
        val oldSender = Mailbox()
        SnapshotPublisher(oldSender).publish(listOf(item("removed")))
        val inbox = AuthenticatedInbox()
        val old = inbox.begin()
        connect(oldSender) { input, _ ->
            // First data frame was incomplete at the receiver, NOT lost ACK after acceptance.
            assertEquals(1, input.readUnsignedByte())
            // Close before id, length or payload are consumed.
        }
        assertNull(inbox.state.value.notifications)
        assertEquals(1, oldSender.snapshot().size)
        assertTrue(inbox.end(old, ConnectionState.CONNECTING))
        assertNull(inbox.state.value.generation)
        // Source precondition: the user removed the notification while offline.
        // Production PhoneLink makes a fresh publisher/mailbox and queries current source.
        val newSender = Mailbox()
        SnapshotPublisher(newSender).publish(emptyList())
        val current = inbox.begin()
        assertNotSame(old, current)
        val receiver = Mailbox()
        connect(newSender) { input, output ->
            val data = Wire.read(input) as Wire.Frame.Data
            assertTrue(receiver.accept(data) { inbox.receive(current, it) })
            Wire.write(output, Wire.Frame.Ack(data.id))
            // ACK must be consumed when the peer closes immediately.
        }
        assertEquals(emptyList<NotificationData>(), inbox.state.value.notifications)
        assertEquals(1L, inbox.state.value.revision)
        assertTrue(newSender.snapshot().isEmpty())
        assertFalse(inbox.receive(old, snapshot(99, "removed")))
        assertFalse(inbox.end(old, ConnectionState.DISCONNECTED))
        assertEquals(emptyList<NotificationData>(), inbox.state.value.notifications)
    }

    @Test fun coalescedSnapshotAndDelayedOlderRevisionDoNotResurrectRemovedItem() {
        val mailbox = Mailbox()
        val publisher = SnapshotPublisher(mailbox)
        publisher.publish(listOf(item("a")))
        val older = mailbox.snapshot().single()
        publisher.publish(listOf(item("a"), item("b")))
        publisher.publish(listOf(item("b")))
        val newer = mailbox.snapshot().single()
        assertNotEquals(older.id, newer.id)
        mailbox.acknowledge(older.id) // late ACK cannot remove a replacement slot
        assertEquals(newer.id, mailbox.snapshot().single().id)
        val inbox = AuthenticatedInbox()
        val gen = inbox.begin()
        val receiver = Mailbox()
        assertTrue(receiver.accept(newer) { inbox.receive(gen, it) })
        val observed = inbox.state.value
        assertEquals(listOf("b"), observed.notifications!!.map { it.id })
        assertTrue(receiver.accept(older) { inbox.receive(gen, it) })
        assertEquals(observed, inbox.state.value)
        publisher.publish(emptyList())
        assertTrue(receiver.accept(mailbox.snapshot().single()) { inbox.receive(gen, it) })
        assertEquals(emptyList<NotificationData>(), inbox.state.value.notifications)
        assertFalse(inbox.state.value.accepts(observed))
        assertTrue(inbox.state.value.accepts(inbox.state.value))
    }

    @Test fun permissionPolicyForgetAndReplacementInvalidateAllOldData() = runTest {
        val inbox = AuthenticatedInbox()
        val first = inbox.begin()
        assertTrue(inbox.receive(first, snapshot(1, "private")))
        val dashboard = Payload.Core(CompanionMessage.Dashboard(DashboardData(
            123, 83, 1, DataOrigin.COMPANION)))
        assertTrue(inbox.receive(first, dashboard))
        val displayed = inbox.state.value
        assertEquals(2L, displayed.revision)
        assertEquals(83, displayed.dashboard!!.batteryPercent)
        assertNull(displayed.dashboard!!.notificationCount)
        assertTrue(inbox.receive(first, Payload.Text(TextKind.MEMO, "dequeued")))
        val dequeued = inbox.imports.first()
        assertTrue(inbox.receive(first, Payload.Text(TextKind.TELEPROMPTER, "still queued")))
        assertTrue(inbox.acceptsImport(dequeued))
        // Policy/access revoke closes the socket, exactly the same invalidation as disconnect.
        assertTrue(inbox.end(first, ConnectionState.CONNECTING))
        assertNull(inbox.state.value.notifications)
        assertNull(inbox.state.value.dashboard)
        assertFalse(inbox.approve(dequeued))
        assertFalse(inbox.state.value.accepts(displayed))
        val next = inbox.begin()
        assertFalse(inbox.receive(first, Payload.Text(TextKind.MEMO, "late callback")))
        assertFalse(inbox.end(first, ConnectionState.DISCONNECTED))
        assertTrue(inbox.receive(next, snapshot(1)))
        assertEquals(emptyList<NotificationData>(), inbox.state.value.notifications)
        assertTrue(inbox.receive(next, Payload.Text(TextKind.TELEPROMPTER, "new")))
        val fresh = inbox.imports.first()
        assertSame(next, fresh.generation)
        assertEquals("new", fresh.value.text) // old queued item was removed
        assertTrue(inbox.approve(fresh))
        assertFalse(inbox.approve(fresh))
        inbox.reset(ConnectionState.DISCONNECTED) // explicit forget/close
        assertFalse(inbox.state.value.accepts(fresh))
        val replacement = inbox.begin()
        assertNotSame(next, replacement)
        assertFalse(inbox.receive(next, dashboard))
        assertNull(inbox.state.value.dashboard)
    }

    @Test fun snapshotSlotIndependentFromFullTextQueueAndEmptyFirstIsSent() {
        val mailbox = Mailbox(capacity = 1)
        assertTrue(mailbox.enqueue(Payload.Text(TextKind.MEMO, "text")))
        assertFalse(mailbox.enqueue(Payload.Text(TextKind.MEMO, "queue full")))
        val publisher = SnapshotPublisher(mailbox)
        publisher.publish(emptyList())
        publisher.dashboard(71, 1)
        val frames = mailbox.snapshot()
        assertEquals(3, frames.size)
        val snapshot = Wire.decode(frames.first().bytes) as Payload.Snapshot
        assertEquals(1L, snapshot.revision)
        assertTrue(snapshot.items.isEmpty())
        publisher.publish(emptyList()) // no redundant payload
        assertEquals(frames.first().id, mailbox.snapshot().first().id)
    }

    @Test fun duplicateTextFrameCannotCreateSecondPreviewAndOldPreviewCannotApprove() = runTest {
        val inbox = AuthenticatedInbox()
        val generation = inbox.begin()
        val receiver = Mailbox(history = 2)
        val frame = Wire.Frame.Data(OrderedIds().next(), Wire.encode(Payload.Text(TextKind.MEMO, "once")))
        assertTrue(receiver.accept(frame) { inbox.receive(generation, it) })
        val delivery = inbox.imports.first()
        assertTrue(inbox.approve(delivery))
        // Churn snapshot dedup history. Text IDs have a separate constant-space high-water mark.
        for (rev in 1L..5L) {
            assertTrue(receiver.accept(Wire.Frame.Data(UUID.randomUUID(), Wire.encode(Payload.Snapshot(rev, emptyList())))) {
                inbox.receive(generation, it)
            })
        }
        assertTrue(receiver.accept(frame) { fail("duplicate reached inbox"); false })
        assertFalse(inbox.approve(delivery))
        assertFalse(inbox.receive(generation, Payload.Text(TextKind.MEMO, "x".repeat(4097))))
        inbox.reset(ConnectionState.DISCONNECTED)
        assertFalse(inbox.approve(delivery))
    }

    @Test fun legacyDeltasAndWrongProtocolRejected() {
        val inbox = AuthenticatedInbox()
        val generation = inbox.begin()
        assertFalse(inbox.receive(generation, Payload.Core(CompanionMessage.Notification(item("old", DataOrigin.COMPANION)))))
        assertNull(inbox.state.value.notifications)
        val request = java.io.ByteArrayOutputStream()
        DataOutputStream(request).apply { writeInt(0x41554831); write(secret) }
        val reply = java.io.ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            Wire.authenticateServer(DataInputStream(request.toByteArray().inputStream()), DataOutputStream(reply), snapshotProtocol = true) {
                fail("legacy secret processed"); false
            }
        }
        assertEquals(0, reply.size())
    }

    @Test fun snapshotBoundsAndOriginAreEnforced() {
        val largest = List(Wire.MAX_NOTIFICATIONS) { i ->
            NotificationData("id-$i", "한".repeat(256), "한".repeat(512), "한".repeat(2048),
                0, DataOrigin.DEVICE)
        }
        val bytes = Wire.encode(Payload.Snapshot(1, largest))
        assertTrue(bytes.size <= 256 * 1024)
        assertEquals(Wire.MAX_NOTIFICATIONS, (Wire.decode(bytes) as Payload.Snapshot).items.size)
        assertThrows(IllegalArgumentException::class.java) {
            Wire.encode(Payload.Snapshot(1, largest + item("extra")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Wire.encode(Payload.Snapshot(1, listOf(item("dup"), item("dup"))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Wire.encode(Payload.Snapshot(1, listOf(item("mock", DataOrigin.MOCK))))
        }
    }

    @Test fun nsdCollisionAndActualRenameRemainCandidatesNotIdentity() {
        val address = InetAddress.getByName("192.168.0.3") as Inet4Address
        val other = InetAddress.getByName("192.168.0.4") as Inet4Address
        val hint = "AuraHUD-123"
        val impostor = LanEndpoint(hint, other, 3333)
        val renamed = LanEndpoint("AuraHUD-123 (2)", address, 4444)
        val changed = LanEndpoint("Changed registration", address, 5555)
        val candidates = orderCandidates(listOf(renamed, impostor, changed, renamed), hint)
        assertEquals(listOf(impostor, renamed, changed), candidates)
        // Android chooses actual name; production authenticates every candidate by pin, not name.
        assertEquals(listOf(changed), orderCandidates(listOf(changed), hint))
    }
}
