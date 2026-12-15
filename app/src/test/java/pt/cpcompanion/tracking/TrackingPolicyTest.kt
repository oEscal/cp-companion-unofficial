package pt.cpcompanion.tracking

import java.time.Instant
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import pt.cpcompanion.R
import pt.cpcompanion.domain.TripStateResolver
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.StationRef
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TicketAutomationState
import pt.cpcompanion.model.TrackingFailureCategory
import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.model.TrainStop
import pt.cpcompanion.model.TrainTrip

class TrackingPolicyTest {
    private val minute = 60_000L
    private val arrival = Instant.parse("2026-12-10T22:00:00Z").toEpochMilli()
    private val resolver = TripStateResolver()
    private val ticket = Ticket(
        id = "ticket", trainNumber = "321", serviceDate = "2026-12-10",
        originStationCode = "A", destinationStationCode = "B",
        scheduledDepartureEpochMillis = arrival - 60 * minute, scheduledArrivalEpochMillis = arrival,
    )
    private val timetable = TrainTrip(
        trainNumber = ticket.trainNumber, serviceDate = ticket.serviceDate, fetchedAtEpochMillis = arrival,
        stops = listOf(
            TrainStop(StationRef("A", "Start"), scheduledDeparture = "21:00"),
            TrainStop(StationRef("B", "End"), scheduledArrival = "22:00"),
        ),
    )

    private fun resolve(now: Long, trip: TrainTrip = timetable, previous: TrackingSnapshot? = null) =
        resolver.resolve(ticket, trip.copy(fetchedAtEpochMillis = now), Instant.ofEpochMilli(now), previous)

    private fun restart(snapshot: TrackingSnapshot): TrackingSnapshot =
        TrackingPolicy.restore(ticket, Json.decodeFromString(Json.encodeToString(snapshot)))

    @Test
    fun timetableOnlyOvernightStopsWithoutArrivalEvenAfterRestart() {
        for (report in listOf(null, "A")) {
            val trip = timetable.copy(lastReportedStationCode = report)
            var now = arrival
            var previous: TrackingSnapshot? = null
            var calls = 0
            while (now < arrival + 8 * 60 * minute) {
                if (previous != null && TrackingPolicy.stopReason(previous, now) != null) break
                val snapshot = TrackingPolicy.checkpoint(ticket, previous, resolve(now, trip, previous))
                assertEquals(PassengerPhase.ON_BOARD, snapshot.phase)
                calls++
                previous = if (calls == 25) restart(snapshot) else snapshot
                now = TrackingPolicy.nextCheckAt(snapshot, now)
            }
            assertEquals(arrival + 60 * minute, now)
            assertEquals(128, calls)
            val reason = requireNotNull(TrackingPolicy.stopReason(requireNotNull(previous), now))
            assertEquals(R.string.tracking_arrival_timeout, reason)
            val ended = TrackingPolicy.failedTicket(ticket, "Arrival unconfirmed")
            assertFalse(ended.automaticTrackingEnabled)
            assertEquals(TicketAutomationState.FAILED, ended.automationState)
            assertNull(ended.completedAtEpochMillis)
        }
    }

    @Test
    fun cadenceTracksBoardingArrivalAndOverdueTime() {
        fun interval(minutes: Int): Long {
            val now = arrival + minutes * minute
            return TrackingPolicy.pollInterval(resolve(now), now)
        }
        assertEquals(30_000L, interval(-115))
        assertEquals(10_000L, interval(-64))
        assertEquals(30_000L, interval(-50))
        assertEquals(30_000L, interval(-20))
        assertEquals(10_000L, interval(-5))
        assertEquals(10_000L, interval(1))
        assertEquals(30_000L, interval(5))
        assertEquals(30_000L, interval(15))
    }

    @Test
    fun networkRetriesIncreaseInThirtySecondStepsAndStopAtTwoMinutes() {
        val start = arrival - 45 * minute
        val live = TrackingPolicy.checkpoint(ticket, null, resolve(start))
        assertEquals(start + 30_000L, TrackingPolicy.nextCheckAt(live, start + 5_000L, start))
        assertEquals(start + 35_000L, TrackingPolicy.nextCheckAt(live, start + 35_000L, start))
        for ((count, seconds) in listOf(1 to 30, 2 to 60, 3 to 90, 4 to 120, 5 to 120, 25 to 120)) {
            val error = resolver.unavailable(live, count).copy(lastAttemptEpochMillis = start + 8_000L)
            val saved = TrackingPolicy.checkpoint(ticket, live, error)
            assertEquals(start + seconds * 1_000L, TrackingPolicy.nextCheckAt(restart(saved), start + 8_000L, start))
        }
    }

    @Test
    fun lateTrainCrossesMidnightAndKeepsItsAllowanceWhenDelayDisappears() {
        val trip = timetable.copy(overallDelayMinutes = 150)
        val delayed = TrackingPolicy.checkpoint(ticket, null, resolve(arrival, trip))
        val later = arrival + 130 * minute
        val missing = TrackingPolicy.checkpoint(ticket, delayed, resolve(later, previous = delayed))
        assertNull(TrackingPolicy.stopReason(restart(missing), later))
        assertEquals(arrival + 210 * minute, TrackingPolicy.stopAt(missing))
        assertEquals(PassengerPhase.APPROACHING_DESTINATION, resolve(arrival + 145 * minute, trip).phase)
        assertEquals(PassengerPhase.ARRIVED, resolve(arrival + 171 * minute, trip).phase)
        val moving = TrackingPolicy.checkpoint(ticket, missing, resolve(later, trip.copy(overallDelayMinutes = 400)))
        assertEquals(arrival + 360 * minute, TrackingPolicy.stopAt(moving))
    }

    @Test
    fun missingDelayDoesNotRenewItsOwnObservationOrConfirmArrival() {
        val first = resolve(arrival + 19 * minute, timetable.copy(overallDelayMinutes = 0))
        val retained = resolve(arrival + 21 * minute, previous = first)
        assertEquals(0, retained.delayMinutes)
        assertEquals(PassengerPhase.ON_BOARD, retained.phase)
        val expired = resolve(arrival + 25 * minute, previous = retained)
        assertNull(expired.delayMinutes)
        assertEquals(PassengerPhase.ON_BOARD, expired.phase)
    }

    @Test
    fun rateLimitsAndNetworkErrorsShareOneOutageUntilRecovery() {
        val stale = resolve(arrival, timetable.copy(dataStale = true, cooldownUntilEpochMillis = arrival + 90 * minute))
        assertEquals(TrackingFailureCategory.RATE_LIMITED, stale.failureCategory)
        val first = TrackingPolicy.checkpoint(ticket, null, stale)
        assertEquals(arrival + 20 * minute, TrackingPolicy.nextCheckAt(first, arrival))
        val error = resolver.unavailable(first, 2).copy(lastAttemptEpochMillis = arrival + 18 * minute)
        val second = TrackingPolicy.checkpoint(ticket, restart(first), error)
        assertEquals(2, second.consecutiveFailures)
        assertEquals(arrival + 19 * minute, TrackingPolicy.nextCheckAt(second, arrival + 18 * minute))
        assertEquals(R.string.tracking_outage_timeout, TrackingPolicy.stopReason(restart(second), arrival + 20 * minute))
        val recovered = TrackingPolicy.checkpoint(ticket, second, resolve(arrival + 19 * minute))
        assertNull(recovered.unavailableSinceEpochMillis)
        assertNull(TrackingPolicy.stopReason(recovered, arrival + 20 * minute))
        assertEquals(0, recovered.consecutiveFailures)
        val nextFailure = resolver.unavailable(recovered, recovered.consecutiveFailures + 1)
            .copy(lastAttemptEpochMillis = arrival + 20 * minute)
        val restarted = TrackingPolicy.checkpoint(ticket, recovered, nextFailure)
        assertEquals(arrival + 20 * minute + 30_000L, TrackingPolicy.nextCheckAt(restarted, arrival + 20 * minute))
    }

    @Test
    fun oldCheckpointsUseSavedTimesAndNeverRestartAnExpiredSession() {
        val legacy = resolve(arrival)
        assertNotNull(TrackingPolicy.stopReason(restart(legacy), arrival + 60 * minute))
        assertNotNull(TrackingPolicy.stopReason(restart(legacy.copy(dataStale = true)), arrival + 20 * minute))
        val delayed = resolve(arrival, timetable.copy(overallDelayMinutes = 90))
        assertNull(TrackingPolicy.stopReason(restart(delayed), arrival + 60 * minute))
    }

    @Test
    fun recoveryChecksActiveClaimsEvenBeforeTheFirstResponse() {
        val late = arrival + 70 * minute
        assertNull(TrackingPolicy.recoveryStopReason(ticket, null, arrival))
        assertNotNull(TrackingPolicy.recoveryStopReason(ticket, null, late))
        val delayed = resolve(arrival, timetable.copy(overallDelayMinutes = 90))
        assertNull(TrackingPolicy.recoveryStopReason(ticket, delayed, late))
    }

    @Test
    fun missingAllTimesHasAFixedLimitEvenAcrossSuccessfulPolls() {
        val unknown = ticket.copy(scheduledArrivalEpochMillis = null, scheduledDepartureEpochMillis = null)
        val snapshot = resolve(arrival, timetable.copy(stops = timetable.stops.map {
            it.copy(scheduledArrival = null, scheduledDeparture = null)
        }))
        val first = TrackingPolicy.checkpoint(unknown, null, snapshot)
        val next = TrackingPolicy.checkpoint(unknown, first, snapshot.copy(lastAttemptEpochMillis = arrival + 300 * minute))
        assertEquals(arrival + 360 * minute, TrackingPolicy.stopAt(next))
        assertEquals(30_000L, TrackingPolicy.pollInterval(next, arrival))
        assertEquals(arrival + 60 * minute, TrackingPolicy.stopAt(TrackingPolicy.checkpoint(ticket, null, snapshot)))
        val delayed = snapshot.copy(liveTrip = timetable.copy(overallDelayMinutes = 90))
        assertEquals(arrival + 150 * minute, TrackingPolicy.stopAt(TrackingPolicy.checkpoint(ticket, null, delayed)))
        val known = TrackingPolicy.checkpoint(unknown, next, resolve(arrival))
        assertEquals(arrival + 60 * minute, TrackingPolicy.stopAt(known))
    }

    @Test
    fun onlyFreshTerminalStatusEndsTheJourneyAsArrivedOrCancelled() {
        for (status in listOf("COMPLETED", "CANCELLED")) {
            val trip = timetable.copy(status = status)
            val terminal = if (status == "COMPLETED") PassengerPhase.ARRIVED else PassengerPhase.CANCELLED
            assertEquals(terminal, resolve(arrival, trip).phase)
            assertEquals(PassengerPhase.DATA_UNAVAILABLE, resolve(arrival, trip.copy(dataStale = true)).phase)
        }
        assertEquals(PassengerPhase.ARRIVED, resolve(arrival, timetable.copy(lastReportedStationCode = "B")).phase)
    }
}
