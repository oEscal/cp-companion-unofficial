package pt.cpcompanion.domain

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import pt.cpcompanion.model.StationBoardEntry

internal fun StationBoardEntry.isVisibleOnBoard(
    selectedDate: LocalDate,
    departures: Boolean,
    showPast: Boolean,
    now: ZonedDateTime,
): Boolean {
    if (showPast || selectedDate.isBefore(now.toLocalDate())) return true
    val event = expectedEventTime(departures, now.zone) ?: return true
    return !event.isBefore(now.minusMinutes(10))
}

internal fun StationBoardEntry.isFinished(departures: Boolean, now: ZonedDateTime): Boolean =
    expectedEventTime(departures, now.zone)?.let { !it.isAfter(now) }
        ?: (runCatching { LocalDate.parse(serviceDate) }.getOrNull()?.isBefore(now.toLocalDate()) == true)

internal fun StationBoardEntry.expectedEventTime(departures: Boolean, zoneId: ZoneId): ZonedDateTime? {
    val date = runCatching { LocalDate.parse(serviceDate) }.getOrNull() ?: return null
    val useDeparture = if (departures) {
        scheduledDeparture != null || expectedDeparture != null
    } else {
        scheduledArrival == null && expectedArrival == null
    }
    val scheduled = (if (useDeparture) scheduledDeparture else scheduledArrival)
        ?.let(::parseBoardTime)?.let { ZonedDateTime.of(date, it, zoneId) }
    val expected = (if (useDeparture) expectedDeparture else expectedArrival)
        ?.let(::parseBoardTime)?.let { ZonedDateTime.of(date, it, zoneId) }

    if (expected != null) {
        // ETA/ETD contain only a clock time, so align delayed overnight services with their schedule.
        val difference = scheduled?.let { Duration.between(it, expected) }
        return when {
            difference != null && difference < Duration.ofHours(-12) -> expected.plusDays(1)
            difference != null && difference > Duration.ofHours(12) -> expected.minusDays(1)
            else -> expected
        }
    }
    return scheduled?.plusMinutes(delayMinutes?.toLong() ?: 0L)
}

private fun parseBoardTime(value: String): LocalTime? {
    val match = BOARD_TIME_PATTERN.find(value.trim()) ?: return null
    return runCatching {
        LocalTime.of(match.groupValues[1].toInt(), match.groupValues[2].toInt())
    }.getOrNull()
}

private val BOARD_TIME_PATTERN = Regex("(?:^|T|\\s)([01]?\\d|2[0-3]):([0-5]\\d)")
