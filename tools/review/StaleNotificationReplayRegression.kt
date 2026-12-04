package io.github.superl3.aurahud.transport.wire

import io.github.superl3.aurahud.contract.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/**
 * Production Wire/Mailbox/WireSession and real loopback sockets; no copied wire implementation.
 * Android callback boundary is an explicit scenario precondition, NOT executed Android code:
 * RelayListener.onNotificationRemoved removes its id then PhoneLink.send returns false while
 * DISCONNECTED, so no dismiss frame reaches Mailbox (E head 5066d95, lines 77-79 / 103-105).
 * A network fault closes the first connection before receiving the complete notification frame.
 * This differs from a lost ACK after receiver acceptance: that case is suppressed by dedup.
 */
class StaleNotificationReplayRegression {
    private val secret = ByteArray(32) { 7 } // Synthetic fixture only.
    private val synthetic = CompanionMessage.Notification(NotificationData(
        "synthetic-id", "Synthetic app", "Synthetic removed notification", null, 123,
        DataOrigin.DEVICE))

    private fun runConnection(sender: Mailbox, serverBody: (DataInputStream, DataOutputStream) -> Unit) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            listener.soTimeout = 3000
            val task = FutureTask {
                listener.accept().use { socket ->
                    // Production idle heartbeat is 8 s; keep the original replay assertions.
                    socket.soTimeout = 12000
                    val input = DataInputStream(socket.inputStream)
                    val output = DataOutputStream(socket.outputStream)
                    Wire.authenticateServer(input, output) { Wire.same(secret, it) }
                    serverBody(input, output)
                }
            }
            val thread = Thread(task, "synthetic-puck").apply { isDaemon = true; start() }
            Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { socket ->
                socket.soTimeout = 12000
                val input = DataInputStream(socket.inputStream)
                val output = DataOutputStream(socket.outputStream)
                Wire.authenticateClient(input, output, secret)
                // Receiver closes each bounded fixture session; production session observes EOF.
                runCatching { WireSession(socket, input, output, sender) { false }.run() }
            }
            task.get(15, TimeUnit.SECONDS)
            thread.join(1000)
            assertFalse("Fixture server thread leaked", thread.isAlive)
        }
    }

    private fun pendingAfterTruncatedDelivery(): Mailbox {
        val sender = Mailbox()
        assertTrue(sender.enqueue(Payload.Core(synthetic)))
        runConnection(sender) { input, _ ->
            // Read only the frame type, then break the connection. No notification is accepted,
            // so the receiving mailbox has no dedup entry for this message ID.
            assertEquals(1, input.readUnsignedByte())
        }
        assertEquals("Unacknowledged notification remains queued", 1, sender.snapshot().size)
        return sender
    }

    private fun reconnectSnapshot(sender: Mailbox): List<CompanionMessage> {
        val receiver = Mailbox()
        val accepted = mutableListOf<CompanionMessage>()
        runConnection(sender) { input, output ->
            var complete = false
            while (!complete) {
                when (val frame = Wire.read(input)) {
                    is Wire.Frame.Data -> {
                        assertTrue(receiver.accept(frame) { payload ->
                            if (payload is Payload.Core) accepted.add(payload.message)
                            true
                        })
                        Wire.write(output, Wire.Frame.Ack(frame.id))
                    }
                    Wire.Frame.Ping -> complete = true // Snapshot sent before this heartbeat.
                    is Wire.Frame.Ack -> error("Unexpected reverse acknowledgement")
                }
            }
        }
        return accepted
    }

    @Test fun removedWhileDisconnectedMustNotReappearAfterReconnect() {
        val sender = pendingAfterTruncatedDelivery()
        // Scenario input: onNotificationRemoved happened while DISCONNECTED. In production
        // PhoneLink.send rejects that event before mailbox.enqueue; ids has already been removed.
        // Nothing is queued for the deleted notification and active snapshot is now empty.
        val delivered = reconnectSnapshot(sender)
        assertTrue("Removed notification replayed after reconnect: ${delivered.size} message(s)",
            delivered.none { it is CompanionMessage.Notification && it.data.id == "synthetic-id" })
    }

    @Test fun droppingOldNotificationSnapshotBeforeReconnectPreventsReplay() {
        val sender = pendingAfterTruncatedDelivery()
        // Counterfactual control only, not a proposed generic text-delivery change: an empty
        // fresh notification snapshot replaces pending notifications on reconnection.
        sender.discardPending()
        assertTrue(reconnectSnapshot(sender).isEmpty())
    }
}
