package id.berkahtigaputeri.basicpos.canary

/**
 * Synthetic staging-only repair canary.
 * This deliberately incorrect implementation exercises the merged same-session repair loop.
 * Do not merge this canary PR.
 */
internal object AutoRepairCanary {
    fun state(): String = "broken"
}
