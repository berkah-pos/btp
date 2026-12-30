package id.berkahtigaputeri.basicpos.canary

/**
 * Synthetic staging-only repair canary.
 * This deliberately incorrect compile-time reference must be repaired on this PR branch only.
 * Do not merge this canary PR.
 */
internal object AutoRepairCanary {
    fun state(): String = autoRepairCanaryUndefinedState
}
