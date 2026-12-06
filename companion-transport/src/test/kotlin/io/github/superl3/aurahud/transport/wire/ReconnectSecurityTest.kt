package io.github.superl3.aurahud.transport.wire

import io.github.superl3.aurahud.contract.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import org.junit.Assert.*
import org.junit.Test

class ReconnectSecurityTest {
    @Test fun lostAckResendsSameIdWithoutSecondDelivery() {
        val sender = Mailbox()
        val receiver = Mailbox()
        val secret = ByteArray(32) { 9 }
        assertTrue(sender.enqueue(Payload.Text(TextKind.MEMO, "synthetic")))
        val id = sender.snapshot().single().id
        var delivered = 0
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            fun connect(dropAck: Boolean) {
                val receive = FutureTask {
                    server.accept().use { socket ->
                        socket.soTimeout = 3000
                        val input = DataInputStream(socket.inputStream)
                        val output = DataOutputStream(socket.outputStream)
                        Wire.authenticateServer(input, output) { Wire.same(secret, it) }
                        val frame = Wire.read(input) as Wire.Frame.Data
                        assertEquals(id, frame.id)
                        assertTrue(receiver.accept(frame) { delivered++; true })
                        if (!dropAck) Wire.write(output, Wire.Frame.Ack(frame.id))
                    }
                }
                Thread(receive).apply { isDaemon = true; start() }
                Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                    socket.soTimeout = 3000
                    val input = DataInputStream(socket.inputStream)
                    val output = DataOutputStream(socket.outputStream)
                    Wire.authenticateClient(input, output, secret)
                    // Actual writer resends any still-unacknowledged message on a new session.
                    runCatching { WireSession(socket, input, output, sender) { false }.run() }
                }
                receive.get(5, TimeUnit.SECONDS)
            }
            connect(true)
            assertEquals(id, sender.snapshot().single().id)
            connect(false)
            assertTrue(sender.snapshot().isEmpty())
            assertEquals(1, delivered)
        }
    }

    @Test fun tlsPinMatchesOnlyApprovedCertificate() {
        // Ephemeral JVM keytool fixture; Android KeyStore itself is a device gate.
        val directory = Files.createTempDirectory("aurahud-tls-test").toFile()
        val store = File(directory, "fixture.p12")
        try {
            val executable = File(System.getProperty("java.home"), "bin/keytool").let {
                if (it.exists()) it else File(it.path + ".exe")
            }
            val password = "test-fixture-only".toCharArray()
            val process = ProcessBuilder(executable.absolutePath, "-genkeypair", "-alias", "fixture",
                "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA",
                "-dname", "CN=AuraHUD Unit Fixture", "-validity", "2", "-storetype", "PKCS12",
                "-keystore", store.absolutePath, "-storepass", String(password),
                "-keypass", String(password), "-noprompt").redirectErrorStream(true)
                .redirectOutput(File(directory, "keytool.txt")).start()
            try {
                assertTrue("keytool timed out", process.waitFor(20, TimeUnit.SECONDS))
                assertEquals(0, process.exitValue())
            } finally { if (process.isAlive) process.destroyForcibly() }
            val ks = KeyStore.getInstance("PKCS12")
            store.inputStream().use { ks.load(it, password) }
            val pin = Wire.fingerprint(ks.getCertificate("fixture").encoded)
            val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            km.init(ks, password)
            val context = SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
            fun handshake(expectedPin: ByteArray, accept: Boolean) {
                val code = PairCode.generate(expectedPin)
                val applicationAuthCount = java.util.concurrent.atomic.AtomicInteger()
                val server = context.serverSocketFactory.createServerSocket(0, 1, InetAddress.getLoopbackAddress()) as SSLServerSocket
                server.use {
                    server.soTimeout = 5000
                    val task = FutureTask {
                        runCatching {
                            (server.accept() as SSLSocket).use { socket ->
                                Tls.configure(socket)
                                socket.startHandshake()
                                Wire.authenticateServer(DataInputStream(socket.inputStream),
                                    DataOutputStream(socket.outputStream), snapshotProtocol = true) {
                                    applicationAuthCount.incrementAndGet()
                                    Wire.same(code.secret, it)
                                }
                            }
                        }.isSuccess
                    }
                    Thread(task).apply { isDaemon = true; start() }
                    val socket = Tls.client(expectedPin).socketFactory.createSocket(InetAddress.getLoopbackAddress(), server.localPort) as SSLSocket
                    socket.use {
                        if (accept) Tls.authenticatePhone(socket, code)
                        else assertThrows(SSLException::class.java) { Tls.authenticatePhone(socket, code) }
                    }
                    assertEquals(accept, task.get(10, TimeUnit.SECONDS))
                    assertEquals(if (accept) 1 else 0, applicationAuthCount.get())
                }
                code.secret.fill(0)
            }
            handshake(pin, true)
            val wrong = pin.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
            handshake(wrong, false)
        } finally { directory.deleteRecursively() }
    }
}
