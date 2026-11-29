package id.berkahtigaputeri.basicpos.domain.model

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * A local calendar day represented without java.time so API 24 remains supported.
 * ordinal is a timezone-independent Gregorian day number; startEpochMillis is local midnight.
 */
data class PredictiveCalendarDay(
    val localDate: String,
    val ordinal: Long,
    val dayOfWeek: Int,
    val startEpochMillis: Long
)

object PredictiveCalendar {
    private const val MILLIS_PER_DAY = 86_400_000L

    fun dayAt(epochMillis: Long, timeZone: TimeZone): PredictiveCalendarDay {
        val local = Calendar.getInstance(timeZone, Locale.ROOT).apply {
            timeInMillis = epochMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val year = local.get(Calendar.YEAR)
        val month = local.get(Calendar.MONTH)
        val day = local.get(Calendar.DAY_OF_MONTH)

        val utcDate = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
            clear()
            set(year, month, day, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val ordinal = Math.floorDiv(utcDate.timeInMillis, MILLIS_PER_DAY)
        val key = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month + 1, day)

        return PredictiveCalendarDay(
            localDate = key,
            ordinal = ordinal,
            dayOfWeek = local.get(Calendar.DAY_OF_WEEK),
            startEpochMillis = local.timeInMillis
        )
    }

    fun shift(day: PredictiveCalendarDay, dayOffset: Int, timeZone: TimeZone): PredictiveCalendarDay {
        val calendar = Calendar.getInstance(timeZone, Locale.ROOT).apply {
            timeInMillis = day.startEpochMillis
            add(Calendar.DAY_OF_YEAR, dayOffset)
        }
        return dayAt(calendar.timeInMillis, timeZone)
    }
}
