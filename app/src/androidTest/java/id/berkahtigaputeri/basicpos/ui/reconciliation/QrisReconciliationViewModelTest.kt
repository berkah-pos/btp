package id.berkahtigaputeri.basicpos.ui.reconciliation

import androidx.lifecycle.ViewModelStore
import id.berkahtigaputeri.basicpos.domain.model.QrisReconciliation
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementBatch
import id.berkahtigaputeri.basicpos.domain.model.QrisStatementEntry
import id.berkahtigaputeri.basicpos.domain.model.SaleSummary
import id.berkahtigaputeri.basicpos.domain.repository.PosRepository
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QrisReconciliationViewModelTest {

    @Test
    fun databaseObservationFailureIsVisibleAndRetryResubscribesSuccessfully() = runBlocking {
        val repository = RetryableQrisObservationRepository()
        val viewModel = QrisReconciliationViewModel(repository.repository)
        val viewModelStore = ViewModelStore().apply { put("qris-reconciliation", viewModel) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val collection = scope.launch { viewModel.state.collect() }

        try {
            val failed = withTimeout(5_000L) {
                viewModel.state.first { it.observationError != null }
            }
            assertNotNull(failed.observationError)
            assertEquals(4, repository.subscriptionCount)

            repository.fail = false
            viewModel.retryObservations()

            val recovered = withTimeout(5_000L) {
                viewModel.state.first {
                    repository.subscriptionCount >= 8 && it.observationError == null
                }
            }
            assertNull(recovered.observationError)
            assertEquals(8, repository.subscriptionCount)
        } finally {
            collection.cancelAndJoin()
            scope.cancel()
            viewModelStore.clear()
        }
    }
}

private class RetryableQrisObservationRepository {
    var fail = true
    var subscriptionCount = 0

    val repository: PosRepository = Proxy.newProxyInstance(
        PosRepository::class.java.classLoader,
        arrayOf(PosRepository::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "observePendingQrisTransactions" -> {
                subscriptionCount += 1
                observeValues<SaleSummary>()
            }
            "observeQrisStatementBatches" -> {
                subscriptionCount += 1
                observeValues<QrisStatementBatch>()
            }
            "observeUnmatchedQrisStatementEntries" -> {
                subscriptionCount += 1
                observeValues<QrisStatementEntry>()
            }
            "observeQrisReconciliationHistory" -> {
                subscriptionCount += 1
                observeValues<QrisReconciliation>()
            }
            else -> throw UnsupportedOperationException(
                "Unexpected repository method in observation test: ${method.name}"
            )
        }
    } as PosRepository

    private fun <T> observeValues(): Flow<List<T>> = flow {
        if (fail) error("Local Room observation failed")
        emit(emptyList())
    }
}
