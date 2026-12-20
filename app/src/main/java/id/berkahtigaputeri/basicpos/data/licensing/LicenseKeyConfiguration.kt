package id.berkahtigaputeri.basicpos.data.licensing

/**
 * Production Ed25519 public keys only. The matching private key is never part of
 * the Android repository, Gradle configuration, APK, or application assets.
 *
 * Production currently has the v1 public key. The v2 production SPKI must be supplied
 * by the owner after offline key generation/staging verification; TEST fixture keys
 * must never be copied here.
 */
internal object LicenseKeyConfiguration {
    const val PRODUCTION_PUBLIC_KEY_V1_SPKI_BASE64 =
        "MCowBQYDK2VwAyEA8aV1txno6o2lnD2WtkUT7svsMb7dvTl+y5O8NH2pT7M="

    const val PRODUCTION_PUBLIC_KEY_SHA256 =
        "1faa9a01f45de48972aefe62a58a772cbc7e9517101858a09b43a7bcbacbf51f"

    val PRODUCTION_PUBLIC_KEYS_SPKI_BASE64: Map<Int, String> = mapOf(
        1 to PRODUCTION_PUBLIC_KEY_V1_SPKI_BASE64,
        2 to ""
    )

    // Retained only for the existing v1 fingerprint regression test.
    const val PRODUCTION_PUBLIC_KEY_SPKI_BASE64 = PRODUCTION_PUBLIC_KEY_V1_SPKI_BASE64
}
