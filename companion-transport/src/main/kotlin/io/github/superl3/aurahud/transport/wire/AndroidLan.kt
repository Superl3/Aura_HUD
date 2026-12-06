package io.github.superl3.aurahud.transport.wire

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.*
import javax.security.auth.x500.X500Principal

internal class SecretVault(context: Context, private val alias: String) {
    private val prefs = context.getSharedPreferences(alias, Context.MODE_PRIVATE)
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(): SecretKey {
        val ks = store()
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized fun save(value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        require(cipher.iv.size == 12)
        val encrypted = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("sealed", Base64.getEncoder().encodeToString(encrypted)).commit())
    }
    fun hasSaved(): Boolean = prefs.contains("sealed")
    @Synchronized fun load(): String? {
        val value = prefs.getString("sealed", null) ?: return null
        val bytes = Base64.getDecoder().decode(value)
        require(bytes.size in 29..4096)
        val k = store().getKey(alias, null) as? SecretKey ?: throw IOException("Credential unavailable")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
    @Synchronized fun clear() {
        store().deleteEntry(alias)
        check(prefs.edit().clear().commit())
    }
}

internal fun selectIdentityAlias(freshAlias: String, expectedPin: ByteArray?, available: Map<String, ByteArray>): String? =
    if (expectedPin == null) freshAlias.takeIf { available.containsKey(it) }
    else available.entries.singleOrNull { Wire.same(expectedPin, it.value) }?.key

private class SingleServerIdentity(
    private val alias: String,
    private val key: java.security.PrivateKey,
    private val chain: Array<X509Certificate>
) : X509ExtendedKeyManager() {
    private fun server(keyType: String?): String? = alias.takeIf { keyType == key.algorithm }
    override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? =
        server(keyType)?.let { arrayOf(it) }
    override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?): String? = server(keyType)
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, engine: SSLEngine?): String? = server(keyType)
    override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? = null
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?): String? = null
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, engine: SSLEngine?): String? = null
    override fun getCertificateChain(requested: String?): Array<X509Certificate>? = chain.copyOf().takeIf { requested == alias }
    override fun getPrivateKey(requested: String?): java.security.PrivateKey? = key.takeIf { requested == alias }
}

internal object Tls {
    private const val LEGACY_ALIAS = "aurahud.puck.tls.v1"
    private const val RSA_RAW_ALIAS = "aurahud.puck.tls.v2"
    private const val ALIAS = "aurahud.puck.tls.v3"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** Fresh enrollment may create v3 (EC P-256). A saved pin can only select its existing identity. */
    @Synchronized fun identity(expectedPin: ByteArray? = null): Pair<SSLContext, ByteArray> {
        val ks = store()
        if (expectedPin == null && !ks.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
                    // Conscrypt signs a digest it has already constructed (raw signing).
                    // Keep the key in AndroidKeyStore; do not weaken certificate pinning.
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(X500Principal("CN=AuraHUD Puck"))
                    .setCertificateNotBefore(Date(System.currentTimeMillis() - 86_400_000))
                    .setCertificateNotAfter(Date(System.currentTimeMillis() + 315_360_000_000L))
                    .build())
            }.generateKeyPair()
        }
        val loaded = store()
        val available = listOf(ALIAS, RSA_RAW_ALIAS, LEGACY_ALIAS).mapNotNull { alias ->
            (loaded.getCertificate(alias) as? X509Certificate)?.let { alias to Wire.fingerprint(it.encoded) }
        }.toMap()
        val selected = selectIdentityAlias(ALIAS, expectedPin, available)
            ?: throw IOException("Pinned TLS identity unavailable")
        val chain = loaded.getCertificateChain(selected)?.map { it as X509Certificate }?.toTypedArray()
            ?: throw IOException("Certificate unavailable")
        require(chain.isNotEmpty())
        val key = loaded.getKey(selected, null) as? java.security.PrivateKey
            ?: throw IOException("TLS signing key unavailable")
        val pin = Wire.fingerprint(chain.first().encoded)
        // Explicit alias selection avoids presenting a legacy certificate when multiple keys exist.
        val manager = SingleServerIdentity(selected, key, chain)
        val ctx = SSLContext.getInstance("TLS").apply { init(arrayOf<KeyManager>(manager), null, null) }
        return ctx to pin
    }
    @Synchronized fun clearIdentity() {
        val ks = store()
        var failure: Exception? = null
        for (alias in listOf(ALIAS, RSA_RAW_ALIAS, LEGACY_ALIAS)) {
            try { ks.deleteEntry(alias) } catch (e: Exception) { failure = e }
        }
        failure?.let { throw it }
    }
    fun client(pin: ByteArray): SSLContext {
        require(pin.size == 32)
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Client certificate not accepted")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val cert = chain?.firstOrNull() ?: throw CertificateException("No certificate")
                cert.checkValidity()
                if (!Wire.same(pin, Wire.fingerprint(cert.encoded))) throw CertificateException("Pin mismatch")
            }
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trust), null) }
    }
    /** The production phone path must complete pinned TLS before it can write the secret. */
    fun authenticatePhone(socket: SSLSocket, code: PairCode, auxiliaryProtocol: Boolean = false): Pair<DataInputStream, DataOutputStream> {
        verifyPinned(socket, code)
        val input = DataInputStream(socket.inputStream)
        val output = DataOutputStream(socket.outputStream)
        Wire.authenticateClient(input, output, code.secret, snapshotProtocol = true, auxiliaryProtocol = auxiliaryProtocol)
        return input to output
    }
    fun verifyPinned(socket: SSLSocket, code: PairCode) {
        configure(socket)
        socket.startHandshake()
        val cert = socket.session.peerCertificates.firstOrNull() ?: throw CertificateException("No certificate")
        if (!Wire.same(code.pin, Wire.fingerprint(cert.encoded))) throw CertificateException("Pin mismatch")
    }
    fun configure(socket: SSLSocket) {
        socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
        socket.enabledCipherSuites = socket.enabledCipherSuites.filterNot { it.startsWith("TLS_RSA_") || it.startsWith("SSL_RSA_") }.toTypedArray()
        socket.soTimeout = 8000
    }
}

internal data class LanEndpoint(val name: String, val address: Inet4Address, val port: Int)
internal fun orderCandidates(candidates: List<LanEndpoint>, hint: String?): List<LanEndpoint> =
    candidates.distinctBy { it.address to it.port }.sortedBy { if (it.name == hint) 0 else 1 }

internal class LanConnectionFailure(val phase: String, cause: Exception) :
    IOException(phase, cause) {
    val diagnostic: String get() = phase + "/" + (cause?.javaClass?.simpleName ?: "Unknown")
}
internal object Lan {
    fun wifi(context: Context): Pair<Network, Inet4Address>? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val requested = io.github.superl3.puckbridge.BridgeLink.privateWifiNetwork(context)
        // An explicit direct request is local-only. Do not fall back to home Wi-Fi while
        // waiting for the exact group. The Network object also covers secondary STA.
        val visible = if (io.github.superl3.puckbridge.BridgeLink.privateWifiRequested()) listOfNotNull(requested)
            else manager.allNetworks.toList()
        val candidates = visible.filter { network ->
            val caps = manager.getNetworkCapabilities(network)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        // Prefer the provisioned private group when present; otherwise ordinary Wi-Fi remains usable.
        val ordered = candidates.sortedByDescending {
            io.github.superl3.puckbridge.BridgeLink.matchesWifi(context, it)
        }
        for (network in ordered) {
            val address = manager.getLinkProperties(network)?.linkAddresses?.map { it.address }
                ?.filterIsInstance<Inet4Address>()?.firstOrNull { local(it) } ?: continue
            return network to address
        }
        return null
    }
    /** Direct unbound sockets use the default route; other validated networks are not evidence. */
    fun defaultInternetValidated(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    /** Phone egress is explicitly bound to the selected network; advisory, not provider reachability. */
    fun internet(context: Context): Network? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
        fun validated(network: Network): Boolean {
            val caps = manager.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        return manager.activeNetwork?.takeIf { validated(it) }
            ?: manager.allNetworks.firstOrNull { validated(it) }
    }
    fun local(address: InetAddress): Boolean = privateIpv4(address)

    /** Use Android Network binding where exposed; a phone acting as P2P group owner/hotspot
     * may expose an interface address but no app-visible Network. In that case try a unique
     * on-link private interface with explicit source binding. Never alter process routing.
     * This is a candidate local path, not a claim of OEM SoftAP or Wi-Fi Direct support.
     */
    fun connect(context: Context, endpoint: LanEndpoint, code: PairCode,
        source: Inet4Address? = null, opening: (Socket) -> Boolean): SSLSocket {
        require(local(endpoint.address) && endpoint.port in 1..65535)
        var phase = "ROUTE_LOOKUP"
        var plain: Socket? = null
        try {
            val manager = context.getSystemService(ConnectivityManager::class.java)
                ?: throw IOException("Network unavailable")
            val exposed = manager.allNetworks.flatMap { network ->
                val caps = manager.getNetworkCapabilities(network)
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true &&
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) != true) emptyList()
                else manager.getLinkProperties(network)?.linkAddresses.orEmpty().mapNotNull {
                    val address = it.address as? Inet4Address ?: return@mapNotNull null
                    LocalIpv4(address, it.prefixLength, network)
                }
            }
            val route = selectLocalIpv4(exposed, endpoint.address, source)
            fun interfaceSource(): Inet4Address {
                phase = "INTERFACE_LOOKUP"
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .filter { it.isUp && !it.isLoopback }.flatMap { iface ->
                        iface.interfaceAddresses.mapNotNull {
                            val address = it.address as? Inet4Address ?: return@mapNotNull null
                            LocalIpv4(address, it.networkPrefixLength.toInt(), iface.name)
                        }
                    }
                return selectLocalIpv4(interfaces, endpoint.address, source)?.address
                    ?: throw IOException("On-link LAN unavailable")
            }
            val localAddress: Inet4Address
            var networkBound = false
            if (route != null) {
                localAddress = route.address
                phase = "NETWORK_SOCKET"
                plain = try {
                    route.route.socketFactory.createSocket().also { networkBound = true }
                } catch (e: java.net.SocketException) {
                    // Some P2P group-owner networks are enumerated but not usable by
                    // Network.bindSocket (OEM netd policy). Only a captured, exact
                    // on-link source may use the ordinary explicitly bound socket.
                    if (source == null || source != localAddress || interfaceSource() != source) throw e
                    phase = "LOCAL_SOCKET"
                    Socket()
                }
            } else {
                if (exposed.any { selectLocalIpv4(listOf(it), endpoint.address, source) != null })
                    throw IOException("Ambiguous LAN route")
                localAddress = interfaceSource()
                phase = "LOCAL_SOCKET"
                plain = Socket()
            }
            phase = "OPENING_GATE"
            if (!opening(plain)) throw IOException("Connection cancelled")
            phase = if (networkBound) "NETWORK_BIND" else "LOCAL_BIND"
            plain.bind(InetSocketAddress(localAddress, 0))
            phase = if (networkBound) "NETWORK_CONNECT" else "LOCAL_CONNECT"
            plain.connect(InetSocketAddress(endpoint.address, endpoint.port), 4000)
            phase = "SOURCE_CHECK"
            if (plain.localAddress != localAddress) throw IOException("LAN source changed")
            phase = "TLS_LAYER"
            return Tls.client(code.pin).socketFactory.createSocket(
                plain, endpoint.address.hostAddress, endpoint.port, true) as SSLSocket
        } catch (e: Exception) {
            runCatching { plain?.close() }
            throw LanConnectionFailure(phase, e)
        }
    }
    @Suppress("DEPRECATION")
    fun discover(context: Context, name: String? = null, timeoutMs: Long = 5000): List<LanEndpoint> {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return emptyList()
        val queue = LinkedBlockingQueue<NsdServiceInfo>(32)
        val results = LinkedHashMap<String, LanEndpoint>()
        val start = CountDownLatch(1)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) { start.countDown() }
            override fun onDiscoveryStopped(serviceType: String) { start.countDown() }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { start.countDown() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                // Discovery name is only a hint. Android may rename a registered instance.
                queue.offer(info)
            }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
        }
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        // Old Android versions require a temporary multicast lock while discovering.
        val lock = if (Build.VERSION.SDK_INT < 33) wifi?.createMulticastLock("AuraHUD-discovery") else null
        try {
            lock?.acquire()
            nsd.discoverServices(Wire.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            start.await(1000, TimeUnit.MILLISECONDS)
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            while (System.nanoTime() < deadline && results.size < 16) {
                val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()).coerceAtLeast(1)
                val info = queue.poll(remaining, TimeUnit.MILLISECONDS) ?: break
                val resolved = LinkedBlockingQueue<NsdServiceInfo>(1)
                val done = CountDownLatch(1)
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { done.countDown() }
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) { resolved.offer(serviceInfo); done.countDown() }
                })
                if (!done.await(remaining.coerceAtMost(2500), TimeUnit.MILLISECONDS)) break
                val service = resolved.poll() ?: continue
                val address = service.host as? Inet4Address ?: continue
                if (!local(address) || service.port !in 1..65535) continue
                results["${address.hostAddress}:${service.port}"] = LanEndpoint(service.serviceName, address, service.port)
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
        return orderCandidates(results.values.toList(), name)
    }
}
