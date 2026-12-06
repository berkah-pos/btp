package id.berkahtigaputeri.basicpos.data.multiterminal

import android.os.SystemClock
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceLanMutualTlsTest {
    private val keyStore = AndroidKeystoreDeviceKeyStore()

    @Test
    fun enrolledP256PeersCompleteMutualTlsAndExchangeAnAck() {
        val authority = createKey("authority")
        val replica = createKey("replica")
        val executor = Executors.newSingleThreadExecutor()
        val server = serverContext(authority.identity).serverSocketFactory
            .createServerSocket() as SSLServerSocket
        try {
            val protocols = enabledProtocols(server.supportedProtocols)
            server.enabledProtocols = protocols
            server.needClientAuth = true
            server.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1)
            server.soTimeout = SOCKET_TIMEOUT_MILLIS

            val serverTask = executor.submit<String> {
                (server.accept() as SSLSocket).use { peer ->
                    peer.soTimeout = SOCKET_TIMEOUT_MILLIS
                    peer.enabledProtocols = enabledProtocols(peer.supportedProtocols)
                    peer.startHandshake()
                    val peerCertificate = peer.session.peerCertificates.first()
                    val fingerprint = sha256Base64Url(peerCertificate.publicKey.encoded)
                    assertEquals(replica.identity.keyFingerprintBase64Url, fingerprint)
                    peer.outputStream.write(0x5a)
                    peer.outputStream.flush()
                    "AUTHENTICATED"
                }
            }

            val clientContext = serverContext(replica.identity)
            (clientContext.socketFactory.createSocket() as SSLSocket).use { client ->
                client.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort), SOCKET_TIMEOUT_MILLIS)
                client.soTimeout = SOCKET_TIMEOUT_MILLIS
                client.enabledProtocols = enabledProtocols(client.supportedProtocols)
                client.startHandshake()
                val serverFingerprint = sha256Base64Url(client.session.peerCertificates.first().publicKey.encoded)
                assertEquals(authority.identity.keyFingerprintBase64Url, serverFingerprint)
                assertEquals(0x5a, client.inputStream.read())
            }

            assertEquals("AUTHENTICATED", serverTask.get(SOCKET_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS))
        } finally {
            runCatching { server.close() }
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
            deleteKeys(authority, replica)
        }
    }

    @Test
    fun unregisteredTerminalCertificateIsRejectedByPinnedRoster() {
        val authority = createKey("authority")
        val unregistered = createKey("unregistered")
        val executor = Executors.newSingleThreadExecutor()
        val server = serverContext(authority.identity).serverSocketFactory
            .createServerSocket() as SSLServerSocket
        try {
            server.enabledProtocols = enabledProtocols(server.supportedProtocols)
            server.needClientAuth = true
            server.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1)
            server.soTimeout = SOCKET_TIMEOUT_MILLIS

            val serverTask = executor.submit<Boolean> {
                try {
                    (server.accept() as SSLSocket).use { peer ->
                        peer.soTimeout = SOCKET_TIMEOUT_MILLIS
                        peer.enabledProtocols = enabledProtocols(peer.supportedProtocols)
                        peer.startHandshake()
                    }
                    false
                } catch (_: Exception) {
                    true
                }
            }

            val rejected = assertThrows(SSLHandshakeException::class.java) {
                (serverContext(unregistered.identity).socketFactory.createSocket() as SSLSocket).use { client ->
                    client.connect(
                        InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort),
                        SOCKET_TIMEOUT_MILLIS
                    )
                    client.soTimeout = SOCKET_TIMEOUT_MILLIS
                    client.enabledProtocols = enabledProtocols(client.supportedProtocols)
                    client.startHandshake()
                }
            }
            assertNotNull(rejected)
            assertTrue(serverTask.get(SOCKET_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS))
        } finally {
            runCatching { server.close() }
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
            deleteKeys(authority, unregistered)
        }
    }

    private data class TestIdentity(
        val alias: String,
        val identity: LocalTransportIdentity
    )

    private fun createKey(label: String): TestIdentity {
        val alias = "berkahpos-test-" + label + "-" + UUID.randomUUID().toString().replace("-", "")
        val publicKey = keyStore.create(alias)
        val fingerprint = sha256Base64Url(
            Base64.decode(
                publicKey.publicKeySpkiBase64Url,
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
        )
        val authorityId = "authority-" + alias.takeLast(8)
        val replicaId = "replica-" + alias.takeLast(8)
        val deviceId = if (label == "authority") authorityId else replicaId
        val installationId = "install-" + UUID.randomUUID().toString().take(8)
        val peerDeviceId = if (label == "authority") "replica-peer-0001" else "authority-peer-0001"
        val peerInstallId = "peer-install-0001"
        val peerFingerprint = "peer-key-fingerprint-placeholder"
        val issuedAt = System.currentTimeMillis() / 1000
        val selfEntry = DeviceTrustEntry(
            deviceId = deviceId,
            installationId = installationId,
            status = "APPROVED",
            role = if (label == "authority") "INVENTORY_AUTHORITY" else "POS_REPLICA",
            authorityEpoch = 5,
            keyFingerprint = fingerprint,
            credentialSerial = "credential-serial-test-0000000001",
            credentialVersion = 1
        )
        val peerEntry = DeviceTrustEntry(
            deviceId = peerDeviceId,
            installationId = peerInstallId,
            status = "APPROVED",
            role = if (label == "authority") "POS_REPLICA" else "INVENTORY_AUTHORITY",
            authorityEpoch = 5,
            keyFingerprint = peerFingerprint,
            credentialSerial = "peer-credential-serial-000000001",
            credentialVersion = 1
        )
        val authority = if (label == "authority") deviceId else peerDeviceId
        val snapshot = DeviceTrustSnapshot(
            issuer = DeviceTrustPolicy.EXPECTED_ISSUER,
            audience = DeviceTrustPolicy.SNAPSHOT_AUDIENCE,
            snapshotId = "tls-snapshot-" + UUID.randomUUID().toString(),
            merchantId = "merchant-tls-test",
            storeId = "store-tls-test",
            requesterDeviceId = deviceId,
            requesterInstallationId = installationId,
            challengeId = "challenge-tls-test",
            challengeNonceSha256 = "nonce-hash-tls-test",
            authorityDeviceId = authority,
            authorityEpoch = 5,
            trustVersion = 1,
            issuedAtEpochSeconds = issuedAt,
            notBeforeEpochSeconds = issuedAt,
            expiresAtEpochSeconds = issuedAt + 300,
            entries = listOf(selfEntry, peerEntry)
        )
        val identity = LocalTransportIdentity(
            deviceId = deviceId,
            installationId = installationId,
            merchantId = "merchant-tls-test",
            storeId = "store-tls-test",
            role = selfEntry.role,
            keyAlias = alias,
            publicKeySpkiBase64Url = publicKey.publicKeySpkiBase64Url,
            keyFingerprintBase64Url = fingerprint,
            trustSnapshotJws = "test-jws-not-used-by-tls-context",
            trustSnapshot = snapshot,
            receivedElapsedRealtimeMillis = SystemClock.elapsedRealtime()
        )
        return TestIdentity(alias, identity)
    }

    private fun serverContext(identity: LocalTransportIdentity) =
        DeviceLanTlsContextFactory.create { identity }

    private fun deleteKeys(vararg identities: TestIdentity) {
        identities.forEach { runCatching { keyStore.delete(it.alias) } }
    }

    private fun enabledProtocols(supported: Array<String>): Array<String> =
        listOf("TLSv1.3", "TLSv1.2").filter { it in supported }.toTypedArray()

    private fun sha256Base64Url(value: ByteArray): String =
        Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(value),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )

    companion object {
        private const val SOCKET_TIMEOUT_MILLIS = 5_000
    }
}
