package id.berkahtigaputeri.basicpos.data.licensing

/**
 * Embedded Ed25519 public keys only. Private signing keys are never part of Android source.
 * The v2 public key is intentionally empty until the owner supplies the matching, approved
 * rotation key. Do not duplicate v1 or generate a replacement key as a placeholder.
 */
internal object LicenseKeyConfiguration {
    const val PRODUCTION_PUBLIC_KEY_V1_SPKI_BASE64 =
        "MCowBQYDK2VwAyEA8aV1txno6o2lnD2WtkUT7svsMb7dvTl+y5O8NH2pT7M="

    const val PRODUCTION_PUBLIC_KEY_V2_SPKI_BASE64 = ""

    const val PRODUCTION_PUBLIC_KEY_SHA256 =
        "1faa9a01f45de48972aefe62a58a772cbc7e9517101858a09b43a7bcbacbf51f"

    const val PRODUCTION_PUBLIC_KEY_SPKI_BASE64 = PRODUCTION_PUBLIC_KEY_V1_SPKI_BASE64

    val PUBLIC_KEYS_BY_VERSION: Map<Int, String> = buildMap {
        put(1, PRODUCTION_PUBLIC_KEY_V1_SPKI_BASE64)
        if (PRODUCTION_PUBLIC_KEY_V2_SPKI_BASE64.isNotBlank()) {
            put(2, PRODUCTION_PUBLIC_KEY_V2_SPKI_BASE64)
        }
    }
}
