package id.berkahtigaputeri.basicpos.domain.licensing

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** Strict date-only arithmetic for the licensing contract. All dates are UTC calendar dates. */
object LicenseUtcDate {
    private val utc: TimeZone
        get() = TimeZone.getTimeZone("UTC")

    private fun formatter(): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = utc
        }

    fun parse(value: String): Date? {
        if (!value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) return null
        val parser = formatter()
        val position = ParsePosition(0)
        val parsed = parser.parse(value, position) ?: return null
        if (position.index != value.length || parser.format(parsed) != value) return null
        return parsed
    }

    fun isValid(value: String): Boolean = parse(value) != null

    fun format(epochMillis: Long): String = formatter().format(Date(epochMillis))

    fun todayUtc(nowEpochMillis: Long): String = format(nowEpochMillis)

    fun compare(left: String, right: String): Int {
        require(parse(left) != null && parse(right) != null) { "Tanggal lisensi tidak valid." }
        return left.compareTo(right)
    }

    fun daysBetween(startInclusive: String, endExclusive: String): Long? {
        val start = parse(startInclusive) ?: return null
        val end = parse(endExclusive) ?: return null
        return TimeUnit.MILLISECONDS.toDays(end.time - start.time)
    }

    fun plusDays(value: String, days: Int): String? {
        val parsed = parse(value) ?: return null
        val calendar = Calendar.getInstance(utc, Locale.ROOT).apply {
            time = parsed
            add(Calendar.DAY_OF_MONTH, days)
        }
        return formatter().format(calendar.time)
    }

    fun minusDays(value: String, days: Int): String? =
        plusDays(value, -days)
}
