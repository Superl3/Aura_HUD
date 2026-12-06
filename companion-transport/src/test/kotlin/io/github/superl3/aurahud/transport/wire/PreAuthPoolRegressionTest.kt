package io.github.superl3.aurahud.transport.wire

import java.io.*
import java.net.*
import java.nio.file.Files
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.*
import org.junit.Assert.*
import org.junit.Test

class PreAuthPoolRegressionTest {
    @Test fun slowUnauthenticatedTlsPeerDoesNotStarvePinnedPhone() {
        val directory = Files.createTempDirectory("aura-r2-preauth").toFile()
        try {
            val keytool = File(System.getProperty("java.home"), "bin/keytool").let {
                if (it.exists()) it else File(it.path + ".exe")
            }
            val store = File(directory, "fixture.p12")
            val password = "unit-fixture-only"
            val process = ProcessBuilder(keytool.absolutePath, "-genkeypair", "-alias", "fixture",
                "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA",
                "-dname", "CN=AuraHUD R2 Fixture", "-validity", "2", "-storetype", "PKCS12",
                "-keystore", store.absolutePath, "-storepass", password, "-keypass", password,
                "-noprompt").redirectErrorStream(true).redirectOutput(File(directory,"keytool.log")).start()
            try { assertTrue(process.waitFor(20,TimeUnit.SECONDS)); assertEquals(0,process.exitValue()) }
            finally { if(process.isAlive)process.destroyForcibly() }
            val ks = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it,password.toCharArray()) } }
            val code = PairCode.generate(Wire.fingerprint(ks.getCertificate("fixture").encoded))
            val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks,password.toCharArray()) }
            val tls = SSLContext.getInstance("TLS").apply { init(km.keyManagers,null,null) }
            val local = InetAddress.getByName("127.0.0.1")
            val other = InetAddress.getByName("127.0.0.2")
            (tls.serverSocketFactory.createServerSocket(0,4,local) as SSLServerSocket).use { server ->
                server.soTimeout=5000
                // Real pinned TLS transport: an AUH3 phone is explicitly rejected
                // before secret approval, and cannot create an authenticated winner.
                val rejected = java.util.concurrent.FutureTask {
                    (server.accept() as SSLSocket).use { old ->
                        Tls.configure(old); old.startHandshake()
                        val failure = assertThrows(ProtocolNegotiationException::class.java) {
                            Wire.authenticateServer(DataInputStream(old.inputStream),DataOutputStream(old.outputStream),
                                auxiliaryProtocol=true) { fail("old secret reached approval");false }
                        }
                        assertEquals(CompanionProtocolNotice.INCOMPATIBLE,failure.notice)
                    }
                }
                Thread(rejected,"AuraOldProtocolFixture").apply { isDaemon=true;start() }
                (Tls.client(code.pin).socketFactory.createSocket(local,server.localPort) as SSLSocket).use { old ->
                    Tls.verifyPinned(old,code)
                    val out=DataOutputStream(old.outputStream)
                    out.writeInt(0x41554833);out.write(code.secret);out.flush()
                    assertEquals(Wire.VERSION_REJECTED,DataInputStream(old.inputStream).readInt())
                }
                rejected.get(5,TimeUnit.SECONDS)
                PreAuthPool<Unit>(deadlineMillis=8000).use { pool ->
                    fun submit():Boolean {
                        val s=server.accept() as SSLSocket
                        return pool.submit(s) { raw ->
                            val candidate=raw as SSLSocket
                            Tls.configure(candidate);candidate.startHandshake()
                            Wire.authenticateServer(DataInputStream(candidate.inputStream),DataOutputStream(candidate.outputStream),auxiliaryProtocol=true) {
                                Wire.same(it,code.secret)&&pool.claim(candidate)
                            }
                        }
                    }
                    Socket().use { slow ->
                        slow.bind(InetSocketAddress(other,0));slow.connect(InetSocketAddress(local,server.localPort))
                        assertTrue(submit())
                        Socket().use { duplicate ->
                            duplicate.bind(InetSocketAddress(other,0));duplicate.connect(InetSocketAddress(local,server.localPort))
                            assertFalse("per-source preauth limit",submit())
                        }
                        val client = Tls.client(code.pin).socketFactory.createSocket(local,server.localPort) as SSLSocket
                        client.use {
                            assertTrue(submit())
                            Tls.authenticatePhone(client,code,auxiliaryProtocol=true)
                            var accepted: Pair<Socket,Unit>?=null
                            val until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3)
                            while(accepted==null&&System.nanoTime()<until){accepted=pool.take();if(accepted==null)Thread.sleep(10)}
                            assertNotNull("authenticated client must win before slow client's timeout",accepted)
                            accepted!!.first.use { winner -> assertEquals(local,winner.inetAddress) }
                            slow.soTimeout=3000
                            // A TLS fatal alert may precede EOF. Drain a bounded amount and
                            // require actual transport close, not a particular first byte.
                            try {
                                var bytes=0
                                while(slow.inputStream.read()!=-1)assertTrue("unexpected data",++bytes<=1024)
                            } catch (_:SocketException) {}
                        }
                    }
                }
            }
            code.secret.fill(0)
        } finally { directory.deleteRecursively() }
    }

    @Test fun absoluteDeadlineAndCloseCancelPendingHandshake() {
        val loop=InetAddress.getLoopbackAddress()
        ServerSocket(0,4,loop).use { server ->
            PreAuthPool<Unit>(deadlineMillis=200).use { pool ->
                Socket(loop,server.localPort).use { client ->
                    val serverSide=server.accept()
                    assertTrue(pool.submit(serverSide){ it.inputStream.read();Unit })
                    client.soTimeout=3000
                    try { assertEquals(-1,client.inputStream.read()) } catch(_:SocketException) {}
                    assertFalse(pool.claim(serverSide));assertNull(pool.take())
                }
            }
            PreAuthPool<Unit>().use { pool ->
                Socket(loop,server.localPort).use { client ->
                    val serverSide=server.accept()
                    assertTrue(pool.submit(serverSide){ it.inputStream.read();Unit })
                    pool.close();client.soTimeout=3000
                    try { assertEquals(-1,client.inputStream.read()) } catch(_:SocketException) {}
                    assertFalse(pool.claim(serverSide));assertNull(pool.take())
                }
            }
        }
    }
}
