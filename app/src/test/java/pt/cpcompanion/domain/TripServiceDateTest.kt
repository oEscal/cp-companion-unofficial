package pt.cpcompanion.domain

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.StationRef
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TrainStop
import pt.cpcompanion.model.TrainTrip

class TripServiceDateTest {
    private val now = Instant.parse("2026-07-12T11:00:00Z")

    @Test
    fun futureTimetableDoesNotInheritTheCurrentRunsLiveData() {
        val trip = liveTrip("2026-07-13").withoutFutureLiveData(now)

        assertNull(trip.status)
        assertNull(trip.lastReportedStationCode)
        assertNull(trip.overallDelayMinutes)
        assertNull(trip.latitude)
        assertNull(trip.longitude)
        assertFalse(trip.hasDisruptions)
        assertTrue(trip.messages.isEmpty())
        assertTrue(trip.stops.all {
            it.expectedArrival == null && it.expectedDeparture == null && it.delayMinutes == null &&
                it.platform == null && !it.isSuppressed
        })
        assertEquals("2026-07-13", trip.serviceDate)
        assertEquals("Intercidades", trip.serviceName)
        assertEquals("10:00", trip.stops.first().scheduledDeparture)
        assertEquals("14:00", trip.stops.last().scheduledArrival)

        val snapshot = TripStateResolver().resolve(
            Ticket(
                id = "tomorrows-ticket",
                trainNumber = trip.trainNumber,
                serviceDate = trip.serviceDate,
                originStationCode = "94-10001",
                destinationStationCode = "94-10002",
            ),
            trip,
            now,
        )
        assertEquals(PassengerPhase.PRE_TRIP, snapshot.phase)
        assertNull(snapshot.delayMinutes)
    }

    @Test
    fun todaysServiceRetainsItsLiveData() {
        val trip = liveTrip("2026-07-12")

        assertSame(trip, trip.withoutFutureLiveData(now))
    }

    @Test
    fun previousServiceDayCanStillRunAfterMidnight() {
        val trip = liveTrip("2026-07-11")

        assertSame(trip, trip.withoutFutureLiveData(Instant.parse("2026-07-11T23:10:00Z")))
    }

    @Test
    fun serviceDayUsesTheOriginStationTimeZone() {
        val lateEvening = Instant.parse("2026-07-12T22:30:00Z")
        val portugal = liveTrip("2026-07-13")
        val spain = portugal.copy(stops = portugal.stops.map { stop ->
            stop.copy(station = stop.station.copy(code = stop.station.code.replace("94-", "71-")))
        })

        assertTrue(portugal.isFutureService(lateEvening))
        assertFalse(spain.isFutureService(lateEvening))
        assertSame(spain, spain.withoutFutureLiveData(lateEvening))
    }

    private fun liveTrip(date: String) = TrainTrip(
        trainNumber = "123",
        serviceDate = date,
        serviceName = "Intercidades",
        status = "IN_TRANSIT",
        overallDelayMinutes = 20,
        lastReportedStationCode = "94-10002",
        latitude = 40.2,
        longitude = -8.4,
        hasDisruptions = true,
        messages = listOf("Current disruption"),
        stops = listOf(
            TrainStop(
                station = StationRef("94-10001", "Origin"),
                scheduledDeparture = "10:00",
                expectedDeparture = "10:20",
                delayMinutes = 20,
                platform = "3",
            ),
            TrainStop(
                station = StationRef("94-10002", "Destination"),
                scheduledArrival = "14:00",
                expectedArrival = "14:20",
                delayMinutes = 20,
                suppressionCode = "SUPPRESSED",
            ),
        ),
        fetchedAtEpochMillis = now.toEpochMilli(),
    )
}
