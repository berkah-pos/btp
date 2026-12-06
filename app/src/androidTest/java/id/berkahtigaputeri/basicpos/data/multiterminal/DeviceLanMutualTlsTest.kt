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
        val authorityKey = createKey("authority")
        val replicaKey = createKey("replica")
        val authority = createIdentity(authorityKey, replicaKey, isAuthority = true)
        val replica = createIdentity(replicaKey, authorityKey, isAuthority = false)
        val executor = Executors.newSingleThreadExecutor()
        val server = serverContext(authority).serverSocketFactory
            .createServerSocket() as SSLServerSocket
        try {
            server.enabledProtocols = enabledProtocols(server.supportedProtocols)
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
                    assertEquals(replica.keyFingerprintBase64Url, fingerprint)
                    peer.outputStream.write(0x5a)
                    peer.outputStream.flush()
                    "AUTHENTICATED"
                }
            }

            (serverContext(replica).socketFactory.createSocket() as SSLSocket).use { client ->
                client.connect(
                    InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort),
                    SOCKET_TIMEOUT_MILLIS
                )
                client.soTimeout = SOCKET_TIMEOUT_MILLIS
                client.enabledProtocols = enabledProtocols(client.supportedProtocols)
                client.startHandshake()
                val serverFingerprint = sha256Base64Url(
                    client.session.peerCertificates.first().publicKey.encoded
                )
                assertEquals(authority.keyFingerprintBase64Url, serverFingerprint)
                assertEquals(0x5a, client.inputStream.read())
            }

            assertEquals("AUTHENTICATED", serverTask.get(SOCKET_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS))
        } finally {
            runCatching { server.close() }
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
            deleteKeys(authorityKey, replicaKey)
        }
    }

    @Test
    fun unregisteredTerminalCertificateIsRejectedByPinnedRoster() {
        val authorityKey = createKey("authority")
        val replicaKey = createKey("replica")
        val unregisteredKey = createKey("unregistered")
        val authority = createIdentity(authorityKey, replicaKey, isAuthority = true)
        val unregistered = createIdentity(unregisteredKey, authorityKey, isAuthority = false)
        val executor = Executors.newSingleThreadExecutor()
        val server = serverContext(authority).serverSocketFactory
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
                (serverContext(unregistered).socketFactory.createSocket() as SSLSocket).use { client ->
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
            deleteKeys(authorityKey, replicaKey, unregisteredKey)
        }
    }

    private data class TestKey(
        val alias: String,
        val keyFingerprintBase64Url: String,
        val publicKeySpkiBase64Url: String
    )

    private fun createKey(label: String): TestKey {
        val alias = "berkahpos-test-" + label + "-" + UUID.randomUUID().toString().replace("-", "")
        val publicKey = keyStore.create(alias)
        val spki = Base64.decode(
            publicKey.publicKeySpkiBase64Url,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return TestKey(
            alias,
            sha256Base64Url(spki),
            publicKey.publicKeySpkiBase64Url
        )
    }

    private fun createIdentity(
        key: TestKey,
        other: TestKey,
        isAuthority: Boolean
    ): LocalTransportIdentity {
        val authorityId = "device-authority-0001"
        val replicaId = "device-replica-0001"
        val authorityInstall = "install-authority-01"
        val replicaInstall = "install-replica-001"
        val authority = DeviceTrustEntry(
            deviceId = authorityId,
            installationId = authorityInstall,
            status = "APPROVED",
            role = "INVENTORY_AUTHORITY",
            authorityEpoch = 5,
            keyFingerprint = if (isAuthority) key.keyFingerprintBase64Url else other.keyFingerprintBase64Url,
            credentialSerial = "authority-credential-serial-0001",
            credentialVersion = 1
        )
        val replica = DeviceTrustEntry(
            deviceId = replicaId,
            installationId = replicaInstall,
            status = "APPROVED",
            role = "POS_REPLICA",
            authorityEpoch = 5,
            keyFingerprint = if (isAuthority) other.keyFingerprintBase64Url else key.keyFingerprintBase64Url,
            credentialSerial = "replica-credential-serial-000001",
            credentialVersion = 1
        )
        val self = if (isAuthority) authority else replica
        val now = System.currentTimeMillis() / 1000
        val snapshot = DeviceTrustSnapshot(
            issuer = DeviceTrustPolicy.EXPECTED_ISSUER,
            audience = DeviceTrustPolicy.SNAPSHOT_AUDIENCE,
            snapshotId = "tls-snapshot-" + UUID.randomUUID(),
            merchantId = "merchant-tls-test",
            storeId = "store-tls-test",
            requesterDeviceId = self.deviceId,
            requesterInstallationId = self.installationId,
            challengeId = "challenge-tls-test",
            challengeNonceSha256 = "nonce-hash-tls-test",
            authorityDeviceId = authorityId,
            authorityEpoch = 5,
            trustVersion = 1,
            issuedAtEpochSeconds = now,
            notBeforeEpochSeconds = now,
            expiresAtEpochSeconds = now + 300,
            entries = listOf(authority, replica)
        )
        return LocalTransportIdentity(
            deviceId = self.deviceId,
            installationId = self.installationId,
            merchantId = "merchant-tls-test",
            storeId = "store-tls-test",
            role = self.role,
            keyAlias = key.alias,
            publicKeySpkiBase64Url = key.publicKeySpkiBase64Url,
            keyFingerprintBase64Url = key.keyFingerprintBase64Url,
            trustSnapshotJws = "test-jws-not-used-by-tls-context",
            trustSnapshot = snapshot,
            receivedElapsedRealtimeMillis = SystemClock.elapsedRealtime()
        )
    }

    private fun serverContext(identity: LocalTransportIdentity) =
        DeviceLanTlsContextFactory.create { identity }

    private fun deleteKeys(vararg keys: TestKey) {
        keys.forEach { runCatching { keyStore.delete(it.alias) } }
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
