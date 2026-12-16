package id.berkahtigaputeri.basicpos.ui.reconciliation

import androidx.lifecycle.ViewModelStore
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrisReconciliationViewModelTest {

    @Test
    fun databaseObservationFailureIsVisibleAndRetryResubscribesSuccessfully() = runBlocking {
        val repository = RetryableQrisObservationRepository()
        val viewModel = QrisReconciliationViewModel(repository.repository)
        val viewModelStore = ViewModelStore().apply { put("qris-reconciliation", viewModel) }

        try {
            val failed = withTimeout(15_000L) {
                viewModel.state.first { it.observationError != null }
            }
            assertNotNull(failed.observationError)
            val subscriptionsBeforeRetry = repository.subscriptionCount.get()
            assertTrue(subscriptionsBeforeRetry > 0)

            repository.fail.set(false)
            viewModel.retryObservations()

            // Wait for all four new repository flows to emit. Do not wait for a StateFlow value
            // change that may correctly be suppressed when all four snapshots are still empty.
            withTimeout(15_000L) {
                while (repository.successfulFlowEmissions.get() < 4) {
                    delay(10L)
                }
            }

            assertTrue(repository.subscriptionCount.get() > subscriptionsBeforeRetry)
            assertTrue(repository.successfulFlowEmissions.get() >= 4)
            assertNull(viewModel.state.value.observationError)
        } finally {
            viewModelStore.clear()
        }
    }
}

private class RetryableQrisObservationRepository {
    val fail = AtomicBoolean(true)
    val subscriptionCount = AtomicInteger(0)
    val successfulFlowEmissions = AtomicInteger(0)

    val repository: PosRepository = Proxy.newProxyInstance(
        PosRepository::class.java.classLoader,
        arrayOf(PosRepository::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "observePendingQrisTransactions" -> observeValues<SaleSummary>()
            "observeQrisStatementBatches" -> observeValues<QrisStatementBatch>()
            "observeUnmatchedQrisStatementEntries" -> observeValues<QrisStatementEntry>()
            "observeQrisReconciliationHistory" -> observeValues<QrisReconciliation>()
            else -> throw UnsupportedOperationException(
                "Unexpected repository method in observation test: ${method.name}"
            )
        }
    } as PosRepository

    private fun <T> observeValues(): Flow<List<T>> = flow {
        subscriptionCount.incrementAndGet()
        if (fail.get()) error("Local Room observation failed")
        successfulFlowEmissions.incrementAndGet()
        emit(emptyList())
    }
}
