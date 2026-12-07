package id.berkahtigaputeri.basicpos.data.multiterminal

import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCredentialClaims

/**
 * Narrow application-credential verification boundary.
 *
 * Implementations must be rooted in configured issuer public material and must not trust
 * self-signed peer credentials. This interface is independent of Compose and UI code.
 */
internal interface DeviceCredentialVerifier {
    fun verifyCredential(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String,
        expectedDeviceId: String,
        expectedInstallationId: String,
        expectedKeyFingerprint: String,
        expectedMerchantId: String,
        expectedStoreId: String,
        expectedRole: String,
        expectedAuthorityEpoch: Long,
        expectedChallengeId: String,
        expectedNonce: String,
        challengeIssuedAtEpochMillis: Long
    ): DeviceCredentialClaims?

    fun verifyCachedCredential(
        jws: String,
        issuerPublicJwk: String,
        expectedKeyId: String
    ): DeviceCredentialClaims?
}
