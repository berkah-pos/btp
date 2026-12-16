package id.berkahtigaputeri.basicpos.ui.shared

/**
 * A denied permission may still be requested while Android recommends showing rationale.
 * After a previous denial, a further denial with no rationale path indicates that the
 * platform no longer offers the normal prompt.
 */
internal fun shouldOpenApplicationSettings(
    permissionDeniedBefore: Boolean,
    shouldShowRationale: Boolean
): Boolean = permissionDeniedBefore && !shouldShowRationale
