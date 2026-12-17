package id.berkahtigaputeri.basicpos.data.licensing

/**
 * Production Ed25519 public key only. The matching encrypted private key is not part
 * of the Android repository, Gradle configuration, APK, or application assets.
 */
internal object LicenseKeyConfiguration {
    const val PRODUCTION_PUBLIC_KEY_SPKI_BASE64 =
        "MCowBQYDK2VwAyEA8aV1txno6o2lnD2WtkUT7svsMb7dvTl+y5O8NH2pT7M="

    const val PRODUCTION_PUBLIC_KEY_SHA256 =
        "1faa9a01f45de48972aefe62a58a772cbc7e9517101858a09b43a7bcbacbf51f"
}
