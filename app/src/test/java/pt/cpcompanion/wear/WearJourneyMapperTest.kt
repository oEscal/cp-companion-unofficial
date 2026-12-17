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

    @Test fun failedPollsKeepOnlyTheStaticIndicatorThroughTheNextRetry() {
        val now = trip.fetchedAtEpochMillis
        val resolver = TripStateResolver()
        val good = resolver.resolve(ticket, trip, Instant.ofEpochMilli(now))
        var snapshot = TrackingPolicy.checkpoint(ticket, null, good)
        var sent = nextWearUpdate(null, ticket.id, snapshot.toWearJourney(trip, null), true, now, "session")
        var attempt = now + 10_000
        for (failures in 1..5) {
            val failed = resolver.unavailable(snapshot, failures, message = "Offline")
                .copy(lastAttemptEpochMillis = attempt)
            snapshot = TrackingPolicy.checkpoint(ticket, snapshot, failed)
            val retry = TrackingPolicy.nextCheckAt(snapshot, attempt)
            val journey = snapshot.toWearJourney(null, sent.journey)
            val update = nextWearUpdate(sent, ticket.id, journey, true, attempt, "session")
            if (shouldPublishWearUpdate(sent, update, attempt + 10_000)) sent = update
            val received = requireNotNull(WearProtocol.decode(WearProtocol.encode(sent), ticket.id)?.journey)
            assertEquals(now, received.lastSuccessfulFetchEpochMillis)
            assertTrue(received.isStale(attempt))
            val expiry = maxOf(now + WearProtocol.STALE_AFTER_MILLIS, retry + 30_000)
            assertEquals(expiry, received.ongoingUntil(retry))
            assertNull(received.ongoingUntil(expiry))
            assertEquals(received, snapshot.toWearJourney(null, received))
            attempt = retry
        }
        val fresh = trip.copy(fetchedAtEpochMillis = attempt)
        val recovered = resolver.resolve(ticket, fresh, Instant.ofEpochMilli(attempt)).toWearJourney(fresh, sent.journey)
        assertFalse(recovered.isStale(attempt))
        assertEquals(attempt + WearProtocol.STALE_AFTER_MILLIS, recovered.ongoingUntil(attempt))
    }

    @Test fun longCooldownCannotKeepTheIndicatorPastTheRetryCapOrTrackingStop() {
        val now = trip.fetchedAtEpochMillis
        val snapshot = TripStateResolver().resolve(ticket, trip, Instant.ofEpochMilli(now))
        val failed = snapshot.copy(dataStale = true, lastAttemptEpochMillis = now + 90_000,
            retryAtEpochMillis = now + 3_600_000, trackingDeadlineEpochMillis = now + 600_000)
        val watch = failed.toWearJourney(null, null)
        assertEquals(now + 240_000, watch.ongoingUntil(now + 120_000))
        assertNull(watch.ongoingUntil(now + 240_000))
        val stopping = failed.copy(trackingDeadlineEpochMillis = now + 135_000)
        assertNull(stopping.toWearJourney(null, null).ongoingUntil(now + 135_000))
        val first = TrackingPolicy.checkpoint(ticket, null, failed)
        assertTrue(first.awaitingFirstFreshData)
        assertNull(first.toWearJourney(null, null).ongoingUntil(now + 120_000))
        assertFalse(TrackingPolicy.checkpoint(ticket, first, snapshot).awaitingFirstFreshData)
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
