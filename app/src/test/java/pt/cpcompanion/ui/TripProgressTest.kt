package pt.cpcompanion.ui

import java.time.Instant
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.StationRef
import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.model.TrainStop
import pt.cpcompanion.model.TrainTrip

class TripProgressTest {
    private val now = Instant.parse("2026-07-12T11:00:00Z")

    @Test
    fun simultaneousSessionsUseTheSelectedTicketAndDate() {
        val screen = AppScreen.TripScreen("123", "2026-07-12", "second")
        val trip = trip(screen.date)
        val second = TrackingSnapshot(
            ticketId = "second", trainNumber = "123", serviceDate = screen.date,
            phase = PassengerPhase.ON_BOARD, originName = "Origin", destinationName = "Destination",
            lastSuccessfulFetchEpochMillis = trip.fetchedAtEpochMillis,
            lastAttemptEpochMillis = trip.fetchedAtEpochMillis,
            liveTrip = trip,
        )
        val sessions = mapOf("first" to second.copy(ticketId = "first"), "second" to second)
        assertEquals(second, screen.activeSnapshot(sessions))
        assertNull(screen.copy(date = "2026-07-13").activeSnapshot(sessions))
        assertNull(screen.copy(trainNumber = "777").activeSnapshot(sessions))
        val encoded = Json.encodeToString(TrackingSnapshot.serializer(), second)
        assertEquals(second.copy(liveTrip = null), Json.decodeFromString<TrackingSnapshot>(encoded))
    }

    @Test
    fun trackingRefreshesTimetableAndLateScreenResultsCannotRollItBack() {
        val screen = AppScreen.TripScreen("123", "2026-07-12")
        val initial = trip(screen.date)
        val newer = initial.copy(overallDelayMinutes = 7, fetchedAtEpochMillis = initial.fetchedAtEpochMillis + 1)
        assertEquals(newer, screen.latestTrip(initial, newer))
        assertEquals(newer, screen.latestTrip(newer, initial))
        assertEquals(newer, screen.latestTrip(newer, null))
        assertEquals(newer, screen.copy(trainNumber = "0123").latestTrip(null, newer))
        assertNull(screen.copy(date = "2026-07-13").latestTrip(initial, newer))
    }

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
