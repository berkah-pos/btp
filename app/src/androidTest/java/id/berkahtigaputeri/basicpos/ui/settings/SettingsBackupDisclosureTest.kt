package id.berkahtigaputeri.basicpos.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.backup.PosBackupService
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.data.repository.PosRepositoryImpl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SettingsBackupDisclosureTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: BerkahPosDatabase
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var viewModel: SettingsViewModel
    private lateinit var preferences: UserPreferencesRepository
    private val dataStoreName = "prompt10-settings-${UUID.randomUUID()}"

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        viewModelStore = ViewModelStore()
        preferences = UserPreferencesRepository(context, dataStoreName)
        val repository = PosRepositoryImpl(database)
        val backupService = PosBackupService(database, context.contentResolver, preferences)
        viewModel = ViewModelProvider(
            viewModelStore,
            SettingsViewModel.Factory(repository, backupService, preferences)
        )[SettingsViewModel::class.java]
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        database.close()
        InstrumentationRegistry.getInstrumentation().targetContext
            .preferencesDataStoreFile(dataStoreName)
            .delete()
    }

    @Test
    fun qrisEnableSwitchMergesItsVisibleLabelAndHelpTextForAccessibility() {
        composeRule.setContent {
            val systemDensity = LocalDensity.current
            Box(
                Modifier
                    .width(320.dp)
                    .height(720.dp)
                    .testTag("responsive.viewport")
            ) {
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = systemDensity.density,
                        fontScale = 1.4f
                    )
                ) {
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
            }
        }

        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.qris.enabled"))
        val viewport = composeRule.onNodeWithTag("responsive.viewport")
            .fetchSemanticsNode().boundsInRoot
        val qrisRow = composeRule.onNodeWithTag("settings.qris.enabled")
        qrisRow.assertIsDisplayed()
            .assertTextContains("Aktifkan QRIS di Kasir")
            .assertTextContains(
                "Unggah gambar QRIS dan nama merchant terlebih dahulu.",
                substring = true
            )
        val qrisBounds = qrisRow.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "QRIS settings row must fit the compact 320dp viewport",
            qrisBounds.left >= viewport.left && qrisBounds.right <= viewport.right
        )
        composeRule.onNodeWithTag(
            "settings.qris.enabled.control",
            useUnmergedTree = true
        ).assertIsDisplayed()

        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.section.legal"))
        val legalSection = composeRule.onNodeWithTag("settings.section.legal")
            .assertIsDisplayed()
        val legalBounds = legalSection.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Final Settings section must remain inside compact viewport after scrolling",
            legalBounds.left >= viewport.left && legalBounds.right <= viewport.right
        )
    }

    @Test
    fun settingsAndInAppPrivacyClearlyDescribeEncryptedV10BackupAndLegacyJsonCompatibility() {
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).fillMaxHeight()) {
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
        }

        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.backup.disclosure"))
        composeRule.onNodeWithTag("settings.backup.disclosure")
            .assertIsDisplayed()
            .assertTextContains("AES-256-GCM", substring = true)
            .assertTextContains("schema versi 10", substring = true)
            .assertTextContains("versi 2–10", substring = true)
            .assertTextContains("25 MiB", substring = true)

        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.backup.export"))
        composeRule.onNodeWithTag("settings.backup.export").assertIsDisplayed()

        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.backup.restore"))
        composeRule.onNodeWithTag("settings.backup.restore").assertIsDisplayed()

        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.privacy.open"))
        composeRule.onNodeWithTag("settings.privacy.open").performClick()

        val privacyContent = composeRule.onNodeWithTag("settings.privacy.content")
        privacyContent.assertIsDisplayed()
        privacyContent.performScrollToNode(
            hasText("Backup baru menggunakan file .btpbackup", substring = true)
        )
        composeRule.onNodeWithText(
            "Backup baru menggunakan file .btpbackup",
            substring = true
        ).assertIsDisplayed()
        val encryptedBackupDisclosure =
            "Backup baru menggunakan file .btpbackup yang mengenkripsi payload JSON BERKAH_POS_BACKUP schema versi 10 (maksimum 25 MiB)"
        privacyContent.performScrollToNode(
            hasText(encryptedBackupDisclosure, substring = true)
        )
        composeRule.onNodeWithText(
            encryptedBackupDisclosure,
            substring = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Tutup").performClick()
    }
    @Test
    fun storeProfileEditorUsesTheSettingsSectionAndPersistsReceiptDetails() {
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).fillMaxHeight()) {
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
        }

        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.section.profile"))
        composeRule.onNodeWithTag("settings.section.profile").assertIsDisplayed()
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.profile.storeName"))
        composeRule.onNodeWithTag("settings.profile.storeName")
            .performTextInput("Toko Uji Pengaturan")
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.profile.ownerName"))
        composeRule.onNodeWithTag("settings.profile.ownerName")
            .performTextInput("Pemilik Uji")
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.profile.address"))
        composeRule.onNodeWithTag("settings.profile.address")
            .performTextInput("Jalan Uji No. 1")
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.profile.phone"))
        composeRule.onNodeWithTag("settings.profile.phone")
            .performTextInput("081234567890")
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.profile.receiptFooter"))
        composeRule.onNodeWithTag("settings.profile.receiptFooter")
            .performTextInput("Terima kasih")
        composeRule.onNodeWithTag("settings.list")
            .performScrollToNode(hasTestTag("settings.profile.save"))
        composeRule.onNodeWithTag("settings.profile.save")
            .assertIsDisplayed()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            viewModel.profile.value?.storeName == "Toko Uji Pengaturan"
        }
        val saved = viewModel.profile.value
        assertEquals("Pemilik Uji", saved?.ownerName)
        assertEquals("Jalan Uji No. 1", saved?.address)
        assertEquals("081234567890", saved?.phoneNumber)
        assertEquals("Terima kasih", saved?.receiptFooter)
    }

}
