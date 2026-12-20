package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.LicenseEntitlement
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseReminderPolicy
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseUtcDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class LicenseReminderPolicyTest {
    private fun entitlement(
        status: LicenseStatus = LicenseStatus.ACTIVE,
        issued: String = "2026-11-24",
        exp: String = "2026-12-24"
    ) = LicenseEntitlement(
        status = status,
        payload = LicensePayload(
            version = 1,
            email = "buyer@example.com",
            hwid = "a".repeat(64),
            plan = "MONTHLY",
            modules = listOf("COMPLETE"),
            exp = exp,
            issued = issued
        ),
        activeUntilUtc = LicenseUtcDate.minusDays(exp, 1),
        firstLockedDateUtc = exp,
        message = ""
    )

    @Test
    fun paidEntitlementShowsH7H3H1AndH0() {
        assertEquals("H-7", LicenseReminderPolicy.reminderFor(entitlement(), "2026-12-17")?.code)
        assertEquals("H-3", LicenseReminderPolicy.reminderFor(entitlement(), "2026-12-21")?.code)
        assertEquals("H-1", LicenseReminderPolicy.reminderFor(entitlement(), "2026-12-23")?.code)
        assertEquals(
            "H0",
            LicenseReminderPolicy.reminderFor(entitlement(LicenseStatus.EXPIRED_GRACE), "2026-12-24")?.code
        )
    }

    @Test
    fun sevenDayTrialSkipsH7ButShowsH3H1AndH0() {
        val trial = entitlement(
            status = LicenseStatus.TRIAL_ACTIVE,
            issued = "2026-12-17",
            exp = "2026-12-24"
        )
        assertNull(LicenseReminderPolicy.reminderFor(trial, "2026-12-17"))
        assertEquals("H-3", LicenseReminderPolicy.reminderFor(trial, "2026-12-21")?.code)
        assertEquals("H-1", LicenseReminderPolicy.reminderFor(trial, "2026-12-23")?.code)
        assertEquals(
            "H0",
            LicenseReminderPolicy.reminderFor(
                trial.copy(status = LicenseStatus.EXPIRED_GRACE),
                "2026-12-24"
            )?.code
        )
    }

    @Test
    fun graceReminderUsesCachedGraceDaysFromTheServerConfig() {
        val reminder = LicenseReminderPolicy.reminderFor(
            entitlement(LicenseStatus.EXPIRED_GRACE).copy(graceDays = 5),
            "2026-12-24"
        )
        org.junit.Assert.assertTrue(checkNotNull(reminder).message.contains("Grace 5 hari"))
    }

    @Test
    fun utcDateBoundaryMatchesSevenAmWib() {
        val beforeBoundary = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            set(2026, Calendar.DECEMBER, 17, 23, 59, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val boundary = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            set(2026, Calendar.DECEMBER, 18, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals("2026-12-17", LicenseUtcDate.todayUtc(beforeBoundary))
        assertEquals("2026-12-18", LicenseUtcDate.todayUtc(boundary))
    }
}
