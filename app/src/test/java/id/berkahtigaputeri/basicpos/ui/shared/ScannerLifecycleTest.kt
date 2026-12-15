package id.berkahtigaputeri.basicpos.ui.shared

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ScannerLifecycleTest {

    @Test
    fun readerResetRunsAfterInFlightAnalyzerAndDoesNotBlockCaller() {
        val executor = Executors.newSingleThreadExecutor()
        val readerLock = Any()
        val decodeStarted = CountDownLatch(1)
        val allowDecodeToFinish = CountDownLatch(1)
        val resetFinished = CountDownLatch(1)
        val decodeInProgress = AtomicBoolean(false)

        try {
            executor.execute {
                synchronized(readerLock) {
                    decodeInProgress.set(true)
                    decodeStarted.countDown()
                    allowDecodeToFinish.await()
                    decodeInProgress.set(false)
                }
            }

            assertTrue(decodeStarted.await(5, TimeUnit.SECONDS))

            executor.shutdownAfterReaderReset(readerLock) {
                assertFalse("reader reset overlapped with analyzer decode", decodeInProgress.get())
                resetFinished.countDown()
            }

            assertTrue("teardown must return without waiting on the analyzer", executor.isShutdown)
            assertFalse(resetFinished.await(100, TimeUnit.MILLISECONDS))

            allowDecodeToFinish.countDown()
            assertTrue(resetFinished.await(5, TimeUnit.SECONDS))
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        } finally {
            allowDecodeToFinish.countDown()
            executor.shutdownNow()
        }
    }
}
