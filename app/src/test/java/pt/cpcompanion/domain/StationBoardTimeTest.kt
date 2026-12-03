package pt.cpcompanion.domain

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.model.StationBoardEntry

class StationBoardTimeTest {
    private val zone = ZoneId.of("Europe/Lisbon")
    private val date = LocalDate.of(2026, 7, 12)
    private val now = date.atTime(12, 0).atZone(zone)

    @Test
    fun defaultBoardKeepsCurrentFutureAndExactlyTenMinutesAgo() {
        assertFalse(visible(entry("11:49")))
        assertTrue(visible(entry("11:50")))
        assertTrue(visible(entry("12:00")))
        assertTrue(visible(entry("12:30")))
    }

    @Test
    fun reportedDelayKeepsAnEarlierScheduledTrainVisibleWithoutEtd() {
        val delayed = entry("11:20").copy(delayMinutes = 45)

        assertTrue(visible(delayed))
        assertFalse(delayed.isFinished(departures = true, now = now))
        assertEquals(now.plusMinutes(5), delayed.expectedEventTime(departures = true, zoneId = zone))
    }

    @Test
    fun explicitEtdTakesPrecedenceOverReportedDelay() {
        val train = entry("11:00").copy(expectedDeparture = "11:40", delayMinutes = 90)

        assertFalse(visible(train))
        assertTrue(train.isFinished(departures = true, now = now))
    }

    @Test
    fun arrivalAndDepartureBoardsUseTheirOwnEvent() {
        val train = entry("11:55").copy(scheduledArrival = "11:35")

        assertTrue(visible(train))
        assertFalse(train.isVisibleOnBoard(date, departures = false, showPast = false, now = now))
    }

    @Test
    fun arrivalEtaDoesNotReplaceMissingDepartureEtd() {
        val train = entry("11:50").copy(
            scheduledArrival = "11:40",
            expectedArrival = "11:45",
            delayMinutes = 20,
        )

        assertEquals(now.plusMinutes(10), train.expectedEventTime(departures = true, zoneId = zone))
    }

    @Test
    fun arrivalOnlyServiceCanStillBeShownOnDepartureBoard() {
        val train = entry(null).copy(scheduledArrival = "11:45", delayMinutes = 20)

        assertTrue(visible(train))
    }

    @Test
    fun pastTrainsRequireOptInOnTodaysBoard() {
        val train = entry("08:00")

        assertFalse(visible(train))
        assertTrue(train.isVisibleOnBoard(date, departures = true, showPast = true, now = now))
    }

    @Test
    fun selectingAnEarlierDateShowsItsWholeBoard() {
        val yesterday = date.minusDays(1)
        val train = entry("08:00").copy(serviceDate = yesterday.toString())

        assertTrue(train.isVisibleOnBoard(yesterday, departures = true, showPast = false, now = now))
    }

    @Test
    fun futureServiceIsVisibleEvenWhenItsClockTimeIsEarlierThanNow() {
        val tomorrow = date.plusDays(1)
        val train = entry("08:00").copy(serviceDate = tomorrow.toString())

        assertTrue(train.isVisibleOnBoard(tomorrow, departures = true, showPast = false, now = now))
        assertFalse(train.isFinished(departures = true, now = now))
    }

    @Test
    fun delayedEtdAfterMidnightUsesTheNextCalendarDay() {
        val afterMidnight = date.plusDays(1).atTime(0, 25).atZone(zone)
        val train = entry("23:50").copy(expectedDeparture = "00:20")

        assertEquals(afterMidnight.minusMinutes(5), train.expectedEventTime(departures = true, zoneId = zone))
        assertTrue(visible(train, afterMidnight))
        assertFalse(visible(train, afterMidnight.plusMinutes(6)))
    }

    @Test
    fun reportedDelayCanCarryTheServiceIntoTheNextDay() {
        val afterMidnight = date.plusDays(1).atTime(0, 30).atZone(zone)
        val train = entry("23:50").copy(delayMinutes = 35)

        assertTrue(visible(train, afterMidnight))
        assertFalse(visible(train, afterMidnight.plusMinutes(6)))
    }

    @Test
    fun missingOrMalformedTimesDoNotHideAService() {
        assertTrue(visible(entry(null)))
        assertTrue(visible(entry("invalid")))
    }

    private fun entry(departure: String?) = StationBoardEntry(
        trainNumber = "123",
        serviceDate = date.toString(),
        scheduledDeparture = departure,
    )

    private fun visible(entry: StationBoardEntry, at: ZonedDateTime = now): Boolean =
        entry.isVisibleOnBoard(at.toLocalDate(), departures = true, showPast = false, now = at)
}
