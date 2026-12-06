package id.berkahtigaputeri.basicpos.data.multiterminal

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import android.os.Build
import android.os.ext.SdkExtensions
import android.util.Log
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustDecision
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustReceipt
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Foreground-only same-Wi-Fi trust snapshot distribution.
 *
 * NSD is a locator only. Every connection is mutually authenticated with the terminal's
 * Android-Keystore P-256 key and pinned against the last issuer-signed same-store roster.
 * The website remains the issuer; this component cannot create or extend a trust snapshot.
 */
class LocalRevocationLanCoordinator(
    context: Context,
    private val enrollmentManager: DeviceEnrollmentManager,
    private val replayRepository: DeviceCommandReplayRepository
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    private val nsd = appContext.getSystemService(NsdManager::class.java)
    private val wifiManager = appContext.getSystemService(WifiManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val networkMutex = Mutex()
    private val inboundSemaphore = Semaphore(MAX_CONCURRENT_CONNECTIONS)
    private val resolvedPeers = ConcurrentHashMap<String, NsdServiceInfo>()
    private val lastSentSnapshotByPeer = ConcurrentHashMap<String, String>()
    private val lastSnapshotRequestElapsedByPeer = ConcurrentHashMap<String, Long>()
    private val stateLock = Any()

    @Volatile private var started = false
    @Volatile private var currentIdentity: LocalTransportIdentity? = null
    @Volatile private var currentNetworkKey: String? = null
    @Volatile private var currentKeyAlias: String? = null
    @Volatile private var currentDeviceId: String? = null
    @Volatile private var serverSocket: SSLServerSocket? = null
    @Volatile private var acceptJob: Job? = null
    @Volatile private var startJob: Job? = null
    @Volatile private var pollJob: Job? = null
    @Volatile private var registrationListener: NsdManager.RegistrationListener? = null
    @Volatile private var discoveryListener: NsdManager.DiscoveryListener? = null
    @Volatile private var actualServiceName: String? = null
    @Volatile private var multicastLock: WifiManager.MulticastLock? = null

    private val serviceName = "BerkahPOS-LAN-" + UUID.randomUUID().toString().take(8)

    /** Called by the visible POS screen lifecycle only; this is not a background service. */
    fun start() {
        synchronized(stateLock) {
            if (started) return
            started = true
        }
        startJob = scope.launch {
            try {
                enrollmentManager.restoreDurableTrustSnapshot()
                if (!started) return@launch
                try {
                    enrollmentManager.refreshStatus()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Initial HTTPS trust refresh failed; using the bounded durable LAN anchor.", error)
                }
                if (!started) return@launch
                refreshIdentityAndNetwork()
                if (!started) return@launch
                val identity = currentIdentity
                if (identity != null) {
                    val trustedNow = identity.trustSnapshot.issuedAtEpochSeconds +
                        ((SystemClock.elapsedRealtime() - identity.receivedElapsedRealtimeMillis)
                            .coerceAtLeast(0L) / 1000L)
                    runCatching { replayRepository.pruneExpiredInbox(trustedNow) }
                        .onFailure { Log.w(TAG, "Durable replay receipt cleanup failed; no receipts were removed.", it) }
                }
                if (!started) return@launch
                pollJob = launch {
                    while (isActive && started) {
                        delay(POLL_INTERVAL_MILLIS)
                        if (!started) break
                        try {
                            enrollmentManager.refreshStatus()
                            if (!started) break
                            refreshIdentityAndNetwork()
                            if (!started) break
                            synchronizeKnownPeers()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.w(TAG, "Foreground trust refresh failed; current lease remains fail-closed.", error)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Local trust distribution could not start.", error)
            }
        }
    }

    fun stop() {
        synchronized(stateLock) {
            if (!started) return
            started = false
        }
        startJob?.cancel()
        startJob = null
        pollJob?.cancel()
        pollJob = null
        // Close the listener synchronously so no new LAN session is accepted after ON_STOP.
        runCatching { serverSocket?.close() }
        acceptJob?.cancel()
        scope.launch {
            networkMutex.withLock {
                if (!started) {
                    stopNetworkServicesLocked()
                    currentIdentity = null
                }
            }
        }
    }

    override fun close() {
        synchronized(stateLock) { started = false }
        startJob?.cancel()
        startJob = null
        pollJob?.cancel()
        pollJob = null
        runCatching { serverSocket?.close() }
        acceptJob?.cancel()
        scope.launch {
            networkMutex.withLock {
                stopNetworkServicesLocked()
                currentIdentity = null
            }
            scope.cancel()
        }
    }

    private suspend fun refreshIdentityAndNetwork() {
        if (!started) return
        val identity = enrollmentManager.localTransportIdentity()
        if (!started) return
        currentIdentity = identity
        if (identity == null) {
            stopNetworkServices()
            return
        }
        val binding = activeWifiBinding()
        if (!started) return
        if (binding == null) {
            stopNetworkServices()
            return
        }
        val identityChanged =
            currentKeyAlias != identity.keyAlias || currentDeviceId != identity.deviceId
        val listenerUnavailable = serverSocket == null || serverSocket?.isClosed == true
        if (listenerUnavailable || currentNetworkKey != binding.networkKey || identityChanged) {
            networkMutex.withLock {
                if (!started) return@withLock
                val stillUnavailable = serverSocket == null || serverSocket?.isClosed == true
                if (stillUnavailable || currentNetworkKey != binding.networkKey ||
                    currentKeyAlias != identity.keyAlias || currentDeviceId != identity.deviceId ||
                    registrationListener == null || discoveryListener == null
                ) {
                    stopNetworkServicesLocked()
                    if (started) startNetworkServicesLocked(binding, identity)
                }
            }
        }
    }

    /**
     * Periodically reconcile known same-store peers. Authorities push the complete
     * issuer-signed roster; replicas retry a full-snapshot request when a prior
     * discovery/connect attempt failed. Neither path creates or modifies issuer state.
     */
    private suspend fun synchronizeKnownPeers() {
        if (!started) return
        val identity = currentIdentity ?: return
        val services = resolvedPeers.values.toList()
        when (identity.role) {
            "INVENTORY_AUTHORITY" -> {
                if (!isFreshForCommand(identity)) return
                for (service in services) {
                    if (!started) return
                    runCatching { pushSnapshotToPeer(service, identity) }
                        .onFailure { Log.w(TAG, "A trusted LAN peer did not accept the current snapshot.", it) }
                }
            }
            "POS_REPLICA" -> {
                if (!isLocallyApprovedReplica(identity) ||
                    identity.trustSnapshot.authorityDeviceId == null
                ) return
                for (service in services) {
                    if (!started) return
                    runCatching { requestFullSnapshotFromPeer(service, identity) }
                        .onFailure { Log.w(TAG, "Replica could not resynchronize its full signed trust snapshot from a known LAN peer.", it) }
                }
            }
        }
    }

    private fun isFreshForCommand(identity: LocalTransportIdentity): Boolean =
        DeviceTrustPolicy.freshness(
            DeviceTrustReceipt(identity.trustSnapshot, identity.receivedElapsedRealtimeMillis),
            SystemClock.elapsedRealtime()
        ) == id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustFreshness.FRESH

    /**
     * An Authority roster entry and a fresh snapshot are necessary but not sufficient.
     * Relay requires the active, issuer-signed Authority credential to carry the
     * ACCEPT_STOCK_COMMANDS capability as well.
     */
    private suspend fun isAuthorizedAuthorityRelay(identity: LocalTransportIdentity): Boolean {
        if (!started || identity.role != "INVENTORY_AUTHORITY" ||
            identity.trustSnapshot.authorityDeviceId != identity.deviceId ||
            !isFreshForCommand(identity)
        ) return false
        return enrollmentManager.authorizeHighRiskCommand("ACCEPT_STOCK_COMMANDS") ==
            DeviceTrustDecision.ALLOW
    }

    /** A suspended replica may receive an Authority push, but it must not initiate relay requests. */
    private fun isLocallyApprovedReplica(identity: LocalTransportIdentity): Boolean {
        if (identity.role != "POS_REPLICA") return false
        return identity.trustSnapshot.entries.singleOrNull {
            it.deviceId == identity.deviceId && it.installationId == identity.installationId
        }?.status == "APPROVED"
    }

    private data class WifiBinding(
        val network: Network,
        val address: InetAddress,
        val networkKey: String
    )

    @SuppressLint("MissingPermission")
    private fun activeWifiBinding(): WifiBinding? {
        val activeNetwork = connectivity.activeNetwork
        return connectivity.allNetworks
            .sortedBy { if (it == activeNetwork) 0 else 1 }
            .asSequence()
            .mapNotNull { network ->
                val capabilities = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@mapNotNull null
                val properties: LinkProperties = connectivity.getLinkProperties(network) ?: return@mapNotNull null
                val address = properties.linkAddresses
                    .map { it.address }
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    ?: return@mapNotNull null
                WifiBinding(
                    network = network,
                    address = address,
                    networkKey = network.toString() + "|" + address.hostAddress
                )
            }
            .firstOrNull()
    }

    private suspend fun startNetworkServicesLocked(
        binding: WifiBinding,
        identity: LocalTransportIdentity
    ) {
        acquireMulticastLockIfRequired()
        try {
            val sslContext = DeviceLanTlsContextFactory.create { currentIdentity }
            val server = sslContext.serverSocketFactory.createServerSocket() as SSLServerSocket
            server.reuseAddress = true
            server.needClientAuth = true
            server.enabledProtocols = supportedTlsProtocols(server.supportedProtocols)
            server.bind(InetSocketAddress(binding.address, 0), SERVER_BACKLOG)
            server.soTimeout = ACCEPT_POLL_TIMEOUT_MS
            serverSocket = server
            currentNetworkKey = binding.networkKey
            currentKeyAlias = identity.keyAlias
            currentDeviceId = identity.deviceId

            acceptJob = scope.launch {
                while (isActive && started && serverSocket === server) {
                    try {
                        val accepted = server.accept() as SSLSocket
                        if (inboundSemaphore.tryAcquire()) {
                            launch {
                                try {
                                    handleInboundConnection(accepted)
                                } finally {
                                    inboundSemaphore.release()
                                }
                            }
                        } else {
                            // Do not queue unbounded coroutines or open sockets while saturated.
                            runCatching { accepted.close() }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Re-check lifecycle and socket identity after a bounded accept wait.
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (started && serverSocket === server) {
                            Log.w(TAG, "Local TLS listener encountered a connection error.", error)
                        }
                        break
                    }
                }
            }

            withContext(Dispatchers.Main.immediate) {
                if (started) {
                    registerService(server.localPort)
                    startDiscovery()
                }
            }
            if (!started) {
                stopNetworkServicesLocked()
                return
            }
            Log.i(TAG, "Foreground LAN trust listener ready on Wi-Fi.")
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                stopNetworkServicesLocked()
            }
            throw error
        }
    }

    private suspend fun stopNetworkServices() {
        networkMutex.withLock { stopNetworkServicesLocked() }
    }

    private suspend fun stopNetworkServicesLocked() {
        val oldServer = serverSocket
        serverSocket = null
        currentNetworkKey = null
        currentKeyAlias = null
        currentDeviceId = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { oldServer?.close() }
        releaseMulticastLock()
        withContext(Dispatchers.Main.immediate) {
            discoveryListener?.let { listener ->
                runCatching { nsd.stopServiceDiscovery(listener) }
            }
            discoveryListener = null
            registrationListener?.let { listener ->
                runCatching { nsd.unregisterService(listener) }
            }
            registrationListener = null
            actualServiceName = null
        }
        resolvedPeers.clear()
        lastSentSnapshotByPeer.clear()
        lastSnapshotRequestElapsedByPeer.clear()
    }

    private fun acquireMulticastLockIfRequired() {
        val requiresLock = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) < 7
        if (!requiresLock || multicastLock?.isHeld == true) return
        val lock = wifiManager.createMulticastLock("BerkahPos-OCDE-NSD").apply {
            setReferenceCounted(false)
        }
        lock.acquire()
        multicastLock = lock
    }

    private fun releaseMulticastLock() {
        val lock = multicastLock ?: return
        multicastLock = null
        if (lock.isHeld) runCatching { lock.release() }
    }

    private fun registerService(port: Int) {
        if (registrationListener != null) return
        actualServiceName = serviceName
        val info = NsdServiceInfo().apply {
            serviceName = this@LocalRevocationLanCoordinator.serviceName
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("v", PROTOCOL_VERSION.toString())
            setAttribute("purpose", "trust-refresh")
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                actualServiceName = serviceInfo.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                registrationListener = null
                Log.w(TAG, "Local DNS-SD registration failed: $errorCode")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                registrationListener = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "Local DNS-SD unregistration failed: $errorCode")
            }
        }
        registrationListener = listener
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun startDiscovery() {
        if (discoveryListener != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType != SERVICE_TYPE ||
                    serviceInfo.serviceName == actualServiceName
                ) return
                runCatching {
                    nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            Log.w(TAG, "A LAN service locator could not be resolved: $errorCode")
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host
                            if (host != null && info.port in 1..65535) {
                                resolvedPeers[info.serviceName] = info
                                val identity = currentIdentity
                                if (identity?.role == "INVENTORY_AUTHORITY") {
                                    scope.launch {
                                        runCatching { pushSnapshotToPeer(info, identity) }
                                            .onFailure { Log.w(TAG, "Newly discovered peer did not accept the trust snapshot.", it) }
                                    }
                                } else if (identity != null &&
                                    isLocallyApprovedReplica(identity) &&
                                    identity.trustSnapshot.authorityDeviceId != null
                                ) {
                                    scope.launch {
                                        runCatching { requestFullSnapshotFromPeer(info, identity) }
                                            .onFailure { Log.w(TAG, "A full signed trust snapshot could not be requested from the same-store Authority.", it) }
                                    }
                                }
                            }
                        }
                    })
                }.onFailure { Log.w(TAG, "DNS-SD peer resolution was rejected.", it) }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                resolvedPeers.remove(serviceInfo.serviceName)
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener = null
                Log.w(TAG, "Local DNS-SD discovery could not start: $errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Local DNS-SD discovery could not stop cleanly: $errorCode")
            }
        }
        discoveryListener = listener
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    /**
     * A replica requests a complete issuer-signed trust snapshot from its previously trusted
     * Authority (or a pre-approved successor). The response is verified and replay-checked
     * by acceptRelayedTrustSnapshot before Room can persist it.
     */
    private suspend fun requestFullSnapshotFromPeer(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity
    ) {
        if (!started || !isLocallyApprovedReplica(identity)) return
        val host = service.host ?: return
        val peerPort = service.port.takeIf { it in 1..65535 } ?: return
        val network = activeWifiBinding()?.network ?: return
        val sslContext = DeviceLanTlsContextFactory.create { currentIdentity }
        val rawSocket = network.socketFactory.createSocket()
        rawSocket.use { raw ->
            raw.connect(InetSocketAddress(host, peerPort), CONNECT_TIMEOUT_MS)
            val sslSocket = sslContext.socketFactory.createSocket(
                raw,
                host.hostAddress ?: host.hostName,
                peerPort,
                true
            ) as SSLSocket
            sslSocket.use { socket ->
                socket.soTimeout = READ_TIMEOUT_MS
                socket.enabledProtocols = supportedTlsProtocols(socket.supportedProtocols)
                socket.startHandshake()
                val peer = identifyPeer(identity, socket.session.peerCertificates)
                    ?: throw SecurityException("Snapshot responder is not in the signed same-store roster.")
                if (peer.status != "APPROVED" ||
                    (peer.deviceId != identity.trustSnapshot.authorityDeviceId &&
                        peer.role != "POS_REPLICA") ||
                    peer.deviceId == identity.deviceId
                ) return

                val nowElapsed = SystemClock.elapsedRealtime()
                val lastRequest = lastSnapshotRequestElapsedByPeer[peer.deviceId]
                if (lastRequest != null &&
                    (nowElapsed < lastRequest || nowElapsed - lastRequest < SNAPSHOT_REQUEST_INTERVAL_MILLIS)
                ) return
                // Record the attempt before sending so failed reads/ACKs are still rate-limited.
                lastSnapshotRequestElapsedByPeer[peer.deviceId] = nowElapsed

                val requestId = UUID.randomUUID().toString()
                val request = JSONObject()
                    .put("type", "REQUEST_FULL_TRUST_SNAPSHOT")
                    .put("messageId", requestId)
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put("payloadVersion", PAYLOAD_VERSION)
                    .put("merchantId", identity.merchantId)
                    .put("storeId", identity.storeId)
                    .put("senderDeviceId", identity.deviceId)
                    .put("senderInstallationId", identity.installationId)
                    .put("senderKeyFingerprint", identity.keyFingerprintSha256Hex)
                    .put("recipientDeviceId", peer.deviceId)
                    .put("knownAuthorityDeviceId", identity.trustSnapshot.authorityDeviceId)
                    .put("knownAuthorityEpoch", identity.trustSnapshot.authorityEpoch)
                    .put("knownTrustVersion", identity.trustSnapshot.trustVersion)
                    .put("knownSnapshotId", identity.trustSnapshot.snapshotId)
                    .put("nonce", UUID.randomUUID().toString().replace("-", ""))
                writeFrame(socket, request.toString())

                val frame = JSONObject(readFrame(socket))
                require(frame.optString("type") == "TRUST_SNAPSHOT")
                require(frame.getString("inResponseTo") == requestId)
                val messageId = frame.getString("messageId")
                val snapshotJws = frame.getString("trustSnapshotJws")
                val senderId = frame.getString("senderDeviceId")
                val senderInstallationId = frame.getString("senderInstallationId")
                val senderFingerprint = frame.getString("senderKeyFingerprint")
                require(frame.getInt("protocolVersion") == PROTOCOL_VERSION)
                require(frame.getInt("payloadVersion") == PAYLOAD_VERSION)
                require(frame.getString("merchantId") == identity.merchantId)
                require(frame.getString("storeId") == identity.storeId)
                require(senderId == peer.deviceId)
                require(senderInstallationId == peer.installationId)
                require(senderFingerprint == peer.keyFingerprint)
                require(frame.getString("recipientDeviceId") == identity.deviceId)
                require(messageId.matches(Regex("[A-Fa-f0-9-]{36}")))
                require(frame.getString("idempotencyKey").isNotBlank())
                require(frame.getString("requestSha256") == sha256Hex(snapshotJws))

                val accepted = enrollmentManager.acceptRelayedTrustSnapshot(
                    senderDeviceId = senderId,
                    senderInstallationId = senderInstallationId,
                    senderKeyFingerprint = senderFingerprint,
                    signedJws = snapshotJws,
                    expectedSnapshotId = frame.getString("idempotencyKey"),
                    expectedAuthorityDeviceId = frame.getString("authorityDeviceId"),
                    expectedAuthorityEpoch = frame.getLong("authorityEpoch"),
                    expectedSnapshotIssuedAtEpochSeconds = frame.getLong("snapshotIssuedAtEpochSeconds"),
                    messageId = messageId,
                    sequenceNumber = frame.getLong("sequenceNumber"),
                    nonce = frame.getString("nonce"),
                    expiresAtEpochSeconds = frame.getLong("expiresAtEpochSeconds")
                )
                val ok = accepted.decision in setOf(
                    DurableReplayDecision.ACCEPTED,
                    DurableReplayDecision.DUPLICATE
                )
                val ack = JSONObject()
                    .put("ok", ok)
                    .put("messageId", messageId)
                    .put("resultCode", accepted.storedResultCode ?: accepted.decision.name)
                    .put("snapshotId", frame.getString("idempotencyKey"))
                writeFrame(socket, ack.toString())
                if (!ok) throw SecurityException("Full trust snapshot rejected: " + accepted.decision + ".")
                val refreshedIdentity = enrollmentManager.localTransportIdentity()
                currentIdentity = refreshedIdentity
                if (refreshedIdentity == null) {
                    withContext(NonCancellable) { stopNetworkServices() }
                }
            }
        }
    }

    private suspend fun pushSnapshotToPeer(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity
    ) {
        if (!isAuthorizedAuthorityRelay(identity)) return
        val network = activeWifiBinding()?.network ?: return
        val host = service.host ?: return
        val peerPort = service.port.takeIf { it in 1..65535 } ?: return
        val sslContext = DeviceLanTlsContextFactory.create { currentIdentity }
        val rawSocket = network.socketFactory.createSocket()
        rawSocket.use { raw ->
            raw.connect(InetSocketAddress(host, peerPort), CONNECT_TIMEOUT_MS)
            val sslSocket = sslContext.socketFactory.createSocket(
                raw,
                host.hostAddress ?: host.hostName,
                peerPort,
                true
            ) as SSLSocket
            sslSocket.use { socket ->
                socket.soTimeout = READ_TIMEOUT_MS
                socket.enabledProtocols = supportedTlsProtocols(socket.supportedProtocols)
                socket.startHandshake()
                val peer = identifyPeer(identity, socket.session.peerCertificates)
                    ?: throw SecurityException("TLS peer certificate is not in the signed same-store roster.")
                if (peer.status !in setOf("APPROVED", "SUSPENDED", "REVOKED") ||
                    peer.role !in setOf("POS_REPLICA", "INVENTORY_AUTHORITY") ||
                    peer.deviceId == identity.deviceId ||
                    lastSentSnapshotByPeer[peer.deviceId] == identity.trustSnapshot.snapshotId
                ) return

                val trustedNow = trustedServerNow(identity)
                val expiry = minOf(
                    identity.trustSnapshot.expiresAtEpochSeconds,
                    trustedNow + MAX_MESSAGE_VALIDITY_SECONDS
                )
                if (expiry <= trustedNow) return

                val sequence = replayRepository.allocateOutboundSequence(
                    merchantId = identity.merchantId,
                    storeId = identity.storeId,
                    localDeviceId = identity.deviceId,
                    peerDeviceId = peer.deviceId,
                    authorityEpoch = identity.trustSnapshot.authorityEpoch,
                    nowEpochMillis = System.currentTimeMillis()
                )
                val nonce = UUID.randomUUID().toString().replace("-", "")
                val messageId = UUID.randomUUID().toString()
                val jws = identity.trustSnapshotJws
                val requestHash = sha256Hex(jws)
                val frame = JSONObject()
                    .put("messageId", messageId)
                    .put("type", "TRUST_SNAPSHOT")
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put("payloadVersion", PAYLOAD_VERSION)
                    .put("merchantId", identity.merchantId)
                    .put("storeId", identity.storeId)
                    .put("senderDeviceId", identity.deviceId)
                    .put("senderInstallationId", identity.installationId)
                    .put("senderKeyFingerprint", identity.keyFingerprintSha256Hex)
                    .put("recipientDeviceId", peer.deviceId)
                    .put("authorityDeviceId", identity.trustSnapshot.authorityDeviceId)
                    .put("authorityEpoch", identity.trustSnapshot.authorityEpoch)
                    .put("snapshotIssuedAtEpochSeconds", identity.trustSnapshot.issuedAtEpochSeconds)
                    .put("sequenceNumber", sequence)
                    .put("nonce", nonce)
                    .put("idempotencyKey", identity.trustSnapshot.snapshotId)
                    .put("requestSha256", requestHash)
                    .put("expiresAtEpochSeconds", expiry)
                    .put("trustSnapshotJws", jws)
                writeFrame(socket, frame.toString())
                val ack = JSONObject(readFrame(socket))
                if (!ack.optBoolean("ok", false) ||
                    ack.optString("messageId") != messageId ||
                    ack.optString("snapshotId") != identity.trustSnapshot.snapshotId
                ) throw SecurityException("LAN peer did not durably acknowledge the trust snapshot.")
                lastSentSnapshotByPeer[peer.deviceId] = identity.trustSnapshot.snapshotId
            }
        }
    }

    private suspend fun handleInboundConnection(socket: SSLSocket) {
        socket.use { secureSocket ->
            try {
                secureSocket.soTimeout = READ_TIMEOUT_MS
                secureSocket.enabledProtocols = supportedTlsProtocols(secureSocket.supportedProtocols)
                secureSocket.startHandshake()
                if (!started) return
                val identity = currentIdentity ?: throw SecurityException("Local terminal identity is unavailable.")
                val peer = identifyPeer(identity, secureSocket.session.peerCertificates)
                    ?: throw SecurityException("TLS peer certificate is not in the signed same-store roster.")
                val frame = JSONObject(readFrame(secureSocket))
                if (frame.optString("type") == "REQUEST_FULL_TRUST_SNAPSHOT") {
                    require(isAuthorizedAuthorityRelay(identity)) {
                        "Only a currently authorized Inventory Authority may relay a signed trust snapshot."
                    }
                    require(frame.getInt("protocolVersion") == PROTOCOL_VERSION)
                    require(frame.getInt("payloadVersion") == PAYLOAD_VERSION)
                    require(frame.getString("merchantId") == identity.merchantId)
                    require(frame.getString("storeId") == identity.storeId)
                    require(frame.getString("senderDeviceId") == peer.deviceId)
                    require(frame.getString("senderInstallationId") == peer.installationId)
                    require(frame.getString("senderKeyFingerprint") == peer.keyFingerprint)
                    require(frame.getString("recipientDeviceId") == identity.deviceId)
                    require(frame.getString("messageId").matches(Regex("[A-Fa-f0-9-]{36}")))
                    require(frame.getString("nonce").matches(Regex("[a-f0-9]{32}")))
                    require(peer.status == "APPROVED" && peer.role == "POS_REPLICA")
                    require(frame.getLong("knownAuthorityEpoch") <= identity.trustSnapshot.authorityEpoch)
                    require(frame.getLong("knownTrustVersion") <= identity.trustSnapshot.trustVersion)
                    val priorRequest = lastSnapshotRequestElapsedByPeer[peer.deviceId]
                    val requestNow = SystemClock.elapsedRealtime()
                    require(priorRequest == null ||
                        (requestNow >= priorRequest &&
                            requestNow - priorRequest >= SNAPSHOT_REQUEST_INTERVAL_MILLIS)
                    ) { "Snapshot request is rate limited." }
                    val messageId = UUID.randomUUID().toString()
                    val trustedNow = trustedServerNow(identity)
                    val expiry = minOf(
                        identity.trustSnapshot.expiresAtEpochSeconds,
                        trustedNow + MAX_MESSAGE_VALIDITY_SECONDS
                    )
                    require(expiry > trustedNow)
                    val sequence = replayRepository.allocateOutboundSequence(
                        merchantId = identity.merchantId,
                        storeId = identity.storeId,
                        localDeviceId = identity.deviceId,
                        peerDeviceId = peer.deviceId,
                        authorityEpoch = identity.trustSnapshot.authorityEpoch,
                        nowEpochMillis = System.currentTimeMillis()
                    )
                    val jws = identity.trustSnapshotJws
                    val response = JSONObject()
                        .put("messageId", messageId)
                        .put("type", "TRUST_SNAPSHOT")
                        .put("inResponseTo", frame.getString("messageId"))
                        .put("protocolVersion", PROTOCOL_VERSION)
                        .put("payloadVersion", PAYLOAD_VERSION)
                        .put("merchantId", identity.merchantId)
                        .put("storeId", identity.storeId)
                        .put("senderDeviceId", identity.deviceId)
                        .put("senderInstallationId", identity.installationId)
                        .put("senderKeyFingerprint", identity.keyFingerprintSha256Hex)
                        .put("recipientDeviceId", peer.deviceId)
                        .put("authorityDeviceId", identity.trustSnapshot.authorityDeviceId)
                        .put("authorityEpoch", identity.trustSnapshot.authorityEpoch)
                        .put("snapshotIssuedAtEpochSeconds", identity.trustSnapshot.issuedAtEpochSeconds)
                        .put("sequenceNumber", sequence)
                        .put("nonce", UUID.randomUUID().toString().replace("-", ""))
                        .put("idempotencyKey", identity.trustSnapshot.snapshotId)
                        .put("requestSha256", sha256Hex(jws))
                        .put("expiresAtEpochSeconds", expiry)
                        .put("trustSnapshotJws", jws)
                    writeFrame(secureSocket, response.toString())
                    val ack = JSONObject(readFrame(secureSocket))
                    require(ack.optBoolean("ok", false))
                    require(ack.optString("messageId") == messageId)
                    require(ack.optString("snapshotId") == identity.trustSnapshot.snapshotId)
                    lastSnapshotRequestElapsedByPeer[peer.deviceId] = requestNow
                    lastSentSnapshotByPeer[peer.deviceId] = identity.trustSnapshot.snapshotId
                    return
                }
                val messageId = frame.getString("messageId")
                val snapshotJws = frame.getString("trustSnapshotJws")
                val senderId = frame.getString("senderDeviceId")
                val senderInstallationId = frame.getString("senderInstallationId")
                val senderFingerprint = frame.getString("senderKeyFingerprint")
                val recipientId = frame.getString("recipientDeviceId")
                require(frame.getString("type") == "TRUST_SNAPSHOT")
                require(frame.getInt("protocolVersion") == PROTOCOL_VERSION)
                require(frame.getInt("payloadVersion") == PAYLOAD_VERSION)
                require(frame.getString("merchantId") == identity.merchantId)
                require(frame.getString("storeId") == identity.storeId)
                require(senderId == peer.deviceId)
                require(senderInstallationId == peer.installationId)
                require(senderFingerprint == peer.keyFingerprint)
                require(recipientId == identity.deviceId)
                require(messageId.matches(Regex("[A-Fa-f0-9-]{36}")))
                require(frame.getString("idempotencyKey").isNotBlank())
                require(frame.getString("requestSha256") == sha256Hex(snapshotJws))
                if (!started) return
                val result = enrollmentManager.acceptRelayedTrustSnapshot(
                    senderDeviceId = senderId,
                    senderInstallationId = senderInstallationId,
                    senderKeyFingerprint = senderFingerprint,
                    signedJws = snapshotJws,
                    expectedSnapshotId = frame.getString("idempotencyKey"),
                    expectedAuthorityDeviceId = frame.getString("authorityDeviceId"),
                    expectedAuthorityEpoch = frame.getLong("authorityEpoch"),
                    expectedSnapshotIssuedAtEpochSeconds = frame.getLong("snapshotIssuedAtEpochSeconds"),
                    messageId = messageId,
                    sequenceNumber = frame.getLong("sequenceNumber"),
                    nonce = frame.getString("nonce"),
                    expiresAtEpochSeconds = frame.getLong("expiresAtEpochSeconds")
                )
                val accepted = result.decision in setOf(
                    DurableReplayDecision.ACCEPTED,
                    DurableReplayDecision.DUPLICATE
                )
                val ack = JSONObject()
                    .put("ok", accepted)
                    .put("messageId", messageId)
                    .put("resultCode", result.storedResultCode ?: result.decision.name)
                    .put("snapshotId", frame.getString("idempotencyKey"))
                writeFrame(secureSocket, ack.toString())
                if (accepted) {
                    val refreshedIdentity = enrollmentManager.localTransportIdentity()
                    currentIdentity = refreshedIdentity
                    if (refreshedIdentity == null) {
                        // This handler is a child of the accept-loop job. Stopping the
                        // listener cancels that parent; finish unregistering NSD and
                        // releasing multicast state before propagating cancellation.
                        withContext(NonCancellable) {
                            stopNetworkServices()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "A LAN trust message was rejected before durable acknowledgement.", error)
                runCatching {
                    writeFrame(
                        secureSocket,
                        JSONObject().put("ok", false).put("error", "TRUST_MESSAGE_REJECTED").toString()
                    )
                }
            }
        }
    }

    private fun identifyPeer(
        identity: LocalTransportIdentity,
        certificates: Array<java.security.cert.Certificate>
    ): id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry? {
        val leaf = certificates.firstOrNull() as? X509Certificate ?: return null
        val publicKey = leaf.publicKey
        if (publicKey !is ECPublicKey || publicKey.params.curve.field.fieldSize != 256) return null
        val fingerprint = sha256Hex(publicKey.encoded)
        val peer = identity.trustSnapshot.entries.singleOrNull {
            it.keyFingerprint == fingerprint && it.deviceId != identity.deviceId
        } ?: return null
        val receipt = DeviceTrustReceipt(identity.trustSnapshot, identity.receivedElapsedRealtimeMillis)
        return peer.takeIf {
            DeviceTrustPolicy.isTrustedTransportPeer(
                receipt = receipt,
                peerDeviceId = it.deviceId,
                peerInstallationId = it.installationId,
                peerFingerprint = fingerprint,
                nowElapsedRealtimeMillis = SystemClock.elapsedRealtime()
            )
        }
    }

    private fun supportedTlsProtocols(supported: Array<String>): Array<String> {
        val result = listOf("TLSv1.3", "TLSv1.2").filter { it in supported }
        if (result.isEmpty()) throw IllegalStateException("No supported TLS protocol is available.")
        return result.toTypedArray()
    }

    private fun trustedServerNow(identity: LocalTransportIdentity): Long =
        identity.trustSnapshot.issuedAtEpochSeconds +
            ((SystemClock.elapsedRealtime() - identity.receivedElapsedRealtimeMillis).coerceAtLeast(0L) / 1000L)

    private fun writeFrame(socket: Socket, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..MAX_FRAME_BYTES) { "LAN frame exceeds the protocol limit." }
        DataOutputStream(socket.getOutputStream()).apply {
            writeInt(bytes.size)
            write(bytes)
            flush()
        }
    }

    private fun readFrame(socket: Socket): String {
        val input = DataInputStream(socket.getInputStream())
        val size = input.readInt()
        if (size !in 1..MAX_FRAME_BYTES) throw SecurityException("LAN frame length is invalid.")
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun sha256Hex(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(value)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        private const val TAG = "BerkahPosLAN"
        private const val SERVICE_TYPE = "_berkahpos._tcp."
        private const val PROTOCOL_VERSION = 1
        private const val PAYLOAD_VERSION = 1
        private const val SERVER_BACKLOG = 8
        private const val MAX_CONCURRENT_CONNECTIONS = 4
        private const val ACCEPT_POLL_TIMEOUT_MS = 1_000
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val READ_TIMEOUT_MS = 4_000
        private const val MAX_FRAME_BYTES = 256 * 1024
        private const val MAX_MESSAGE_VALIDITY_SECONDS = 120L
        private const val POLL_INTERVAL_MILLIS = 60_000L
        private const val SNAPSHOT_REQUEST_INTERVAL_MILLIS = 30_000L
    }
}
