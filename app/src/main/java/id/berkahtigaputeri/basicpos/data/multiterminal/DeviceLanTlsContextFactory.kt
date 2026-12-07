package id.berkahtigaputeri.basicpos.data.multiterminal

import android.util.Base64
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustReceipt
import java.net.Socket
import java.security.KeyStore
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.MessageDigest
import java.security.Principal
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager

/**
 * Creates a mutual-TLS context using only the enrolled installation alias from Android Keystore.
 * Peer trust is an issuer-signed same-store SPKI roster pin, not public CA or DNS name trust.
 */
internal object DeviceLanTlsContextFactory {
    fun create(identityProvider: () -> LocalTransportIdentity?): SSLContext {
        val identity = identityProvider()
            ?: throw IllegalStateException("Local terminal identity is unavailable.")
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        require(keyStore.containsAlias(identity.keyAlias)) {
            "Registered terminal key alias is missing from Android Keystore."
        }
        val privateKey = keyStore.getKey(identity.keyAlias, null) as? PrivateKey
            ?: throw IllegalStateException("Registered terminal private key is unavailable.")
        val keyInfo = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            .getKeySpec(privateKey, KeyInfo::class.java)
        check(KeyProperties.DIGEST_NONE in keyInfo.digests) {
            "Registered terminal key is not authorized for Android TLS raw ECDSA signing. " +
                "Complete Owner-approved key rotation or re-enrollment before enabling LAN."
        }
        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(keyStore, null)
        val delegate = keyManagerFactory.keyManagers.filterIsInstance<X509KeyManager>().firstOrNull()
            ?: throw IllegalStateException("Android Keystore did not provide an X.509 key manager.")
        val keyManager = SingleAliasKeyManager(delegate, identity.keyAlias)
        val trustManager = PinnedPeerTrustManager(identityProvider)
        return SSLContext.getInstance("TLS").apply {
            init(
                arrayOf<KeyManager>(keyManager),
                arrayOf(trustManager),
                SecureRandom()
            )
        }
    }

    private class PinnedPeerTrustManager(
        private val identityProvider: () -> LocalTransportIdentity?
    ) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            verifyPinnedPeer(chain)
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            verifyPinnedPeer(chain)
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

        private fun verifyPinnedPeer(chain: Array<X509Certificate>) {
            if (chain.isEmpty()) throw CertificateException("Peer certificate chain is empty.")
            val publicKey = chain[0].publicKey
            if (publicKey !is ECPublicKey || publicKey.params.curve.field.fieldSize != 256) {
                throw CertificateException("Peer key is not P-256 EC.")
            }
            val fingerprint = sha256Base64Url(publicKey.encoded)
            val identity = identityProvider()
                ?: throw CertificateException("Local trust roster is unavailable.")
            val entry = identity.trustSnapshot.entries.singleOrNull {
                it.keyFingerprint == fingerprint && it.deviceId != identity.deviceId
            } ?: throw CertificateException("Peer key fingerprint is not trusted.")
            val receipt = DeviceTrustReceipt(
                identity.trustSnapshot,
                identity.receivedElapsedRealtimeMillis
            )
            if (!DeviceTrustPolicy.isTrustedTransportPeer(
                    receipt = receipt,
                    peerDeviceId = entry.deviceId,
                    peerInstallationId = entry.installationId,
                    peerFingerprint = fingerprint,
                    nowElapsedRealtimeMillis = android.os.SystemClock.elapsedRealtime()
                )
            ) {
                throw CertificateException("Peer is not in the bounded same-store trust anchor.")
            }
        }
    }

    private class SingleAliasKeyManager(
        private val delegate: X509KeyManager,
        private val alias: String
    ) : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
            if (available(keyType)) arrayOf(alias) else null

        override fun chooseClientAlias(
            keyType: Array<out String>?,
            issuers: Array<out Principal>?,
            socket: Socket?
        ): String? = if (keyType?.any(::available) == true) alias else null

        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
            if (available(keyType)) arrayOf(alias) else null

        override fun chooseServerAlias(
            keyType: String?,
            issuers: Array<out Principal>?,
            socket: Socket?
        ): String? = if (available(keyType)) alias else null

        override fun chooseEngineClientAlias(
            keyType: Array<out String>?,
            issuers: Array<out Principal>?,
            engine: SSLEngine?
        ): String? = if (keyType?.any(::available) == true) alias else null

        override fun chooseEngineServerAlias(
            keyType: String?,
            issuers: Array<out Principal>?,
            engine: SSLEngine?
        ): String? = if (available(keyType)) alias else null

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            if (alias == this.alias) delegate.getCertificateChain(alias) else null

        override fun getPrivateKey(alias: String?) =
            if (alias == this.alias) delegate.getPrivateKey(alias) else null

        private fun available(keyType: String?): Boolean =
            !keyType.isNullOrBlank() &&
                (keyType.contains("EC", ignoreCase = true) || keyType.contains("ECDSA", ignoreCase = true)) &&
                delegate.getCertificateChain(alias)?.isNotEmpty() == true &&
                delegate.getPrivateKey(alias) != null
    }

    private fun sha256Base64Url(value: ByteArray): String =
        Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(value),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
}
