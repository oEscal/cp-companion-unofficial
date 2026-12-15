package pt.cpcompanion.wear

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import pt.cpcompanion.domain.StatusChipFormatter
import pt.cpcompanion.domain.TripStateResolver
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.StationRef
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TrainStop
import pt.cpcompanion.model.TrainTrip
import pt.cpcompanion.tracking.TrackingPolicy
import pt.cpcompanion.wear.shared.WearProtocol
import pt.cpcompanion.wear.shared.WearUpdate
import pt.cpcompanion.wear.shared.nextWearUpdate
import pt.cpcompanion.wear.shared.shouldPublishWearUpdate

class WearJourneyMapperTest {
    private val date = LocalDate.of(2026, 12, 4)
    private val ticket = Ticket(id = "00000000-0000-0000-0000-000000000001", trainNumber = "133",
        serviceDate = date.toString(), originStationCode = "b", destinationStationCode = "c", carriage = "24", seat = "107")
    private val trip = TrainTrip(trainNumber = "133", serviceDate = date.toString(), serviceName = "Intercidades",
        fetchedAtEpochMillis = Instant.parse("2026-12-04T10:03:00Z").toEpochMilli(),
        messages = listOf("Test service information"), stops = listOf(
            TrainStop(StationRef("a", "Previous"), scheduledDeparture = "09:30"),
            TrainStop(StationRef("b", "Aveiro"), scheduledArrival = "10:00",
                scheduledDeparture = "10:05", expectedArrival = "10:02",
                expectedDeparture = "10:07", platform = "2"),
            TrainStop(StationRef("c", "Porto"), scheduledArrival = "11:00",
                expectedArrival = "11:02"),
        ))

    @Test fun intermediateDwellUsesSameSeatStateAndSeparateArrivalDepartureTimes() {
        val now = Instant.parse("2026-12-04T10:03:00Z").toEpochMilli()
        val snapshot = TripStateResolver().resolve(ticket, trip, Instant.ofEpochMilli(now))
        val watch = snapshot.toWearJourney(trip, null)
        assertEquals(PassengerPhase.BOARDING_SOON, snapshot.phase)
        assertEquals("24·107", StatusChipFormatter.format(snapshot, now))
        assertTrue(watch.showsSeat(now))
        assertEquals(Instant.parse("2026-12-04T10:02:00Z").toEpochMilli(), watch.expectedEventEpochMillis)
        assertEquals(Instant.parse("2026-12-04T10:07:00Z").toEpochMilli(), watch.expectedOriginEpochMillis)
        assertEquals(listOf("Previous", "Aveiro", "Porto"), watch.stops.map { it.name })
        assertEquals(1, watch.passengerOriginIndex)
        assertEquals(2, watch.passengerDestinationIndex)
    }

    @Test fun postDepartureChipAndWatchSwitchAtSameBoundary() {
        val departure = Instant.parse("2026-12-04T10:07:00Z").toEpochMilli()
        val snapshot = TripStateResolver().resolve(ticket, trip, Instant.ofEpochMilli(departure + 60_000))
        assertEquals(PassengerPhase.ON_BOARD, snapshot.phase)
        val watch = snapshot.toWearJourney(trip, null)
        assertTrue(watch.showsSeat(departure + 180_000))
        assertEquals("24·107", StatusChipFormatter.format(snapshot, departure + 180_000))
        assertFalse(watch.showsSeat(departure + 180_001))
        assertNotEquals("24·107", StatusChipFormatter.format(snapshot, departure + 180_001))
    }

    @Test fun adaptivePollingKeepsWatchFreshThroughTheTenMinuteTransition() {
        val source = ticket.copy(originStationCode = "a")
        val departure = Instant.parse("2026-12-04T09:30:00Z").toEpochMilli()
        val resolver = TripStateResolver()
        var sent: WearUpdate? = null
        var now = departure - 59 * 60_000
        var count = 0
        while (now < departure) {
            val response = trip.copy(fetchedAtEpochMillis = now)
            val snapshot = resolver.resolve(source, response, Instant.ofEpochMilli(now))
            val journey = snapshot.toWearJourney(response, sent?.journey)
            // Vary send latency and replay a cached result just before the next CP poll.
            val publishAt = now + if (count++ % 2 == 0) 1_000 else 100
            val next = nextWearUpdate(sent, source.id, journey, true, publishAt, "session")
            val interval = TrackingPolicy.pollInterval(snapshot, now)
            assertTrue(interval <= 30_000L)
            if (shouldPublishWearUpdate(sent, next, nextPollAt = publishAt + interval)) sent = next
            val published = requireNotNull(sent)
            val fetchedAt = requireNotNull(published.journey).lastSuccessfulFetchEpochMillis
            assertTrue(now + interval - fetchedAt <= 30_000L)
            if (interval == 30_000L) {
                assertEquals(now, fetchedAt)
                sent = published.copy(revision = now + 29_000)
            }
            now += interval
        }
        assertEquals(PassengerPhase.BOARDING_SOON, sent?.journey?.phase)
    }

    @Test fun failuresKeepCallingPointsAndDoNotMultiplyMessages() {
        val snapshot = TripStateResolver().resolve(ticket, trip, Instant.parse("2026-12-04T10:03:00Z"))
        val initial = snapshot.toWearJourney(trip, null)
        val failed = snapshot.copy(dataStale = true, message = "No network")
        val once = failed.toWearJourney(null, initial)
        val twice = failed.toWearJourney(null, once)
        assertEquals(initial.stops, twice.stops)
        assertEquals(listOf("Test service information", "No network"), twice.messages)
        assertTrue(twice.dataStale)
        assertEquals(initial.lastSuccessfulFetchEpochMillis, twice.lastSuccessfulFetchEpochMillis)
    }

    @Test fun finishedUpdateKeepsFinalAlertWithoutRetainingTheTimetable() {
        val now = trip.fetchedAtEpochMillis
        val snapshot = TripStateResolver().resolve(ticket, trip, Instant.ofEpochMilli(now))
        val journey = snapshot.toWearJourney(trip, null)
        val active = nextWearUpdate(null, ticket.id, journey, true, now, "session")
        assertSame(active, active.forWearDelivery())
        val ended = nextWearUpdate(active, ticket.id, journey.copy(phase = PassengerPhase.ARRIVED), true, now + 1, "unused")
        val decoded = WearProtocol.decode(WearProtocol.encode(ended.forWearDelivery()), ticket.id)
        assertNotNull(ended.alert)
        assertEquals(ended.copy(journey = ended.journey!!.copy(stops = emptyList(), messages = emptyList())), decoded)
    }

    @Test fun missingCarriageDoesNotDiscardSeatOrInventAssignment() {
        val snapshot = TripStateResolver().resolve(ticket.copy(carriage = null), trip, Instant.parse("2026-12-04T10:03:00Z"))
        assertNull(snapshot.toWearJourney(trip, null).carriage)
        assertEquals("107", snapshot.toWearJourney(trip, null).seat)
    }
}
