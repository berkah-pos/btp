package id.berkahtigaputeri.basicpos.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.domain.model.OperatingExpense
import id.berkahtigaputeri.basicpos.domain.model.ProfitLossPeriod
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OperatingExpenseManagementTest {
    private lateinit var database: BerkahPosDatabase
    private lateinit var repository: PosRepositoryImpl

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
        repository = PosRepositoryImpl(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun expenseCreateUpdateAndDeletePreserveStableIdAndAuditTimestamps() = runBlocking {
        var repositoryClock = 10_000L
        val timedRepository = PosRepositoryImpl(
            database = database,
            nowProvider = { repositoryClock }
        )
        timedRepository.recordOperatingExpense(
            OperatingExpense(
                category = "Transportasi",
                description = null,
                amountRupiah = 15_000L,
                incurredAtEpochMillis = 100_000L
            )
        )
        val dao = database.posDao()
        val created = dao.getAllOperatingExpensesForBackup().single()
        assertEquals("TRANSPORTASI", created.category)
        assertNull(created.description)
        assertEquals(15_000L, created.amountRupiah)
        assertEquals(100_000L, created.incurredAtEpochMillis)
        assertEquals(10_000L, created.createdAtEpochMillis)
        assertEquals(10_000L, created.updatedAtEpochMillis)

        repositoryClock = 20_000L
        timedRepository.updateOperatingExpense(
            OperatingExpense(
                id = created.id,
                category = "Sewa",
                description = "Sewa kios",
                amountRupiah = 750_000L,
                incurredAtEpochMillis = 200_000L
            )
        )
        val updated = dao.getAllOperatingExpensesForBackup().single()
        assertEquals(created.id, updated.id)
        assertEquals("SEWA", updated.category)
        assertEquals("Sewa kios", updated.description)
        assertEquals(750_000L, updated.amountRupiah)
        assertEquals(200_000L, updated.incurredAtEpochMillis)
        assertEquals(10_000L, updated.createdAtEpochMillis)
        assertEquals(20_000L, updated.updatedAtEpochMillis)

        assertTrue(
            timedRepository.observeOperatingExpenses(
                ProfitLossPeriod(100_000L, 200_000L, "Rentang lama")
            ).first().isEmpty()
        )
        val newDateRows = timedRepository.observeOperatingExpenses(
            ProfitLossPeriod(200_000L, 200_001L, "Rentang baru")
        ).first()
        assertEquals(1, newDateRows.size)
        assertEquals("Sewa", newDateRows.single().category)

        repositoryClock = 30_000L
        timedRepository.voidOperatingExpense(created.id)
        val deleted = dao.getAllOperatingExpensesForBackup().single()
        assertTrue(deleted.isVoided)
        assertEquals(10_000L, deleted.createdAtEpochMillis)
        assertEquals(30_000L, deleted.updatedAtEpochMillis)
        assertEquals(
            1,
            timedRepository.observeOperatingExpenses(
                ProfitLossPeriod(200_000L, 200_001L, "Rentang baru")
            ).first().size
        )
        assertTrue(
            timedRepository.observeOperatingExpenses(
                ProfitLossPeriod(200_000L, 200_001L, "Rentang baru")
            ).first().single().isVoided
        )
    }

    @Test
    fun invalidExpenseAmountOrDescriptionIsRejectedWithoutOverwritingStoredRecord() = runBlocking {
        repository.recordOperatingExpense(
            OperatingExpense(
                category = "Gaji",
                description = "Gaji karyawan",
                amountRupiah = 1_000_000L,
                incurredAtEpochMillis = 123_000L
            )
        )
        val dao = database.posDao()
        val created = dao.getAllOperatingExpensesForBackup().single()

        val invalidAmount = runCatching {
            repository.updateOperatingExpense(
                OperatingExpense(
                    id = created.id,
                    category = "Gaji",
                    amountRupiah = 0L,
                    incurredAtEpochMillis = 123_000L
                )
            )
        }
        assertTrue(invalidAmount.isFailure)

        val invalidDescription = runCatching {
            repository.updateOperatingExpense(
                OperatingExpense(
                    id = created.id,
                    category = "Gaji",
                    description = "x".repeat(501),
                    amountRupiah = 2_000_000L,
                    incurredAtEpochMillis = 123_000L
                )
            )
        }
        assertTrue(invalidDescription.isFailure)

        val unchanged = dao.getAllOperatingExpensesForBackup().single()
        assertEquals(1_000_000L, unchanged.amountRupiah)
        assertEquals("Gaji karyawan", unchanged.description)
        assertFalse(unchanged.isVoided)
    }

    @Test
    fun expensePersistsAfterRoomDatabaseIsClosedAndReopened() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "profit-phase3-expense-reopen.db"
        context.deleteDatabase(databaseName)
        var first: BerkahPosDatabase? = null
        var second: BerkahPosDatabase? = null
        try {
            first = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
                .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
                .allowMainThreadQueries()
                .build()
            PosRepositoryImpl(first).recordOperatingExpense(
                OperatingExpense(
                    category = "Pemasaran",
                    description = "Promosi lokal",
                    amountRupiah = 125_000L,
                    incurredAtEpochMillis = 456_000L
                )
            )
            val beforeClose = first.posDao().getAllOperatingExpensesForBackup().single()
            first.close()
            first = null

            second = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
                .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
                .allowMainThreadQueries()
                .build()
            val afterReopen = second.posDao().getAllOperatingExpensesForBackup().single()
            assertEquals(beforeClose.id, afterReopen.id)
            assertEquals(beforeClose.category, afterReopen.category)
            assertEquals(beforeClose.description, afterReopen.description)
            assertEquals(beforeClose.amountRupiah, afterReopen.amountRupiah)
            assertEquals(beforeClose.incurredAtEpochMillis, afterReopen.incurredAtEpochMillis)
            assertEquals(beforeClose.createdAtEpochMillis, afterReopen.createdAtEpochMillis)
        } finally {
            first?.close()
            second?.close()
            context.deleteDatabase(databaseName)
        }
    }
}
