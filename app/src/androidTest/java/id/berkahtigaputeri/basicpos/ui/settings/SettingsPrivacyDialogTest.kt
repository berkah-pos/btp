package id.berkahtigaputeri.basicpos.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.backup.PosBackupService
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import id.berkahtigaputeri.basicpos.domain.model.StaticQrisConfiguration
import id.berkahtigaputeri.basicpos.domain.model.StoreProfile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SettingsPrivacyDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: BerkahPosDatabase
    private lateinit var repository: PosRepositoryImpl
    private lateinit var preferences: UserPreferencesRepository
    private lateinit var viewModel: SettingsViewModel
    private lateinit var viewModelStore: ViewModelStore
    private val dataStoreName = "in-app-privacy-${UUID.randomUUID()}"

    private lateinit var profileBefore: StoreProfile
    private lateinit var qrisBefore: StaticQrisConfiguration
    private var lowStockThresholdBefore: Long = 0L

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PosRepositoryImpl(database)
        preferences = UserPreferencesRepository(
            context = context,
            dataStoreName = dataStoreName
        )
        viewModelStore = ViewModelStore()

        runBlocking {
            repository.saveStoreProfile(
                StoreProfile(
                    storeName = "Toko Uji Privasi",
                    ownerName = "Pemilik Uji",
                    address = "Alamat Uji",
                    phoneNumber = "08xxxxxxxxxx",
                    receiptFooter = "Terima kasih"
                )
            )
            profileBefore = requireNotNull(repository.observeStoreProfile().first())
            qrisBefore = preferences.staticQrisConfiguration.first()
            lowStockThresholdBefore = preferences.lowStockThreshold.first()
        }

        val backupService = PosBackupService(
            database = database,
            contentResolver = context.contentResolver,
            preferencesRepository = preferences
        )
        viewModel = ViewModelProvider(
            viewModelStore,
            SettingsViewModel.Factory(repository, backupService, preferences)
        )[SettingsViewModel::class.java]
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        database.close()
    }

    @Test
    fun privacyDialogCanBeOpenedScrolledAndDismissedWithoutChangingLocalSettings() {
        var darkThemeChangeCount = 0
        composeRule.setContent {
            MaterialTheme {
                SettingsScreen(
                    viewModel = viewModel,
                    isDemoMode = false,
                    isDarkTheme = false,
                    onDarkThemeChange = { darkThemeChangeCount += 1 },
                    onEnterDemoMode = {},
                    onResetDemoMode = {},
                    onExitDemoMode = {},
                    onOpenLicensing = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.profile.value?.storeName == profileBefore.storeName
        }

        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.privacy.open"))
        composeRule.onNodeWithTag("settings.privacy.open")
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithText(
            "Versi 2.0 — terakhir diperbarui 24 Desember 2026.",
            substring = true
        ).assertIsDisplayed()

        val privacyContent = composeRule.onNodeWithTag("settings.privacy.content")
        privacyContent.assertIsDisplayed()
        val internetDisclosure = "Aplikasi mendeklarasikan izin INTERNET untuk layanan lisensi HTTPS dan pembaruan yang dipicu pengguna."
        privacyContent.performScrollToNode(hasText(internetDisclosure, substring = true))
        composeRule.onNodeWithText(internetDisclosure, substring = true).assertIsDisplayed()
        privacyContent.performScrollToNode(hasText("Hak dan kontak"))
        composeRule.onNodeWithText("Hak dan kontak").assertIsDisplayed()
        privacyContent.performScrollToNode(
            hasText(
                "Jangan mengirim file backup atau data pelanggan melalui email",
                substring = true
            )
        )
        composeRule.onNodeWithText(
            "Jangan mengirim file backup atau data pelanggan melalui email",
            substring = true
        ).assertIsDisplayed()

        composeRule.onNodeWithText("Tutup").performClick()
        assertTrue(
            composeRule.onAllNodesWithTag("settings.privacy.content")
                .fetchSemanticsNodes().isEmpty()
        )
        composeRule.waitForIdle()

        assertEquals(profileBefore, runBlocking { repository.observeStoreProfile().first() })
        assertEquals(qrisBefore, runBlocking { preferences.staticQrisConfiguration.first() })
        assertEquals(
            lowStockThresholdBefore,
            runBlocking { preferences.lowStockThreshold.first() }
        )
        assertFalse(viewModel.isBackupBusy.value)
        assertNull(viewModel.message.value)
        assertEquals(0, darkThemeChangeCount)
    }

    @Test
    fun demoEntryDisclosureDoesNotPromiseUnlicensedCashierOrWriteAccess() {
        composeRule.setContent {
            MaterialTheme {
                SettingsScreen(
                    viewModel = viewModel,
                    isDemoMode = false,
                    isDarkTheme = false,
                    onDarkThemeChange = {},
                    onEnterDemoMode = {},
                    onResetDemoMode = {},
                    onExitDemoMode = {},
                    onOpenLicensing = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.profile.value?.storeName == profileBefore.storeName
        }
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.section.demo"))

        composeRule.onNodeWithTag("settings.section.demo")
            .assertIsDisplayed()
            .assertTextContains(
                "Jelajahi dashboard, katalog, dan histori transaksi sintetis serta AI Insight Level 1–2",
                substring = true
            )
            .assertTextContains(
                "Akses Kasir, checkout, dan operasi tulis tetap memerlukan lisensi aktif serta jam tepercaya",
                substring = true
            )
    }

    @Test
    fun activeDemoDisclosureKeepsTheRealLicenseGateVisible() {
        composeRule.setContent {
            MaterialTheme {
                SettingsScreen(
                    viewModel = viewModel,
                    isDemoMode = true,
                    isDarkTheme = false,
                    onDarkThemeChange = {},
                    onEnterDemoMode = {},
                    onResetDemoMode = {},
                    onExitDemoMode = {},
                    onOpenLicensing = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.profile.value?.storeName == profileBefore.storeName
        }
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.section.demo"))

        composeRule.onNodeWithTag("settings.section.demo")
            .assertIsDisplayed()
            .assertTextContains(
                "database demo terpisah",
                substring = true
            )
            .assertTextContains(
                "Akses Kasir, checkout, dan operasi tulis tetap mengikuti pemeriksaan lisensi aktif dan jam tepercaya",
                substring = true
            )
    }

}
