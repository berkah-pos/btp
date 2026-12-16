package id.berkahtigaputeri.basicpos.ui.shared

/**
 * Android can stop presenting a permission prompt after repeated denial or an explicit
 * "do not ask again" choice. Only offer the app-settings path after a request was attempted
 * and Android no longer recommends showing the in-app rationale.
 */
internal fun shouldOpenApplicationSettings(
    requestWasMade: Boolean,
    shouldShowRationale: Boolean
): Boolean = requestWasMade && !shouldShowRationale
