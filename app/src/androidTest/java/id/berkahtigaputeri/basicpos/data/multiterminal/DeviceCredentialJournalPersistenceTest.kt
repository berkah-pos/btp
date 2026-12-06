package id.berkahtigaputeri.basicpos.data.multiterminal

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DeviceCredentialJournalPersistenceTest {

    @Test
    fun credentialIssuanceJournalPersistsExactChallengeAndProofUntilVerifiedCommit() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val journal = CredentialIssuanceJournal(
            context,
            "ocde-test-issuance-${UUID.randomUUID().toString().replace("-", "")}"
        )
        val now = System.currentTimeMillis()
        val pending = PendingCredentialIssuance(
            deviceId = "a".repeat(32),
            installationId = "b".repeat(32),
            challengeId = "challenge-00000001",
            nonce = "n".repeat(32),
            issuedAtEpochMillis = now,
            expiresAtEpochMillis = now + 120_000L,
            signatureDerBase64Url = "s".repeat(64)
        )

        journal.save(pending)

        assertEquals(
            "The exact challenge, nonce and Keystore proof must remain available after the request is sent.",
            pending,
            journal.read()
        )

        journal.clear()
        assertNull(journal.read())
    }

    @Test
    fun rotationJournalPersistsBothKeyProofsAndCandidateCredentialWithoutPrivateKeyMaterial() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val keyStore = AndroidKeystoreDeviceKeyStore()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val oldAlias = "berkahpos-old$suffix"
        val newAlias = "berkahpos-new$suffix"
        val journal = DeviceKeyRotationJournal(
            context,
            "ocde-test-rotation-$suffix"
        )
        val now = System.currentTimeMillis()

        try {
            keyStore.create(oldAlias)
            val replacementKey = keyStore.create(newAlias)
            val metadata = DeviceIdentityMetadata.from(
                deviceId = "c".repeat(32),
                installationId = "d".repeat(32),
                publicKey = replacementKey,
                createdAtEpochMillis = now
            )
            val requestMessage = "OCDE-TEST-REQUEST|$suffix".toByteArray(Charsets.UTF_8)
            val activationMessage = "OCDE-TEST-ACTIVATE|$suffix".toByteArray(Charsets.UTF_8)
            val rotation = PendingDeviceKeyRotation(
                oldKeyAlias = oldAlias,
                newIdentity = metadata,
                rotationId = UUID.randomUUID().toString(),
                stage = "ACTIVATION_PROVED",
                requestNonce = "r".repeat(32),
                requestIssuedAtEpochMillis = now,
                requestExpiresAtEpochMillis = now + 120_000L,
                requestOldSignatureDerBase64Url = encode(keyStore.sign(oldAlias, requestMessage)),
                requestNewSignatureDerBase64Url = encode(keyStore.sign(newAlias, requestMessage)),
                activationNonce = "a".repeat(32),
                activationIssuedAtEpochMillis = now + 1_000L,
                candidateCredentialJws = "header.payload.signature",
                activationOldSignatureDerBase64Url = encode(keyStore.sign(oldAlias, activationMessage)),
                activationNewSignatureDerBase64Url = encode(keyStore.sign(newAlias, activationMessage))
            )

            journal.save(rotation)

            assertEquals(
                "The complete dual-key receipt must be recoverable without exporting either private key.",
                rotation,
                journal.read()
            )

            journal.clear()
            assertNull(journal.read())
        } finally {
            journal.clear()
            runCatching { keyStore.delete(oldAlias) }
            runCatching { keyStore.delete(newAlias) }
        }
    }

    private fun encode(value: ByteArray): String =
        Base64.encodeToString(
            value,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
}
