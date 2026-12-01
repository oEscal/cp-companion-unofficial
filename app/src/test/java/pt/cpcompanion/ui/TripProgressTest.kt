package pt.cpcompanion.ui

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test
import pt.cpcompanion.model.StationRef
import pt.cpcompanion.model.TrainStop
import pt.cpcompanion.model.TrainTrip

class TripProgressTest {
    private val now = Instant.parse("2026-07-12T11:00:00Z")

    @Test
    fun futureTripIgnoresTheCurrentRunsReportedStation() {
        assertEquals(-1, inferCurrentStopIndex(trip("2026-07-13"), now))
    }

    @Test
    fun futureTripDoesNotInferPassedStopsFromEarlierClockTimes() {
        assertEquals(-1, inferCurrentStopIndex(trip("2026-07-13").copy(lastReportedStationCode = null), now))
    }

    @Test
    fun todaysTripKeepsItsReportedPosition() {
        assertEquals(1, inferCurrentStopIndex(trip("2026-07-12"), now))
    }

    private fun trip(date: String) = TrainTrip(
        trainNumber = "123",
        serviceDate = date,
        lastReportedStationCode = "94-10002",
        stops = listOf(
            TrainStop(StationRef("94-10001", "Origin"), scheduledDeparture = "08:00"),
            TrainStop(StationRef("94-10002", "Destination"), scheduledArrival = "10:00"),
        ),
        fetchedAtEpochMillis = now.toEpochMilli(),
    )
}
