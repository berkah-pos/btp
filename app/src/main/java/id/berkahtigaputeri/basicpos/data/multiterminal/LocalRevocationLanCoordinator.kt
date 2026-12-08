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
import android.util.Base64
import android.util.Log
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCommandReplayEnvelope
import id.berkahtigaputeri.basicpos.domain.multiterminal.StockMovementType
import id.berkahtigaputeri.basicpos.domain.multiterminal.StockCommandType
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryEventOutboxEntity
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustReceipt
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.io.IOException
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
import kotlinx.coroutines.withTimeout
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
    private val replayRepository: DeviceCommandReplayRepository,
    private val inventoryOutboxRepository: InventoryOutboxRepository,
    private val inventoryAuthoritySyncRepository: InventoryAuthoritySyncRepository,
    private val stockReservationRepository: StockReservationRepository,
    private val productCatalogChangeRepository: ProductCatalogChangeRepository
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    private val nsd = appContext.getSystemService(NsdManager::class.java)
    private val wifiManager = appContext.getSystemService(WifiManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val networkMutex = Mutex()
    private val outboxMutex = Mutex()
    private val inventoryCatchUpMutex = Mutex()
    private val stockReservationMutex = Mutex()
    private val catalogChangeMutex = Mutex()
    private val inboundSemaphore = Semaphore(MAX_CONCURRENT_CONNECTIONS)
    private val resolvedPeers = ConcurrentHashMap<String, NsdServiceInfo>()
    private val lastSentSnapshotByPeer = ConcurrentHashMap<String, String>()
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
    @Volatile private var outboxJob: Job? = null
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
                runCatching { stockReservationRepository.cancelAbandonedClientGrants(System.currentTimeMillis()) }
                    .onFailure { Log.w(TAG, "Abandoned local stock reservations remain queued for cancellation.", it) }
                refreshIdentityAndNetwork()
                if (!started) return@launch
                val identity = currentIdentity
                if (identity != null) {
                    val trustedNow = identity.trustSnapshot.issuedAtEpochSeconds +
                        ((SystemClock.elapsedRealtime() - identity.receivedElapsedRealtimeMillis)
                            .coerceAtLeast(0L) / 1000L)
                    runCatching { replayRepository.pruneExpiredInbox(trustedNow) }
                        .onFailure { Log.w(TAG, "Durable replay receipt cleanup failed; no receipts were removed.", it) }
                    if (identity.role == "INVENTORY_AUTHORITY") {
                        runCatching {
                            stockReservationRepository.expirePreparedReservations(trustedNow, System.currentTimeMillis())
                        }.onFailure { Log.w(TAG, "Expired stock reservations could not be marked; expiry remains enforced by queries.", it) }
                    }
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
                            broadcastLatestSnapshot()
                            flushInventoryOutbox()
                            flushPendingStockReservationCommands()
                            flushPendingProductCatalogChangeRequests()
                            val refreshedIdentity = currentIdentity
                            if (refreshedIdentity?.role == "INVENTORY_AUTHORITY") {
                                runCatching {
                                    stockReservationRepository.expirePreparedReservations(
                                        trustedServerNow(refreshedIdentity),
                                        System.currentTimeMillis()
                                    )
                                }.onFailure { Log.w(TAG, "Reservation expiry sweep failed; active queries remain time-bounded.", it) }
                            }
                            synchronizeInventoryFromAuthority()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.w(TAG, "Foreground trust refresh failed; current lease remains fail-closed.", error)
                        }
                    }
                }
                outboxJob = launch {
                    while (isActive && started) {
                        try {
                            flushInventoryOutbox()
                            flushPendingStockReservationCommands()
                            flushPendingProductCatalogChangeRequests()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.w(TAG, "Foreground inventory outbox poll failed; rows remain durable.", error)
                        }
                        delay(OUTBOX_POLL_INTERVAL_MILLIS)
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
        outboxJob?.cancel()
        outboxJob = null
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
        outboxJob?.cancel()
        outboxJob = null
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

    private suspend fun broadcastLatestSnapshot() {
        if (!started) return
        val identity = currentIdentity ?: return
        if (identity.role != "INVENTORY_AUTHORITY" || !identity.canRelayTrustSnapshots) return
        if (!isFreshForCommand(identity)) return
        val services = resolvedPeers.values.toList()
        for (service in services) {
            if (!started) return
            runCatching { pushSnapshotToPeer(service, identity) }
                .onFailure { Log.w(TAG, "A trusted LAN peer did not accept the current snapshot.", it) }
        }
    }

    private fun isFreshForCommand(identity: LocalTransportIdentity): Boolean =
        DeviceTrustPolicy.freshness(
            DeviceTrustReceipt(identity.trustSnapshot, identity.receivedElapsedRealtimeMillis),
            SystemClock.elapsedRealtime()
        ) == id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustFreshness.FRESH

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
                                } else if (identity?.role == "POS_REPLICA") {
                                    scope.launch {
                                        runCatching { requestInventoryCatchUp(info, identity) }
                                            .onFailure { Log.w(TAG, "Signed inventory catch-up did not complete; cursor remains durable.", it) }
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

    private suspend fun pushSnapshotToPeer(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity
    ) {
        if (!started || identity.role != "INVENTORY_AUTHORITY" ||
            !identity.canRelayTrustSnapshots ||
            identity.trustSnapshot.authorityDeviceId != identity.deviceId ||
            !isFreshForCommand(identity)
        ) return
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
                val senderCredentialSerial = identity.trustSnapshot.entries.singleOrNull {
                    it.deviceId == identity.deviceId && it.installationId == identity.installationId
                }?.credentialSerial ?: throw SecurityException("Issuer roster has no current sender credential serial.")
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
                    .put("senderCredentialSerial", senderCredentialSerial)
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
                if (frame.optString("type") == "PRODUCT_CATALOG_CHANGE_REQUEST") {
                    val ack = handleProductCatalogChangeRequest(identity, peer, frame)
                    writeFrame(secureSocket, ack.toString())
                    return
                }
                if (frame.optString("type") == "STOCK_RESERVATION_COMMAND") {
                    val ack = handleStockReservationCommand(identity, peer, frame)
                    writeFrame(secureSocket, ack.toString())
                    return
                }
                if (frame.optString("type") == "INVENTORY_EVENT") {
                    val ack = handleInventoryEventFrame(identity, peer, frame)
                    writeFrame(secureSocket, ack.toString())
                    return
                }
                if (frame.optString("type") == "INVENTORY_LEDGER_CATCH_UP_REQUEST") {
                    val ack = handleInventoryCatchUpRequest(identity, peer, frame)
                    writeFrame(secureSocket, ack.toString())
                    return
                }
                if (frame.optString("type") == "INVENTORY_LEDGER_SNAPSHOT_REQUEST") {
                    val ack = handleInventorySnapshotRequest(identity, peer, frame)
                    writeFrame(secureSocket, ack.toString())
                    return
                }
                val messageId = frame.getString("messageId")
                val snapshotJws = frame.getString("trustSnapshotJws")
                val senderId = frame.getString("senderDeviceId")
                val senderInstallationId = frame.getString("senderInstallationId")
                val senderFingerprint = frame.getString("senderKeyFingerprint")
                val senderCredentialSerial = frame.getString("senderCredentialSerial")
                val recipientId = frame.getString("recipientDeviceId")
                require(frame.getString("type") == "TRUST_SNAPSHOT")
                require(frame.getInt("protocolVersion") == PROTOCOL_VERSION)
                require(frame.getInt("payloadVersion") == PAYLOAD_VERSION)
                require(frame.getString("merchantId") == identity.merchantId)
                require(frame.getString("storeId") == identity.storeId)
                require(senderId == peer.deviceId)
                require(senderInstallationId == peer.installationId)
                require(senderFingerprint == peer.keyFingerprint)
                require(senderCredentialSerial == peer.credentialSerial)
                require(recipientId == identity.deviceId)
                require(messageId.matches(Regex("[A-Fa-f0-9-]{36}")))
                require(frame.getString("idempotencyKey").isNotBlank())
                require(frame.getString("requestSha256") == sha256Hex(snapshotJws))
                if (!started) return
                val result = enrollmentManager.acceptRelayedTrustSnapshot(
                    senderDeviceId = senderId,
                    senderInstallationId = senderInstallationId,
                    senderKeyFingerprint = senderFingerprint,
                    senderCredentialSerial = senderCredentialSerial,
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

    /**
     * Reads a bounded canonical ledger page for an approved replica. The signed payload contains
     * its authority epoch, high-water sequence and checksum; no stock or product row is mutated.
     */
    private fun validateInventorySyncRequest(
        identity: LocalTransportIdentity,
        peer: id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry,
        frame: JSONObject
    ) {
        val senderId = frame.getString("senderDeviceId")
        val senderInstallationId = frame.getString("senderInstallationId")
        val senderFingerprint = frame.getString("senderKeyFingerprint")
        val senderCredentialSerial = frame.getString("senderCredentialSerial")
        val recipientId = frame.getString("recipientDeviceId")
        val merchantId = frame.getString("merchantId")
        val storeId = frame.getString("storeId")
        val epoch = frame.getLong("authorityEpoch")
        val nonce = frame.getString("nonce")
        val expiry = frame.getLong("expiresAtEpochSeconds")
        val now = trustedServerNow(identity)

        require(frame.getInt("protocolVersion") == PROTOCOL_VERSION)
        require(frame.getInt("payloadVersion") == PAYLOAD_VERSION)
        require(identity.role == "INVENTORY_AUTHORITY" && identity.canRelayTrustSnapshots)
        require(identity.deviceId == identity.trustSnapshot.authorityDeviceId)
        require(peer.status == "APPROVED" && peer.role == "POS_REPLICA")
        require(senderId == peer.deviceId && senderInstallationId == peer.installationId)
        require(senderFingerprint == peer.keyFingerprint && senderCredentialSerial == peer.credentialSerial)
        require(recipientId == identity.deviceId)
        require(merchantId == identity.merchantId && storeId == identity.storeId)
        require(epoch == identity.trustSnapshot.authorityEpoch && peer.authorityEpoch == epoch)
        require(frame.getString("messageId").matches(Regex("[A-Fa-f0-9-]{36}")))
        require(nonce.matches(Regex("[A-Za-z0-9_-]{22,64}")))
        require(expiry > now && expiry - now <= MAX_MESSAGE_VALIDITY_SECONDS)
    }

    private suspend fun handleInventoryCatchUpRequest(
        identity: LocalTransportIdentity,
        peer: id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry,
        frame: JSONObject
    ): JSONObject {
        validateInventorySyncRequest(identity, peer, frame)
        val pageSize = frame.getInt("pageSize")
        require(frame.getLong("afterSequence") >= 0L)
        require(pageSize in 1..InventoryAuthoritySequencePolicy.MAX_CATCH_UP_PAGE_SIZE)
        val page = try {
            inventoryAuthoritySyncRepository.createSignedPage(
                merchantId = identity.merchantId,
                storeId = identity.storeId,
                authorityDeviceId = identity.deviceId,
                authorityEpoch = identity.trustSnapshot.authorityEpoch,
                afterSequence = frame.getLong("afterSequence"),
                requestedPageSize = pageSize
            )
        } catch (error: IllegalStateException) {
            if (error.message in setOf(
                    "AUTHORITY_LEDGER_SEQUENCE_GAP",
                    "AUTHORITY_SEQUENCE_CHECKPOINT_MISMATCH",
                    "AUTHORITY_SEQUENCE_CHECKPOINT_MISSING"
                )
            ) {
                return JSONObject()
                    .put("ok", false)
                    .put("type", "INVENTORY_LEDGER_CATCH_UP_UNAVAILABLE")
                    .put("messageId", frame.getString("messageId"))
                    .put("error", "INVENTORY_LEDGER_GAP_SNAPSHOT_REQUIRED")
            }
            throw error
        } catch (error: IllegalArgumentException) {
            if (error.message == "REPLICA_CURSOR_AHEAD_OF_AUTHORITY") {
                return JSONObject()
                    .put("ok", false)
                    .put("type", "INVENTORY_LEDGER_CATCH_UP_UNAVAILABLE")
                    .put("messageId", frame.getString("messageId"))
                    .put("error", "INVENTORY_LEDGER_GAP_SNAPSHOT_REQUIRED")
            }
            throw error
        }
        val payloadBytes = page.payloadJson.toByteArray(Charsets.UTF_8)
        require(payloadBytes.size <= InventoryAuthoritySyncRepository.MAX_CATCH_UP_PAGE_BYTES)
        val signature = enrollmentManager.signLocalAuthorityPayload(identity, payloadBytes)
        return JSONObject()
            .put("ok", true)
            .put("type", "INVENTORY_LEDGER_CATCH_UP_PAGE")
            .put("messageId", frame.getString("messageId"))
            .put("payloadJson", page.payloadJson)
            .put("payloadSha256", page.payloadSha256)
            .put(
                "signatureBase64Url",
                Base64.encodeToString(
                    signature,
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
            )
    }

    private suspend fun handleInventorySnapshotRequest(
        identity: LocalTransportIdentity,
        peer: id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry,
        frame: JSONObject
    ): JSONObject {
        validateInventorySyncRequest(identity, peer, frame)
        val snapshot = try {
            inventoryAuthoritySyncRepository.createSignedStockSnapshot(
                merchantId = identity.merchantId,
                storeId = identity.storeId,
                authorityDeviceId = identity.deviceId,
                authorityEpoch = identity.trustSnapshot.authorityEpoch,
                requestingDeviceId = peer.deviceId
            )
        } catch (error: IllegalArgumentException) {
            if (error.message == "STOCK_SNAPSHOT_TOO_LARGE_USE_CATCH_UP") {
                return JSONObject()
                    .put("ok", false)
                    .put("type", "INVENTORY_LEDGER_SNAPSHOT_UNAVAILABLE")
                    .put("messageId", frame.getString("messageId"))
                    .put("error", "STOCK_SNAPSHOT_TOO_LARGE_USE_CATCH_UP")
            }
            throw error
        }
        val payloadBytes = snapshot.payloadJson.toByteArray(Charsets.UTF_8)
        require(payloadBytes.size <= InventoryAuthoritySyncRepository.MAX_STOCK_SNAPSHOT_BYTES)
        val signature = enrollmentManager.signLocalAuthorityPayload(identity, payloadBytes)
        return JSONObject()
            .put("ok", true)
            .put("type", "INVENTORY_LEDGER_SIGNED_SNAPSHOT")
            .put("messageId", frame.getString("messageId"))
            .put("payloadJson", snapshot.payloadJson)
            .put("payloadSha256", snapshot.payloadSha256)
            .put(
                "signatureBase64Url",
                Base64.encodeToString(
                    signature,
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
            )
    }

    /**
     * Opens a fresh, mutually authenticated TLS session for one request. The protocol server
     * intentionally processes one bounded request per connection and closes it after its ACK.
     */
    private suspend fun withTrustedAuthoritySocket(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity,
        authorityId: String,
        action: suspend (SSLSocket, X509Certificate) -> Unit
    ) {
        if (!started) return
        val network = activeWifiBinding()?.network ?: return
        val host = service.host ?: return
        val port = service.port.takeIf { it in 1..65535 } ?: return
        val sslContext = DeviceLanTlsContextFactory.create { currentIdentity }
        val rawSocket = network.socketFactory.createSocket()
        rawSocket.use { raw ->
            raw.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            val secure = sslContext.socketFactory.createSocket(
                raw, host.hostAddress ?: host.hostName, port, true
            ) as SSLSocket
            secure.use { socket ->
                socket.soTimeout = READ_TIMEOUT_MS
                socket.enabledProtocols = supportedTlsProtocols(socket.supportedProtocols)
                socket.startHandshake()
                val certificates = socket.session.peerCertificates
                val peer = identifyPeer(identity, certificates)
                    ?: throw SecurityException("Authority TLS peer is not in the signed device roster.")
                val certificate = certificates.firstOrNull() as? X509Certificate
                    ?: throw SecurityException("Authority TLS certificate is unavailable.")
                if (peer.deviceId != authorityId || peer.status != "APPROVED" ||
                    peer.role != "INVENTORY_AUTHORITY" ||
                    peer.authorityEpoch != identity.trustSnapshot.authorityEpoch
                ) throw SecurityException("LAN peer is not the current Inventory Authority.")
                action(socket, certificate)
            }
        }
    }

    private suspend fun requestSignedInventorySnapshot(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity,
        authorityId: String
    ): Long? {
        var snapshotSequence: Long? = null
        withTrustedAuthoritySocket(service, identity, authorityId) { socket, authorityCertificate ->
            val messageId = UUID.randomUUID().toString()
            val trustedNow = trustedServerNow(identity)
            val ownCredentialSerial = identity.trustSnapshot.entries.singleOrNull {
                it.deviceId == identity.deviceId && it.installationId == identity.installationId
            }?.credentialSerial ?: throw SecurityException("Replica credential serial is unavailable.")
            val request = JSONObject()
                .put("type", "INVENTORY_LEDGER_SNAPSHOT_REQUEST")
                .put("protocolVersion", PROTOCOL_VERSION)
                .put("payloadVersion", PAYLOAD_VERSION)
                .put("messageId", messageId)
                .put("merchantId", identity.merchantId)
                .put("storeId", identity.storeId)
                .put("senderDeviceId", identity.deviceId)
                .put("senderInstallationId", identity.installationId)
                .put("senderKeyFingerprint", identity.keyFingerprintSha256Hex)
                .put("senderCredentialSerial", ownCredentialSerial)
                .put("recipientDeviceId", authorityId)
                .put("authorityEpoch", identity.trustSnapshot.authorityEpoch)
                .put("nonce", UUID.randomUUID().toString().replace("-", ""))
                .put("expiresAtEpochSeconds", Math.addExact(trustedNow, MAX_MESSAGE_VALIDITY_SECONDS))
            writeFrame(socket, request.toString())
            val response = JSONObject(readFrame(socket))
            if (!response.optBoolean("ok", false) &&
                response.optString("error") == "STOCK_SNAPSHOT_TOO_LARGE_USE_CATCH_UP"
            ) return@withTrustedAuthoritySocket
            if (!response.optBoolean("ok", false) ||
                response.optString("type") != "INVENTORY_LEDGER_SIGNED_SNAPSHOT" ||
                response.optString("messageId") != messageId
            ) throw SecurityException("Authority rejected the signed inventory snapshot request.")
            val payloadJson = response.getString("payloadJson")
            val payloadBytes = payloadJson.toByteArray(Charsets.UTF_8)
            val payloadHash = response.getString("payloadSha256")
            if (payloadBytes.size > InventoryAuthoritySyncRepository.MAX_STOCK_SNAPSHOT_BYTES ||
                !sha256Hex(payloadBytes).equals(payloadHash, ignoreCase = true)
            ) throw SecurityException("Signed inventory snapshot checksum/size is invalid.")
            val signature = Base64.decode(
                response.getString("signatureBase64Url"),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            if (!AndroidKeystoreDeviceKeyStore().verify(authorityCertificate.publicKey, payloadBytes, signature)) {
                throw SecurityException("Inventory stock snapshot signature is invalid.")
            }
            val result = inventoryAuthoritySyncRepository.applySignedStockSnapshot(
                payloadJson = payloadJson,
                payloadSha256 = payloadHash,
                expectedMerchantId = identity.merchantId,
                expectedStoreId = identity.storeId,
                expectedAuthorityDeviceId = authorityId,
                expectedAuthorityEpoch = identity.trustSnapshot.authorityEpoch,
                nowEpochMillis = System.currentTimeMillis(),
                expectedRequestingDeviceId = identity.deviceId
            )
            if (result.decision != InventoryCatchUpDecision.APPLIED) {
                throw SecurityException("Inventory stock snapshot rejected: ${result.decision}")
            }
            snapshotSequence = result.lastAppliedSequence
        }
        return snapshotSequence
    }

    /**
     * Replica-initiated bounded catch-up. A first connection takes a signed stock snapshot,
     * then each contiguous ledger page uses a fresh TLS session and advances the durable cursor.
     */
    private suspend fun requestInventoryCatchUp(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity
    ) = inventoryCatchUpMutex.withLock {
        if (!started || identity.role != "POS_REPLICA" ||
            !identity.canSubmitStockCommands || !isFreshForCommand(identity)
        ) return@withLock
        val authorityId = identity.trustSnapshot.authorityDeviceId ?: return@withLock
        if (authorityId.isBlank()) return@withLock

        var afterSequence = if (inventoryAuthoritySyncRepository.needsSignedSnapshot(
                identity.merchantId, identity.storeId, authorityId, identity.trustSnapshot.authorityEpoch
            )
        ) {
            requestSignedInventorySnapshot(service, identity, authorityId) ?: 0L
        } else {
            inventoryAuthoritySyncRepository.currentReplicaSequence(
                identity.merchantId, identity.storeId, authorityId, identity.trustSnapshot.authorityEpoch
            )
        }

        repeat(MAX_CATCH_UP_PAGES_PER_SESSION) {
            if (!started) return@withLock
            var hasMore = false
            var snapshotRequired = false
            withTrustedAuthoritySocket(service, identity, authorityId) { socket, authorityCertificate ->
                val trustedNow = trustedServerNow(identity)
                val messageId = UUID.randomUUID().toString()
                val ownCredentialSerial = identity.trustSnapshot.entries.singleOrNull {
                    it.deviceId == identity.deviceId && it.installationId == identity.installationId
                }?.credentialSerial ?: throw SecurityException("Replica credential serial is unavailable.")
                val request = JSONObject()
                    .put("type", "INVENTORY_LEDGER_CATCH_UP_REQUEST")
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put("payloadVersion", PAYLOAD_VERSION)
                    .put("messageId", messageId)
                    .put("merchantId", identity.merchantId)
                    .put("storeId", identity.storeId)
                    .put("senderDeviceId", identity.deviceId)
                    .put("senderInstallationId", identity.installationId)
                    .put("senderKeyFingerprint", identity.keyFingerprintSha256Hex)
                    .put("senderCredentialSerial", ownCredentialSerial)
                    .put("recipientDeviceId", authorityId)
                    .put("authorityEpoch", identity.trustSnapshot.authorityEpoch)
                    .put("afterSequence", afterSequence)
                    .put("pageSize", InventoryAuthoritySequencePolicy.MAX_CATCH_UP_PAGE_SIZE)
                    .put("nonce", UUID.randomUUID().toString().replace("-", ""))
                    .put("expiresAtEpochSeconds", Math.addExact(trustedNow, MAX_MESSAGE_VALIDITY_SECONDS))
                writeFrame(socket, request.toString())
                val response = JSONObject(readFrame(socket))
                if (response.optString("messageId") != messageId) {
                    throw SecurityException("Authority catch-up response message ID mismatch.")
                }
                if (!response.optBoolean("ok", false) &&
                    response.optString("error") == "INVENTORY_LEDGER_GAP_SNAPSHOT_REQUIRED"
                ) {
                    snapshotRequired = true
                    return@withTrustedAuthoritySocket
                }
                if (!response.optBoolean("ok", false) ||
                    response.optString("type") != "INVENTORY_LEDGER_CATCH_UP_PAGE"
                ) throw SecurityException("Authority rejected the inventory catch-up request.")
                val payloadJson = response.getString("payloadJson")
                val payloadBytes = payloadJson.toByteArray(Charsets.UTF_8)
                val payloadHash = response.getString("payloadSha256")
                if (payloadBytes.size > InventoryAuthoritySyncRepository.MAX_CATCH_UP_PAGE_BYTES ||
                    !sha256Hex(payloadBytes).equals(payloadHash, ignoreCase = true)
                ) throw SecurityException("Signed inventory catch-up page checksum/size is invalid.")
                val signature = Base64.decode(
                    response.getString("signatureBase64Url"),
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
                if (!AndroidKeystoreDeviceKeyStore().verify(authorityCertificate.publicKey, payloadBytes, signature)) {
                    throw SecurityException("Inventory catch-up page signature is invalid.")
                }
                val result = inventoryAuthoritySyncRepository.applySignedPage(
                    payloadJson = payloadJson,
                    payloadSha256 = payloadHash,
                    expectedMerchantId = identity.merchantId,
                    expectedStoreId = identity.storeId,
                    expectedAuthorityDeviceId = authorityId,
                    expectedAuthorityEpoch = identity.trustSnapshot.authorityEpoch,
                    nowEpochMillis = System.currentTimeMillis()
                )
                if (result.decision in setOf(
                        InventoryCatchUpDecision.GAP,
                        InventoryCatchUpDecision.UNKNOWN_PRODUCT
                    )
                ) {
                    snapshotRequired = true
                    return@withTrustedAuthoritySocket
                }
                if (result.decision !in setOf(
                        InventoryCatchUpDecision.APPLIED,
                        InventoryCatchUpDecision.NO_CHANGES
                    )
                ) throw SecurityException("Inventory catch-up rejected: ${result.decision}")
                afterSequence = result.lastAppliedSequence
                hasMore = result.hasMore
            }
            if (snapshotRequired) {
                afterSequence = requestSignedInventorySnapshot(service, identity, authorityId)
                    ?: throw SecurityException("Authority cannot provide a bounded snapshot after a ledger sequence gap.")
                return@repeat
            }
            if (!hasMore) return@withLock
        }
    }

    private suspend fun synchronizeInventoryFromAuthority() {
        if (!started) return
        val identity = currentIdentity ?: return
        if (identity.role != "POS_REPLICA") return
        for (service in resolvedPeers.values.toList()) {
            if (!started) return
            try {
                requestInventoryCatchUp(service, identity)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Replica inventory ledger remains stale until signed catch-up succeeds.", error)
            }
        }
    }

    /**
     * Accepts an inventory-only event from an enrolled replica. The inbox stores the exact
     * bounded request and its deterministic receipt in one Room transaction before ACK.
     * Stock application remains an explicit later authority saga; receiving an event is not
     * permission to mutate canonical stock in this stage.
     */
    /**
     * Applies one PREPARE, COMMIT or CANCEL against the authority's Room database. Replay
     * cursor, request receipt, reservation state and any stock/ledger mutation share one
     * database transaction before the authenticated LAN ACK is written.
     */
    /** Stores a replica-originated catalog request for an explicit decision on the Authority terminal. */
    private suspend fun handleProductCatalogChangeRequest(
        identity: LocalTransportIdentity,
        peer: id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry,
        frame: JSONObject
    ): JSONObject {
        val messageId = frame.getString("messageId")
        val senderId = frame.getString("senderDeviceId")
        val senderInstallationId = frame.getString("senderInstallationId")
        val senderFingerprint = frame.getString("senderKeyFingerprint")
        val senderCredentialSerial = frame.getString("senderCredentialSerial")
        val recipientId = frame.getString("recipientDeviceId")
        val merchantId = frame.getString("merchantId")
        val storeId = frame.getString("storeId")
        val authorityEpoch = frame.getLong("authorityEpoch")
        val sequence = frame.getLong("sequenceNumber")
        val nonce = frame.getString("nonce")
        val expiry = frame.getLong("expiresAtEpochSeconds")
        val idempotencyKey = frame.getString("idempotencyKey")
        val requestSha256 = frame.getString("requestSha256")
        val payload = frame.getString("payloadJson")
        val trustedNow = trustedServerNow(identity)

        require(frame.getInt("protocolVersion") == PROTOCOL_VERSION)
        require(frame.getInt("payloadVersion") == PAYLOAD_VERSION)
        require(identity.role == "INVENTORY_AUTHORITY" &&
            identity.deviceId == identity.trustSnapshot.authorityDeviceId)
        require(peer.status == "APPROVED" && peer.role == "POS_REPLICA")
        require(senderId == peer.deviceId && senderInstallationId == peer.installationId)
        require(senderFingerprint == peer.keyFingerprint && senderCredentialSerial == peer.credentialSerial)
        require(recipientId == identity.deviceId)
        require(merchantId == identity.merchantId && storeId == identity.storeId)
        require(authorityEpoch == identity.trustSnapshot.authorityEpoch && peer.authorityEpoch == authorityEpoch)
        require(messageId.matches(Regex("[A-Fa-f0-9-]{36}")))
        require(nonce.matches(Regex("[A-Za-z0-9_-]{22,64}")))
        require(sequence > 0L && expiry > trustedNow && expiry - trustedNow <= MAX_MESSAGE_VALIDITY_SECONDS)
        require(payload.toByteArray(Charsets.UTF_8).size in 1..MAX_CATALOG_CHANGE_PAYLOAD_BYTES)
        require(idempotencyKey == "catalog-wire:$messageId")
        require(requestSha256 == sha256Hex(payload))
        val body = JSONObject(payload)
        require(body.getString("idempotencyKey").startsWith("catalog-change:"))

        val envelope = DeviceCommandReplayEnvelope(
            merchantId = merchantId,
            storeId = storeId,
            senderDeviceId = senderId,
            senderInstallationId = senderInstallationId,
            authorityEpoch = authorityEpoch,
            sequenceNumber = sequence,
            nonce = nonce,
            expiresAtEpochSeconds = expiry
        )
        val metadata = DurableMessageEnvelope(
            messageId = messageId,
            idempotencyKey = idempotencyKey,
            requestSha256 = requestSha256,
            messageType = "PRODUCT_CATALOG_CHANGE_REQUEST",
            senderDeviceId = senderId,
            senderInstallationId = senderInstallationId,
            senderKeyFingerprint = senderFingerprint,
            senderCredentialSerial = senderCredentialSerial,
            recipientDeviceId = recipientId,
            sequenceNumber = sequence,
            nonce = nonce,
            expiresAtEpochSeconds = expiry,
            requestPayload = payload
        )
        val result = replayRepository.acceptIncomingCommand(
            envelope = envelope,
            metadata = metadata,
            snapshot = identity.trustSnapshot,
            nowElapsedRealtimeMillis = SystemClock.elapsedRealtime(),
            nowEpochMillis = System.currentTimeMillis()
        ) {
            val state = productCatalogChangeRepository.acceptRequestWithinTransaction(
                identity = identity,
                senderDeviceId = senderId,
                senderInstallationId = senderInstallationId,
                payloadJson = payload,
                nowEpochMillis = System.currentTimeMillis()
            )
            DurableCommandResult(
                resultCode = "CATALOG_CHANGE_$state",
                resultPayload = body.getString("requestId")
            )
        }
        val accepted = result.decision in setOf(
            DurableReplayDecision.ACCEPTED,
            DurableReplayDecision.DUPLICATE
        )
        return JSONObject()
            .put("ok", accepted)
            .put("messageId", messageId)
            .put("idempotencyKey", idempotencyKey)
            .put("requestSha256", requestSha256)
            .put("resultCode", result.storedResultCode ?: result.decision.name)
            .put("resultPayload", result.storedResultPayload.orEmpty())
    }

    private suspend fun handleStockReservationCommand(
        identity: LocalTransportIdentity,
        peer: id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry,
        frame: JSONObject
    ): JSONObject {
        val messageId = frame.getString("messageId")
        val commandType = StockCommandType.valueOf(frame.getString("commandType"))
        val senderId = frame.getString("senderDeviceId")
        val senderInstallationId = frame.getString("senderInstallationId")
        val senderFingerprint = frame.getString("senderKeyFingerprint")
        val senderCredentialSerial = frame.getString("senderCredentialSerial")
        val recipientId = frame.getString("recipientDeviceId")
        val merchantId = frame.getString("merchantId")
        val storeId = frame.getString("storeId")
        val authorityEpoch = frame.getLong("authorityEpoch")
        val sequence = frame.getLong("sequenceNumber")
        val nonce = frame.getString("nonce")
        val expiry = frame.getLong("expiresAtEpochSeconds")
        val idempotencyKey = frame.getString("idempotencyKey")
        val requestSha256 = frame.getString("requestSha256")
        val payload = frame.getString("payloadJson")
        val trustedNow = trustedServerNow(identity)

        require(frame.getInt("protocolVersion") == PROTOCOL_VERSION)
        require(frame.getInt("payloadVersion") == PAYLOAD_VERSION)
        require(identity.role == "INVENTORY_AUTHORITY" && identity.deviceId == identity.trustSnapshot.authorityDeviceId)
        require(peer.status == "APPROVED" && peer.role == "POS_REPLICA")
        require(senderId == peer.deviceId && senderInstallationId == peer.installationId)
        require(senderFingerprint == peer.keyFingerprint && senderCredentialSerial == peer.credentialSerial)
        require(recipientId == identity.deviceId)
        require(merchantId == identity.merchantId && storeId == identity.storeId)
        require(authorityEpoch == identity.trustSnapshot.authorityEpoch)
        require(commandType in setOf(
            StockCommandType.RESERVE_STOCK,
            StockCommandType.COMMIT_STOCK,
            StockCommandType.CANCEL_RESERVATION
        ))
        require(messageId.matches(Regex("[A-Fa-f0-9-]{36}")))
        require(idempotencyKey == "stock-command:$messageId")
        require(sequence > 0L && nonce.matches(Regex("[A-Za-z0-9_-]{22,64}")))
        require(expiry > trustedNow && expiry - trustedNow <= MAX_MESSAGE_VALIDITY_SECONDS)
        require(payload.toByteArray(Charsets.UTF_8).size in 1..MAX_STOCK_RESERVATION_PAYLOAD_BYTES)
        require(requestSha256 == sha256Hex(payload))
        val body = JSONObject(payload)
        val envelope = DeviceCommandReplayEnvelope(
            merchantId = merchantId,
            storeId = storeId,
            senderDeviceId = senderId,
            senderInstallationId = senderInstallationId,
            authorityEpoch = authorityEpoch,
            sequenceNumber = sequence,
            nonce = nonce,
            expiresAtEpochSeconds = expiry
        )
        val metadata = DurableMessageEnvelope(
            messageId = messageId,
            idempotencyKey = idempotencyKey,
            requestSha256 = requestSha256,
            messageType = commandType.name,
            senderDeviceId = senderId,
            senderInstallationId = senderInstallationId,
            senderKeyFingerprint = senderFingerprint,
            senderCredentialSerial = senderCredentialSerial,
            recipientDeviceId = recipientId,
            sequenceNumber = sequence,
            nonce = nonce,
            expiresAtEpochSeconds = expiry,
            // The request hash binds the exact payload. Do not persist the short-lived bearer
            // token from COMMIT/CANCEL in the durable generic inbox payload column.
            requestPayload = ""
        )
        val result = replayRepository.acceptIncomingCommand(
            envelope = envelope,
            metadata = metadata,
            snapshot = identity.trustSnapshot,
            nowElapsedRealtimeMillis = SystemClock.elapsedRealtime(),
            nowEpochMillis = System.currentTimeMillis()
        ) {
            when (commandType) {
                StockCommandType.RESERVE_STOCK -> {
                    val lineArray = body.getJSONArray("lines")
                    require(lineArray.length() in 1..StockReservationRepository.MAX_RESERVATION_LINES)
                    val lines = List(lineArray.length()) { index ->
                        val row = lineArray.getJSONObject(index)
                        StockReservationLine(
                            productSyncId = row.getString("productSyncId"),
                            quantity = row.getLong("quantity")
                        )
                    }
                    stockReservationRepository.prepareWithinTransaction(
                        merchantId = merchantId,
                        storeId = storeId,
                        authorityDeviceId = identity.deviceId,
                        authorityEpoch = authorityEpoch,
                        senderDeviceId = senderId,
                        senderInstallationId = senderInstallationId,
                        idempotencyKey = body.getString("idempotencyKey"),
                        cartFingerprint = body.getString("cartFingerprint"),
                        requestedLines = lines,
                        trustedNowEpochSeconds = trustedNow,
                        nowEpochMillis = System.currentTimeMillis()
                    )
                }
                StockCommandType.COMMIT_STOCK -> stockReservationRepository.commitWithinTransaction(
                    merchantId = merchantId,
                    storeId = storeId,
                    authorityDeviceId = identity.deviceId,
                    authorityEpoch = authorityEpoch,
                    senderDeviceId = senderId,
                    senderInstallationId = senderInstallationId,
                    reservationId = body.getString("reservationId"),
                    reservationToken = body.getString("reservationToken"),
                    cartFingerprint = body.getString("cartFingerprint"),
                    trustedNowEpochSeconds = trustedNow,
                    nowEpochMillis = System.currentTimeMillis()
                )
                StockCommandType.CANCEL_RESERVATION -> stockReservationRepository.cancelWithinTransaction(
                    merchantId = merchantId,
                    storeId = storeId,
                    authorityDeviceId = identity.deviceId,
                    authorityEpoch = authorityEpoch,
                    senderDeviceId = senderId,
                    senderInstallationId = senderInstallationId,
                    reservationId = body.getString("reservationId"),
                    reservationToken = body.getString("reservationToken"),
                    cartFingerprint = body.getString("cartFingerprint"),
                    trustedNowEpochSeconds = trustedNow,
                    nowEpochMillis = System.currentTimeMillis()
                )
                else -> throw SecurityException("STOCK_COMMAND_NOT_SUPPORTED")
            }
        }
        val accepted = result.decision in setOf(
            DurableReplayDecision.ACCEPTED,
            DurableReplayDecision.DUPLICATE
        )
        return JSONObject()
            .put("ok", accepted)
            .put("messageId", messageId)
            .put("idempotencyKey", idempotencyKey)
            .put("requestSha256", requestSha256)
            .put("resultCode", result.storedResultCode ?: result.decision.name)
            .put("resultPayload", result.storedResultPayload.orEmpty())
    }

    private suspend fun handleInventoryEventFrame(
        identity: LocalTransportIdentity,
        peer: id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry,
        frame: JSONObject
    ): JSONObject {
        val messageId = frame.getString("messageId")
        val senderId = frame.getString("senderDeviceId")
        val senderInstallationId = frame.getString("senderInstallationId")
        val senderFingerprint = frame.getString("senderKeyFingerprint")
        val senderCredentialSerial = frame.getString("senderCredentialSerial")
        val recipientId = frame.getString("recipientDeviceId")
        val merchantId = frame.getString("merchantId")
        val storeId = frame.getString("storeId")
        val eventId = frame.getString("eventId")
        val idempotencyKey = frame.getString("idempotencyKey")
        val requestSha256 = frame.getString("requestSha256")
        val payload = frame.getString("payloadJson")
        val sequence = frame.getLong("sequenceNumber")
        val authorityEpoch = frame.getLong("authorityEpoch")
        val nonce = frame.getString("nonce")
        val expiry = frame.getLong("expiresAtEpochSeconds")

        require(frame.getInt("protocolVersion") == PROTOCOL_VERSION)
        require(frame.getInt("payloadVersion") == PAYLOAD_VERSION)
        require(identity.role == "INVENTORY_AUTHORITY" && identity.canRelayTrustSnapshots)
        require(identity.deviceId == identity.trustSnapshot.authorityDeviceId)
        require(peer.status == "APPROVED" && peer.role == "POS_REPLICA")
        require(senderId == peer.deviceId && senderInstallationId == peer.installationId)
        require(senderFingerprint == peer.keyFingerprint && senderCredentialSerial == peer.credentialSerial)
        require(recipientId == identity.deviceId)
        require(merchantId == identity.merchantId && storeId == identity.storeId)
        require(authorityEpoch == identity.trustSnapshot.authorityEpoch)
        require(messageId.matches(Regex("[A-Fa-f0-9-]{36}")))
        require(eventId.matches(Regex("[A-Fa-f0-9-]{36}")))
        require(idempotencyKey == "inventory-event:$eventId")
        require(sequence > 0L && nonce.matches(Regex("[A-Za-z0-9_-]{22,64}")))
        require(payload.toByteArray(Charsets.UTF_8).size in 1..InventoryEventOutboxEntity.MAX_PAYLOAD_BYTES)
        require(requestSha256 == sha256Hex(payload))
        val body = JSONObject(payload)
        require(body.getString("eventId") == eventId)
        require(body.getString("productSyncId").length in 1..128)
        require(body.getString("productNameSnapshot").length in 1..256)
        require(body.optString("skuSnapshot").length <= 128)
        require(body.getString("movementType") in StockMovementType.entries.map { it.name })
        require(body.getLong("quantityDelta") != 0L ||
            body.getString("movementType") in setOf(
                StockMovementType.OPENING_BALANCE.name,
                StockMovementType.PRODUCT_TOMBSTONE.name
            ))
        require(body.getLong("occurredAtEpochMillis") > 0L)

        val envelope = DeviceCommandReplayEnvelope(
            merchantId = merchantId,
            storeId = storeId,
            senderDeviceId = senderId,
            senderInstallationId = senderInstallationId,
            authorityEpoch = authorityEpoch,
            sequenceNumber = sequence,
            nonce = nonce,
            expiresAtEpochSeconds = expiry
        )
        val metadata = DurableMessageEnvelope(
            messageId = messageId,
            idempotencyKey = idempotencyKey,
            requestSha256 = requestSha256,
            messageType = InventoryEventOutboxEntity.MESSAGE_TYPE,
            senderDeviceId = senderId,
            senderInstallationId = senderInstallationId,
            senderKeyFingerprint = senderFingerprint,
            senderCredentialSerial = senderCredentialSerial,
            recipientDeviceId = recipientId,
            sequenceNumber = sequence,
            nonce = nonce,
            expiresAtEpochSeconds = expiry,
            requestPayload = payload
        )
        val result = replayRepository.acceptIncomingCommand(
            envelope = envelope,
            metadata = metadata,
            snapshot = identity.trustSnapshot,
            nowElapsedRealtimeMillis = SystemClock.elapsedRealtime(),
            nowEpochMillis = System.currentTimeMillis()
        ) {
            DurableCommandResult(
                resultCode = "INVENTORY_EVENT_STORED",
                resultPayload = eventId
            )
        }
        val accepted = result.decision in setOf(
            DurableReplayDecision.ACCEPTED,
            DurableReplayDecision.DUPLICATE
        )
        return JSONObject()
            .put("ok", accepted)
            .put("messageId", messageId)
            .put("idempotencyKey", idempotencyKey)
            .put("requestSha256", requestSha256)
            .put("resultCode", result.storedResultCode ?: result.decision.name)
            .put("resultPayload", result.storedResultPayload.orEmpty())
    }

    /**
     * Drains the replica outbox only while the production POS foreground LAN lifecycle is
     * active. A failed earlier sequence blocks later events for that same authority.
     */
    /**
     * PREPARE is attempted only against the currently trusted, owner-designated LAN Authority.
     * An unavailable Authority leaves the offline-first checkout path available; a connected
     * Authority's explicit stock rejection is not silently downgraded to offline mode.
     */
    suspend fun prepareStockReservation(
        identity: LocalTransportIdentity,
        lines: List<StockReservationLine>,
        cartFingerprint: String,
        idempotencyKey: String
    ): StockReservationAttempt {
        if (!started || identity.role != "POS_REPLICA" || !identity.canSubmitStockCommands ||
            !isFreshForCommand(identity) || identity.trustSnapshot.authorityDeviceId.isNullOrBlank()
        ) return StockReservationAttempt.Unavailable
        val activeIdentity = currentIdentity ?: return StockReservationAttempt.Unavailable
        if (activeIdentity.deviceId != identity.deviceId ||
            activeIdentity.trustSnapshot.authorityEpoch != identity.trustSnapshot.authorityEpoch ||
            activeIdentity.trustSnapshot.snapshotId != identity.trustSnapshot.snapshotId
        ) return StockReservationAttempt.Unavailable
        if (lines.isEmpty() || lines.size > StockReservationRepository.MAX_RESERVATION_LINES ||
            cartFingerprint != StockReservationRepository.fingerprint(lines) ||
            !idempotencyKey.matches(Regex("[A-Za-z0-9._:-]{8,128}"))
        ) return StockReservationAttempt.Rejected("INVALID_STOCK_RESERVATION_REQUEST")

        val payload = JSONObject()
            .put("idempotencyKey", idempotencyKey)
            .put("cartFingerprint", cartFingerprint)
            .put("lines", org.json.JSONArray().apply {
                lines.sortedBy { it.productSyncId }.forEach { line ->
                    put(
                        JSONObject()
                            .put("productSyncId", line.productSyncId)
                            .put("quantity", line.quantity)
                    )
                }
            })
            .toString()
        val authorityId = identity.trustSnapshot.authorityDeviceId.orEmpty()
        var receivedResponse: JSONObject? = null
        for (service in resolvedPeers.values.toList()) {
            try {
                receivedResponse = exchangeStockReservationCommand(
                    service, identity, authorityId, StockCommandType.RESERVE_STOCK, payload
                )
                if (receivedResponse != null) break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "A stock PREPARE request did not reach the trusted Authority.", error)
            }
        }
        val response = receivedResponse ?: return StockReservationAttempt.Unavailable
        if (!response.optBoolean("ok", false)) {
            return StockReservationAttempt.Rejected(
                response.optString("resultCode", "STOCK_RESERVATION_REJECTED")
            )
        }
        return when (response.optString("resultCode")) {
            StockReservationRepository.RESULT_GRANTED -> {
                val body = JSONObject(response.optString("resultPayload"))
                val grant = StockReservationGrant(
                    reservationId = body.getString("reservationId"),
                    reservationToken = body.getString("reservationToken"),
                    cartFingerprint = body.getString("cartFingerprint"),
                    expiresAtEpochSeconds = body.getLong("expiresAtEpochSeconds")
                )
                val trustedNow = trustedServerNow(identity)
                if (grant.cartFingerprint != cartFingerprint ||
                    grant.expiresAtEpochSeconds <= trustedNow ||
                    grant.expiresAtEpochSeconds - trustedNow > StockReservationRepository.RESERVATION_TTL_SECONDS
                ) return StockReservationAttempt.Rejected("INVALID_STOCK_RESERVATION_GRANT")
                try {
                    stockReservationRepository.persistClientGrant(
                        merchantId = identity.merchantId,
                        storeId = identity.storeId,
                        authorityDeviceId = authorityId,
                        authorityEpoch = identity.trustSnapshot.authorityEpoch,
                        senderDeviceId = identity.deviceId,
                        senderInstallationId = identity.installationId,
                        grant = grant,
                        nowEpochMillis = System.currentTimeMillis()
                    )
                } catch (error: Exception) {
                    runCatching {
                        exchangeStockReservationCommand(
                            resolvedPeers.values.first(),
                            identity,
                            authorityId,
                            StockCommandType.CANCEL_RESERVATION,
                            JSONObject()
                                .put("reservationId", grant.reservationId)
                                .put("reservationToken", grant.reservationToken)
                                .put("cartFingerprint", grant.cartFingerprint)
                                .toString()
                        )
                    }
                    throw error
                }
                StockReservationAttempt.Granted(grant)
            }
            else -> StockReservationAttempt.Rejected(response.optString("resultCode", "STOCK_RESERVATION_REJECTED"))
        }
    }

    /** Sends a durable local catalog request to the currently owner-designated Inventory Authority. */
    suspend fun submitProductCatalogChangeRequest(
        identity: LocalTransportIdentity,
        requestId: String
    ): Boolean {
        flushPendingProductCatalogChangeRequests()
        return productCatalogChangeRepository.getRequest(requestId)?.state in setOf(
            ProductCatalogChangeRepository.STATE_SUBMITTED,
            ProductCatalogChangeRepository.STATE_PENDING,
            ProductCatalogChangeRepository.STATE_APPROVED,
            ProductCatalogChangeRepository.STATE_REJECTED,
            ProductCatalogChangeRepository.STATE_CONFLICT
        )
    }

    private suspend fun sendProductCatalogChangeRequest(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity,
        row: id.berkahtigaputeri.basicpos.data.local.entity.InventoryCatalogChangeRequestEntity
    ): Boolean {
        if (!started || identity.role != "POS_REPLICA" ||
            !identity.canSubmitStockCommands ||
            row.merchantId != identity.merchantId || row.storeId != identity.storeId ||
            row.authorityDeviceId != identity.trustSnapshot.authorityDeviceId ||
            row.authorityEpoch != identity.trustSnapshot.authorityEpoch ||
            row.requestingDeviceId != identity.deviceId ||
            row.requestingInstallationId != identity.installationId
        ) return false
        var accepted = false
        withTrustedAuthoritySocket(
            service, identity, row.authorityDeviceId
        ) { socket, _ ->
            val trustedNow = trustedServerNow(identity)
            val credentialSerial = identity.trustSnapshot.entries.singleOrNull {
                it.deviceId == identity.deviceId && it.installationId == identity.installationId
            }?.credentialSerial ?: throw SecurityException("Replica credential serial is unavailable.")
            val messageId = UUID.randomUUID().toString()
            val sequence = replayRepository.allocateOutboundSequence(
                merchantId = identity.merchantId,
                storeId = identity.storeId,
                localDeviceId = identity.deviceId,
                peerDeviceId = row.authorityDeviceId,
                authorityEpoch = identity.trustSnapshot.authorityEpoch,
                nowEpochMillis = System.currentTimeMillis()
            )
            val payload = productCatalogChangeRepository.requestPayload(row)
            val payloadHash = sha256Hex(payload)
            val wireIdempotencyKey = "catalog-wire:$messageId"
            val frame = JSONObject()
                .put("type", "PRODUCT_CATALOG_CHANGE_REQUEST")
                .put("protocolVersion", PROTOCOL_VERSION)
                .put("payloadVersion", PAYLOAD_VERSION)
                .put("messageId", messageId)
                .put("merchantId", identity.merchantId)
                .put("storeId", identity.storeId)
                .put("senderDeviceId", identity.deviceId)
                .put("senderInstallationId", identity.installationId)
                .put("senderKeyFingerprint", identity.keyFingerprintSha256Hex)
                .put("senderCredentialSerial", credentialSerial)
                .put("recipientDeviceId", row.authorityDeviceId)
                .put("authorityEpoch", identity.trustSnapshot.authorityEpoch)
                .put("sequenceNumber", sequence)
                .put("nonce", UUID.randomUUID().toString().replace("-", ""))
                .put("expiresAtEpochSeconds", Math.addExact(trustedNow, MAX_MESSAGE_VALIDITY_SECONDS))
                .put("idempotencyKey", wireIdempotencyKey)
                .put("requestSha256", payloadHash)
                .put("payloadJson", payload)
            writeFrame(socket, frame.toString())
            val ack = JSONObject(readFrame(socket))
            if (ack.optString("messageId") != messageId ||
                ack.optString("idempotencyKey") != wireIdempotencyKey ||
                ack.optString("requestSha256") != payloadHash
            ) throw SecurityException("Catalog change ACK does not match the exact request.")
            if (!ack.optBoolean("ok", false)) {
                throw SecurityException(ack.optString("resultCode", "CATALOG_CHANGE_REJECTED"))
            }
            val remoteState = ack.optString("resultCode").removePrefix("CATALOG_CHANGE_")
            val localState = when (remoteState) {
                ProductCatalogChangeRepository.STATE_CONFLICT -> ProductCatalogChangeRepository.STATE_CONFLICT
                ProductCatalogChangeRepository.STATE_APPROVED -> ProductCatalogChangeRepository.STATE_APPROVED
                ProductCatalogChangeRepository.STATE_REJECTED -> ProductCatalogChangeRepository.STATE_REJECTED
                ProductCatalogChangeRepository.STATE_PENDING -> ProductCatalogChangeRepository.STATE_PENDING
                else -> ProductCatalogChangeRepository.STATE_SUBMITTED
            }
            productCatalogChangeRepository.markReplicaRequestState(
                row.requestId, localState,
                if (localState == ProductCatalogChangeRepository.STATE_CONFLICT) "REQUEST_IDEMPOTENCY_CONFLICT" else null
            )
            accepted = true
        }
        return accepted
    }

    private suspend fun flushPendingProductCatalogChangeRequests() = catalogChangeMutex.withLock {
        if (!started) return@withLock
        val identity = currentIdentity ?: return@withLock
        val authorityId = identity.trustSnapshot.authorityDeviceId ?: return@withLock
        if (identity.role != "POS_REPLICA" || !identity.canSubmitStockCommands ||
            !isFreshForCommand(identity)
        ) return@withLock
        val rows = productCatalogChangeRepository.queuedReplicaRequests(identity, limit = 10)
        for (row in rows) {
            if (!started) return@withLock
            try {
                var sent = false
                for (service in resolvedPeers.values.toList()) {
                    if (sendProductCatalogChangeRequest(service, identity, row)) {
                        sent = true
                        break
                    }
                }
                if (!sent) return@withLock
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Catalog change request remains queued for retry.", error)
                return@withLock
            }
        }
    }

    /** Tries a just-queued saga completion before returning the receipt to the cashier. */
    suspend fun completeStockReservationNow(reservationId: String): Boolean {
        flushPendingStockReservationCommands()
        return stockReservationRepository.getClientCommand(reservationId) == null
    }

    private suspend fun exchangeStockReservationCommand(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity,
        authorityId: String,
        commandType: StockCommandType,
        payloadJson: String
    ): JSONObject? {
        var response: JSONObject? = null
        withTrustedAuthoritySocket(service, identity, authorityId) { socket, _ ->
            val trustedNow = trustedServerNow(identity)
            val ownCredentialSerial = identity.trustSnapshot.entries.singleOrNull {
                it.deviceId == identity.deviceId && it.installationId == identity.installationId
            }?.credentialSerial ?: throw SecurityException("Replica credential serial is unavailable.")
            val messageId = UUID.randomUUID().toString()
            val idempotencyKey = "stock-command:$messageId"
            val sequence = replayRepository.allocateOutboundSequence(
                merchantId = identity.merchantId,
                storeId = identity.storeId,
                localDeviceId = identity.deviceId,
                peerDeviceId = authorityId,
                authorityEpoch = identity.trustSnapshot.authorityEpoch,
                nowEpochMillis = System.currentTimeMillis()
            )
            val requestSha256 = sha256Hex(payloadJson)
            val frame = JSONObject()
                .put("type", "STOCK_RESERVATION_COMMAND")
                .put("protocolVersion", PROTOCOL_VERSION)
                .put("payloadVersion", PAYLOAD_VERSION)
                .put("messageId", messageId)
                .put("commandType", commandType.name)
                .put("merchantId", identity.merchantId)
                .put("storeId", identity.storeId)
                .put("senderDeviceId", identity.deviceId)
                .put("senderInstallationId", identity.installationId)
                .put("senderKeyFingerprint", identity.keyFingerprintSha256Hex)
                .put("senderCredentialSerial", ownCredentialSerial)
                .put("recipientDeviceId", authorityId)
                .put("authorityEpoch", identity.trustSnapshot.authorityEpoch)
                .put("sequenceNumber", sequence)
                .put("nonce", UUID.randomUUID().toString().replace("-", ""))
                .put("idempotencyKey", idempotencyKey)
                .put("requestSha256", requestSha256)
                .put("expiresAtEpochSeconds", Math.addExact(trustedNow, MAX_MESSAGE_VALIDITY_SECONDS))
                .put("payloadJson", payloadJson)
            writeFrame(socket, frame.toString())
            val ack = JSONObject(readFrame(socket))
            if (ack.optString("messageId") != messageId ||
                ack.optString("idempotencyKey") != idempotencyKey ||
                ack.optString("requestSha256") != requestSha256
            ) throw SecurityException("Stock reservation ACK does not match the exact request.")
            response = ack
        }
        return response
    }

    private suspend fun flushPendingStockReservationCommands() = stockReservationMutex.withLock {
        if (!started) return@withLock
        val identity = currentIdentity ?: return@withLock
        val authorityId = identity.trustSnapshot.authorityDeviceId ?: return@withLock
        if (identity.role != "POS_REPLICA" || !identity.canSubmitStockCommands || !isFreshForCommand(identity)) {
            return@withLock
        }
        val nowMillis = System.currentTimeMillis()
        val batch = stockReservationRepository.dueClientCommands(nowMillis)
        for (row in batch) {
            if (!started) return@withLock
            if (row.merchantId != identity.merchantId ||
                row.storeId != identity.storeId ||
                row.authorityDeviceId != authorityId ||
                row.authorityEpoch != identity.trustSnapshot.authorityEpoch ||
                row.senderDeviceId != identity.deviceId ||
                row.senderInstallationId != identity.installationId
            ) {
                if (row.state == StockReservationRepository.CLIENT_COMMIT_PENDING) {
                    stockReservationRepository.markClientCommandExpired(
                        row.reservationId,
                        "AUTHORITY_SCOPE_CHANGED"
                    )
                } else {
                    stockReservationRepository.completeClientCommand(row.reservationId)
                }
                continue
            }
            val trustedNow = trustedServerNow(identity)
            if (row.expiresAtEpochSeconds <= trustedNow) {
                if (row.state == StockReservationRepository.CLIENT_COMMIT_PENDING) {
                    stockReservationRepository.markClientCommandExpired(row.reservationId)
                } else {
                    stockReservationRepository.completeClientCommand(row.reservationId)
                }
                continue
            }
            val commandType = if (row.state == StockReservationRepository.CLIENT_COMMIT_PENDING) {
                StockCommandType.COMMIT_STOCK
            } else {
                StockCommandType.CANCEL_RESERVATION
            }
            val payload = JSONObject()
                .put("reservationId", row.reservationId)
                .put("reservationToken", row.reservationToken)
                .put("cartFingerprint", row.cartFingerprint)
                .toString()
            try {
                var ack: JSONObject? = null
                for (service in resolvedPeers.values.toList()) {
                    ack = exchangeStockReservationCommand(service, identity, authorityId, commandType, payload)
                    if (ack != null) break
                }
                val response = ack ?: throw IOException("TRUSTED_AUTHORITY_NOT_DISCOVERED")
                if (!response.optBoolean("ok", false)) {
                    throw SecurityException(response.optString("resultCode", "STOCK_RESERVATION_COMMAND_REJECTED"))
                }
                val code = response.optString("resultCode")
                if (commandType == StockCommandType.COMMIT_STOCK) {
                    when (code) {
                        "STOCK_RESERVATION_COMMITTED", "STOCK_RESERVATION_ALREADY_COMMITTED" ->
                            stockReservationRepository.completeClientCommand(row.reservationId)
                        "STOCK_RESERVATION_EXPIRED", "STOCK_RESERVATION_NOT_FOUND",
                        "STOCK_RESERVATION_INVALIDATED" ->
                            stockReservationRepository.markClientCommandExpired(row.reservationId)
                        else -> throw SecurityException("STOCK_RESERVATION_COMMIT_UNCONFIRMED")
                    }
                } else {
                    when (code) {
                        "STOCK_RESERVATION_CANCELLED", "STOCK_RESERVATION_ALREADY_CANCELLED",
                        "STOCK_RESERVATION_EXPIRED", "STOCK_RESERVATION_NOT_FOUND" ->
                            stockReservationRepository.completeClientCommand(row.reservationId)
                        "STOCK_RESERVATION_ALREADY_COMMITTED" ->
                            stockReservationRepository.markClientCommandExpired(row.reservationId)
                        else -> throw SecurityException("STOCK_RESERVATION_CANCEL_UNCONFIRMED")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Stock reservation saga completion remains durable for retry.", error)
                stockReservationRepository.scheduleClientRetry(
                    row,
                    System.currentTimeMillis(),
                    safeFailureCode(error)
                )
            }
        }
    }

    private suspend fun flushInventoryOutbox() = outboxMutex.withLock {
        if (!started) return@withLock
        val identity = currentIdentity ?: return@withLock
        if (identity.role != "POS_REPLICA" || !identity.canSubmitStockCommands ||
            identity.trustSnapshot.authorityDeviceId.isNullOrBlank() ||
            !isFreshForCommand(identity)
        ) return@withLock

        val batch = inventoryOutboxRepository.claimDueBatch(System.currentTimeMillis())
        for (claimed in batch) {
            if (!started) {
                inventoryOutboxRepository.scheduleRetry(claimed, System.currentTimeMillis(), "LIFECYCLE_STOP")
                return@withLock
            }
            try {
                val trustedNow = trustedServerNow(identity)
                val event = inventoryOutboxRepository.renewExpiredEnvelope(claimed.outboxId, trustedNow)
                    ?: throw IllegalStateException("OUTBOX_CLAIM_LOST")
                var ack: JSONObject? = null
                for (service in resolvedPeers.values.toList()) {
                    ack = sendInventoryEventToPeer(service, identity, event)
                    if (ack != null) break
                }
                val acceptedAck = ack ?: throw IOException("TRUSTED_AUTHORITY_NOT_DISCOVERED")
                val resultCode = acceptedAck.getString("resultCode")
                val resultPayload = acceptedAck.getString("resultPayload")
                if (!inventoryOutboxRepository.acknowledge(
                        event,
                        System.currentTimeMillis(),
                        resultCode,
                        resultPayload
                    )
                ) throw IllegalStateException("OUTBOX_ACK_STATE_CHANGED")
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    runCatching {
                        inventoryOutboxRepository.scheduleRetry(
                            claimed, System.currentTimeMillis(), "DELIVERY_CANCELLED"
                        )
                    }
                }
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Inventory event remains in the durable outbox for retry.", error)
                inventoryOutboxRepository.scheduleRetry(
                    claimed,
                    System.currentTimeMillis(),
                    safeFailureCode(error)
                )
            }
        }
    }

    private suspend fun sendInventoryEventToPeer(
        service: NsdServiceInfo,
        identity: LocalTransportIdentity,
        event: InventoryEventOutboxEntity
    ): JSONObject? {
        if (!started || identity.deviceId != event.senderDeviceId ||
            identity.installationId != event.senderInstallationId ||
            identity.merchantId != event.merchantId || identity.storeId != event.storeId ||
            event.authorityEpoch != identity.trustSnapshot.authorityEpoch
        ) return null
        val network = activeWifiBinding()?.network ?: return null
        val host = service.host ?: return null
        val port = service.port.takeIf { it in 1..65535 } ?: return null
        val sslContext = DeviceLanTlsContextFactory.create { currentIdentity }
        val rawSocket = network.socketFactory.createSocket()
        rawSocket.use { raw ->
            raw.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            val secure = sslContext.socketFactory.createSocket(
                raw, host.hostAddress ?: host.hostName, port, true
            ) as SSLSocket
            secure.use { socket ->
                socket.soTimeout = READ_TIMEOUT_MS
                socket.enabledProtocols = supportedTlsProtocols(socket.supportedProtocols)
                socket.startHandshake()
                val peer = identifyPeer(identity, socket.session.peerCertificates) ?: return null
                if (peer.deviceId != event.recipientDeviceId ||
                    peer.status != "APPROVED" ||
                    peer.role != "INVENTORY_AUTHORITY" ||
                    peer.deviceId != identity.trustSnapshot.authorityDeviceId ||
                    peer.authorityEpoch != event.authorityEpoch
                ) return null
                val frame = JSONObject()
                    .put("type", "INVENTORY_EVENT")
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put("payloadVersion", event.payloadVersion)
                    .put("messageId", event.messageId)
                    .put("merchantId", event.merchantId)
                    .put("storeId", event.storeId)
                    .put("senderDeviceId", event.senderDeviceId)
                    .put("senderInstallationId", event.senderInstallationId)
                    .put("senderKeyFingerprint", event.senderKeyFingerprint)
                    .put("senderCredentialSerial", event.senderCredentialSerial)
                    .put("recipientDeviceId", event.recipientDeviceId)
                    .put("authorityEpoch", event.authorityEpoch)
                    .put("sequenceNumber", event.sequenceNumber)
                    .put("nonce", event.nonce)
                    .put("expiresAtEpochSeconds", event.expiresAtEpochSeconds)
                    .put("eventId", event.eventId)
                    .put("idempotencyKey", event.idempotencyKey)
                    .put("requestSha256", sha256Hex(event.payloadJson))
                    .put("payloadJson", event.payloadJson)
                writeFrame(socket, frame.toString())
                val ack = JSONObject(readFrame(socket))
                if (!ack.optBoolean("ok", false) ||
                    ack.optString("messageId") != event.messageId ||
                    ack.optString("idempotencyKey") != event.idempotencyKey ||
                    ack.optString("requestSha256") != sha256Hex(event.payloadJson) ||
                    ack.optString("resultCode").isBlank() ||
                    ack.optString("resultPayload").toByteArray(Charsets.UTF_8).size >
                        InventoryOutboxRepository.MAX_ACK_RESULT_BYTES
                ) throw SecurityException("Inventory event was not durably acknowledged.")
                return ack
            }
        }
    }

    private fun safeFailureCode(error: Exception): String =
        when (error) {
            is SocketTimeoutException -> "LAN_TIMEOUT"
            is SecurityException -> "ACK_OR_TRUST_REJECTED"
            else -> "LAN_DELIVERY_FAILED"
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
        MessageDigest.getInstance("SHA-256").digest(value).joinToString("") { "%02x".format(it.toInt() and 0xff) }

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
        private const val MAX_FRAME_BYTES = 64 * 1024
        private const val MAX_CATALOG_CHANGE_PAYLOAD_BYTES = 8 * 1024
        private const val MAX_STOCK_RESERVATION_PAYLOAD_BYTES = 16 * 1024
        private const val MAX_MESSAGE_VALIDITY_SECONDS = 120L
        private const val POLL_INTERVAL_MILLIS = 60_000L
        private const val OUTBOX_POLL_INTERVAL_MILLIS = 5_000L
        private const val MAX_CATCH_UP_PAGES_PER_SESSION = 5
    }
}
