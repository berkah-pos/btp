package id.berkahtigaputeri.basicpos.ui.shared

import java.util.concurrent.ExecutorService

/**
 * Queues reader cleanup behind every analyzer task already accepted by the single-thread
 * executor, then shuts the executor down without waiting on the calling (usually main) thread.
 *
 * Call only after stopping frame delivery and clearing/unbinding the analyzer.
 */
internal fun ExecutorService.shutdownAfterReaderReset(
    readerLock: Any,
    resetReader: () -> Unit
) {
    execute {
        synchronized(readerLock) {
            resetReader()
        }
    }
    shutdown()
}
