package id.berkahtigaputeri.basicpos.data.multiterminal

import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import org.junit.Assert.assertEquals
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
        val authority = createIdentity(
            localKey = authorityKey,
            authorityKey = authorityKey,
            replicaKey = replicaKey,
            isAuthority = true
        )
        val replica = createIdentity(
            localKey = replicaKey,
            authorityKey = authorityKey,
            replicaKey = replicaKey,
            isAuthority = false
        )
        val executor = Executors.newSingleThreadExecutor()
        val server = serverContext(authority).serverSocketFactory
            .createServerSocket() as SSLServerSocket
        try {
            server.enabledProtocols = enabledProtocols(server.supportedProtocols)
            server.needClientAuth = true
            server.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1)
            server.soTimeout = SOCKET_TIMEOUT_MILLIS

            val serverTask = executor.submit<String> {
                try {
                    (server.accept() as SSLSocket).use { peer ->
                        peer.soTimeout = SOCKET_TIMEOUT_MILLIS
                        peer.enabledProtocols = enabledProtocols(peer.supportedProtocols)
                        peer.startHandshake()
                        val peerCertificate = peer.session.peerCertificates.first()
                        val fingerprint = sha256Hex(peerCertificate.publicKey.encoded)
                        assertEquals(replica.keyFingerprintSha256Hex, fingerprint)
                        peer.outputStream.write(0x5a)
                        peer.outputStream.flush()
                        "AUTHENTICATED"
                    }
                } catch (error: Exception) {
                    "SERVER_FAILURE: " + error.javaClass.simpleName + ": " + error.message
                }
            }

            val clientFailure = runCatching {
                (serverContext(replica).socketFactory.createSocket() as SSLSocket).use { client ->
                    client.connect(
                        InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort),
                        SOCKET_TIMEOUT_MILLIS
                    )
                    client.soTimeout = SOCKET_TIMEOUT_MILLIS
                    client.enabledProtocols = enabledProtocols(client.supportedProtocols)
                    client.startHandshake()
                    val serverFingerprint = sha256Hex(
                        client.session.peerCertificates.first().publicKey.encoded
                    )
                    assertEquals(authority.keyFingerprintSha256Hex, serverFingerprint)
                    assertEquals(0x5a, client.inputStream.read())
                }
            }.exceptionOrNull()

            val serverResult = runCatching {
                serverTask.get(SOCKET_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
            }.getOrElse { failure -> "SERVER_FAILURE: " + failure.javaClass.simpleName + ": " + failure.message }
            assertEquals(
                "Client-side mTLS diagnostic: ${clientFailure?.javaClass?.simpleName}: ${clientFailure?.message}; " +
                    "server-side result: $serverResult",
                null,
                clientFailure
            )
            assertEquals("Server-side mTLS diagnostic: " + serverResult, "AUTHENTICATED", serverResult)
        } finally {
            runCatching { server.close() }
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
            deleteKeys(authorityKey, replicaKey)
        }
    }

    @Test
    fun legacySigningKeyWithoutRawDigestAuthorizationIsRejectedBeforeTls() {
        val legacyAlias = testAlias("legacy")
        val authorityKey = createKey("authority")
        try {
            val generator = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC,
                "AndroidKeyStore"
            )
            generator.initialize(
                KeyGenParameterSpec.Builder(
                    legacyAlias,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
                )
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false)
                    .build()
            )
            val legacyPair = generator.generateKeyPair()
            val encoded = legacyPair.public.encoded
            val legacyKey = TestKey(
                alias = legacyAlias,
                keyFingerprintSha256Hex = sha256Hex(encoded),
                publicKeySpkiBase64Url = Base64.encodeToString(
                    encoded,
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
            )
            val identity = createIdentity(
                localKey = legacyKey,
                authorityKey = authorityKey,
                replicaKey = legacyKey,
                isAuthority = false
            )
            val failure = assertThrows(IllegalStateException::class.java) {
                serverContext(identity)
            }
            assertTrue(failure.message.orEmpty().contains("Owner-approved key rotation"))
        } finally {
            runCatching { keyStore.delete(legacyAlias) }
            deleteKeys(authorityKey)
        }
    }

    @Test
    fun unregisteredTerminalCertificateIsRejectedByPinnedRoster() {
        val authorityKey = createKey("authority")
        val replicaKey = createKey("replica")
        val unregisteredKey = createKey("unregistered")
        val authority = createIdentity(
            localKey = authorityKey,
            authorityKey = authorityKey,
            replicaKey = replicaKey,
            isAuthority = true
        )
        val unregistered = createIdentity(
            localKey = unregisteredKey,
            authorityKey = authorityKey,
            replicaKey = replicaKey,
            isAuthority = false,
            isUnregistered = true
        )
        val executor = Executors.newSingleThreadExecutor()
        val server = serverContext(authority).serverSocketFactory
            .createServerSocket() as SSLServerSocket
        try {
            server.enabledProtocols = enabledProtocols(server.supportedProtocols)
            server.needClientAuth = true
            server.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1)
            server.soTimeout = SOCKET_TIMEOUT_MILLIS

            val serverTask = executor.submit<String> {
                try {
                    (server.accept() as SSLSocket).use { peer ->
                        peer.soTimeout = SOCKET_TIMEOUT_MILLIS
                        peer.enabledProtocols = enabledProtocols(peer.supportedProtocols)
                        peer.startHandshake()
                        // A successful handshake must produce an application ACK. If the
                        // certificate is unregistered, the server trust manager must abort
                        // before this byte can be sent.
                        peer.outputStream.write(0x5a)
                        peer.outputStream.flush()
                    }
                    "ACK_SENT"
                } catch (error: Exception) {
                    generateSequence<Throwable>(error) { it.cause }
                        .joinToString(" | ") { cause ->
                            cause.javaClass.simpleName + ": " + cause.message.orEmpty()
                        }
                }
            }

            val clientReceivedAck = runCatching {
                (serverContext(unregistered).socketFactory.createSocket() as SSLSocket).use { client ->
                    client.connect(
                        InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort),
                        SOCKET_TIMEOUT_MILLIS
                    )
                    client.soTimeout = SOCKET_TIMEOUT_MILLIS
                    client.enabledProtocols = enabledProtocols(client.supportedProtocols)
                    client.startHandshake()
                    client.inputStream.read() == 0x5a
                }
            }.getOrDefault(false)

            val serverResult = serverTask.get(
                SOCKET_TIMEOUT_MILLIS.toLong(),
                TimeUnit.MILLISECONDS
            )
            assertTrue(
                "Server must reject the unregistered SPKI fingerprint via its pinned roster: " + serverResult,
                serverResult.contains("Peer key fingerprint is not trusted.")
            )
            assertTrue(
                "An unregistered terminal must never receive the authenticated LAN ACK.",
                !clientReceivedAck
            )
        } finally {
            runCatching { server.close() }
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
            deleteKeys(authorityKey, replicaKey, unregisteredKey)
        }
    }

    private data class TestKey(
        val alias: String,
        val keyFingerprintSha256Hex: String,
        val publicKeySpkiBase64Url: String
    )

    private fun testAlias(label: String): String =
        "berkahpos-test-" + label + "-" + UUID.randomUUID().toString().replace("-", "")

    private fun createKey(label: String): TestKey {
        val alias = testAlias(label)
        val publicKey = keyStore.create(alias)
        val spki = Base64.decode(
            publicKey.publicKeySpkiBase64Url,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return TestKey(
            alias,
            sha256Hex(spki),
            publicKey.publicKeySpkiBase64Url
        )
    }

    private fun createIdentity(
        localKey: TestKey,
        authorityKey: TestKey,
        replicaKey: TestKey,
        isAuthority: Boolean,
        isUnregistered: Boolean = false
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
            keyFingerprint = authorityKey.keyFingerprintSha256Hex,
            credentialSerial = "authority-credential-serial-0001",
            credentialVersion = 1
        )
        val replica = DeviceTrustEntry(
            deviceId = replicaId,
            installationId = replicaInstall,
            status = "APPROVED",
            role = "POS_REPLICA",
            authorityEpoch = 5,
            keyFingerprint = replicaKey.keyFingerprintSha256Hex,
            credentialSerial = "replica-credential-serial-000001",
            credentialVersion = 1
        )
        val deviceId = when {
            isAuthority -> authorityId
            isUnregistered -> "device-unregistered-0001"
            else -> replicaId
        }
        val installationId = when {
            isAuthority -> authorityInstall
            isUnregistered -> "install-unregistered-001"
            else -> replicaInstall
        }
        val role = if (isAuthority) "INVENTORY_AUTHORITY" else "POS_REPLICA"
        val now = System.currentTimeMillis() / 1000
        val snapshot = DeviceTrustSnapshot(
            issuer = DeviceTrustPolicy.EXPECTED_ISSUER,
            audience = DeviceTrustPolicy.SNAPSHOT_AUDIENCE,
            snapshotId = "tls-snapshot-" + UUID.randomUUID(),
            merchantId = "merchant-tls-test",
            storeId = "store-tls-test",
            requesterDeviceId = deviceId,
            requesterInstallationId = installationId,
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
            deviceId = deviceId,
            installationId = installationId,
            merchantId = "merchant-tls-test",
            storeId = "store-tls-test",
            role = role,
            keyAlias = localKey.alias,
            publicKeySpkiBase64Url = localKey.publicKeySpkiBase64Url,
            keyFingerprintSha256Hex = localKey.keyFingerprintSha256Hex,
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

    private fun sha256Hex(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(value).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        private const val SOCKET_TIMEOUT_MILLIS = 5_000
    }
}
