package pt.cpcompanion.wear.shared

import org.junit.Assert.*
import org.junit.Test
import pt.cpcompanion.model.PassengerPhase

class WearJourneyTest {
    private val now = 1_000_000L
    private val id = "00000000-0000-0000-0000-000000000001"
    private fun update(revision: Long = now, session: String = "session-1", phase: PassengerPhase = PassengerPhase.BOARDING_SOON) = WearUpdate(
        ticketId = id, sessionId = session, revision = revision, lifecycle = WearLifecycle.ACTIVE,
        journey = WearJourney(trainNumber = "133", serviceDate = "2026-12-04", phase = phase,
            originName = "Aveiro", destinationName = "Porto", carriage = "10", seat = "32A",
            lastSuccessfulFetchEpochMillis = now),
        alert = WearAlert("$session:$phase", phase, now),
    )

    @Test fun boardingWindowIncludesBothDepartureBoundaries() {
        for (offset in listOf(-180_000L, -1L, 0L, 1L, 180_000L)) {
            assertTrue(BoardingDisplay.showsSeat(PassengerPhase.ON_BOARD, now, now + offset))
        }
        for (offset in listOf(-180_001L, 180_001L)) {
            assertFalse(BoardingDisplay.showsSeat(PassengerPhase.ON_BOARD, now, now + offset))
        }
    }

    @Test fun boardingPhaseDoesNotDependOnSeatAvailabilityOrDepartureTime() {
        assertTrue(BoardingDisplay.showsSeat(PassengerPhase.BOARDING_SOON, null, now))
        assertFalse(BoardingDisplay.showsSeat(PassengerPhase.ON_BOARD, null, now))
        for (phase in PassengerPhase.entries.filter { it !in setOf(PassengerPhase.BOARDING_SOON, PassengerPhase.ON_BOARD) }) {
            assertFalse(BoardingDisplay.showsSeat(phase, now, now))
        }
    }

    @Test fun changedDepartureMovesSeatWindow() {
        assertTrue(BoardingDisplay.showsSeat(PassengerPhase.ON_BOARD, now, now + 120_000))
        assertFalse(BoardingDisplay.showsSeat(PassengerPhase.ON_BOARD, now + 600_000, now + 120_000))
    }

    @Test fun protocolRoundTripsCallingPointsAndIndividualMissingSeatFields() {
        val update = update().let {
            it.copy(journey = it.journey!!.copy(carriage = null, seat = "107A",
                stops = listOf(WearStop("1", "Aveiro", expectedArrival = "2026-12-04T10:00:00+00:00"))))
        }
        assertEquals(update, WearProtocol.decode(WearProtocol.encode(update), id))
        assertEquals(id, WearProtocol.ticketId(WearProtocol.path(id)))
    }

    @Test fun protocolRejectsWrongJourneyVersionAndMalformedData() {
        assertNull(WearProtocol.decode(WearProtocol.encode(update().copy(schemaVersion = 2)), id))
        assertNull(WearProtocol.decode(WearProtocol.encode(update()), "00000000-0000-0000-0000-000000000002"))
        assertNull(WearProtocol.decode("not JSON".toByteArray(), id))
        assertNull(WearProtocol.decode(WearProtocol.encode(update().copy(journey = null)), id))
        assertNull(WearProtocol.ticketId("/other/$id"))
        assertNull(WearProtocol.ticketId(WearProtocol.JOURNEY_PREFIX + "../bad"))
        assertNull(WearProtocol.decode(ByteArray(WearProtocol.MAX_PAYLOAD_BYTES + 1), id))
    }

    @Test fun localAgeBecomesStaleExactlyAfterTwoMinutes() {
        val journey = update().journey!!
        assertFalse(journey.isStale(now + 119_999))
        assertTrue(journey.isStale(now + 120_000))
        assertTrue(journey.copy(dataStale = true).isStale(now))
    }

    @Test fun eventIsAlertedOnceAcrossHeartbeatsAndSerializationRestart() {
        val first = reduceWatchUpdate(null, update(), now, true)!!
        assertNotNull(first.alert)
        val restored = WearProtocol.json.decodeFromString<WatchEntry>(WearProtocol.json.encodeToString(WatchEntry.serializer(), first.entry))
        val heartbeat = reduceWatchUpdate(restored, update(now + 1), now + 1, true)!!
        assertNull(heartbeat.alert)
        assertNull(reduceWatchUpdate(heartbeat.entry, update(now + 1), now + 1, true))
    }

    @Test fun initialHydrationAndStaleReconnectDoNotReplayAlerts() {
        val hydrated = reduceWatchUpdate(null, update(), now, false)!!
        assertNull(hydrated.alert)
        assertNull(reduceWatchUpdate(hydrated.entry, update(now + 1), now + 1, true)!!.alert)
        assertNull(reduceWatchUpdate(null, update(), now + 120_000, true)!!.alert)
        val stale = update().let { it.copy(journey = it.journey!!.copy(dataStale = true)) }
        assertNull(reduceWatchUpdate(null, stale, now, true)!!.alert)
    }

    @Test fun dismissalSurvivesUpdatesAndOnlyNewSessionRestoresNotification() {
        val dismissed = WatchEntry(update(), dismissedSessionId = "session-1")
        val heartbeat = reduceWatchUpdate(dismissed, update(now + 1), now + 1, true)!!
        assertTrue(heartbeat.entry.dismissed)
        assertNull(heartbeat.alert)
        val restarted = reduceWatchUpdate(heartbeat.entry, update(now + 2, session = "session-2"), now + 2, true)!!
        assertFalse(restarted.entry.dismissed)
        assertNotNull(restarted.alert)
    }

    @Test fun tombstonePreventsOlderStateFromResurrectingDeletedJourney() {
        val removed = update(now + 2).copy(lifecycle = WearLifecycle.REMOVED, journey = null, alert = null)
        val received = reduceWatchUpdate(WatchEntry(update()), removed, now + 2, true)!!
        assertNull(received.entry.update.journey)
        assertNull(received.alert)
        assertNull(reduceWatchUpdate(received.entry, update(now + 1), now + 3, true))
        assertEquals(removed, WearProtocol.decode(WearProtocol.encode(removed), id))
    }

    @Test fun terminalAlertEndsOngoingTrackingWithoutLosingTripDetails() {
        for (phase in listOf(PassengerPhase.ARRIVED, PassengerPhase.CANCELLED)) {
            val terminal = update(now + 1, phase = phase).copy(lifecycle = WearLifecycle.ENDED)
            val result = reduceWatchUpdate(WatchEntry(update()), terminal, now + 1, true)!!
            assertEquals(WearLifecycle.ENDED, result.entry.update.lifecycle)
            assertNotNull(result.entry.update.journey)
            assertEquals(phase, result.alert!!.phase)
        }
    }

    @Test fun concurrentJourneysKeepTheirOwnEventAndDismissalState() {
        val first = WatchEntry(update(), dismissedSessionId = "session-1")
        val other = update().copy(ticketId = "00000000-0000-0000-0000-000000000002", sessionId = "other")
        assertTrue(first.dismissed)
        assertFalse(reduceWatchUpdate(null, other, now, true)!!.entry.dismissed)
    }

    @Test fun notificationExpiryDoesNotBecomeUserDismissal() {
        assertTrue(isUserDismissal(now + 1, now))
        assertFalse(isUserDismissal(now, now))
        assertFalse(isUserDismissal(now - 1, now))
        assertTrue(isUserDismissal(0, now)) // A stale-data notification has no timeout.
    }

    @Test fun recoveredArrivalKeepsSessionAndDoesNotCreateAnotherArrivalEvent() {
        val arrived = nextWearUpdate(update(), id, update().journey!!.copy(phase = PassengerPhase.ARRIVED), true, now + 1, "unused")
        val recovered = nextWearUpdate(arrived, id, arrived.journey!!, true, now + 2, "must-not-be-used")
        assertEquals(arrived.sessionId, recovered.sessionId)
        assertEquals(arrived.alert, recovered.alert)
        assertEquals(WearLifecycle.ENDED, recovered.lifecycle)
        val oldEntry = reduceWatchUpdate(null, arrived, now + 1, true)!!.entry
        assertNull(reduceWatchUpdate(oldEntry, recovered, now + 2, true)!!.alert)
    }

    @Test fun genuineRestartHasNewSessionWithoutCarryingAnOldArrivalAlert() {
        val arrived = nextWearUpdate(update(), id, update().journey!!.copy(phase = PassengerPhase.ARRIVED), true, now + 1, "unused")
        val restarted = nextWearUpdate(arrived, id, arrived.journey!!.copy(phase = PassengerPhase.APPROACHING_ORIGIN), true, now + 2, "session-2")
        assertEquals("session-2", restarted.sessionId)
        assertEquals(WearLifecycle.ACTIVE, restarted.lifecycle)
        assertNull(restarted.alert)
    }

    @Test fun senderRevisionsStayOrderedAcrossClockChanges() {
        val old = update(revision = now + 60_000)
        val result = nextWearUpdate(old, id, old.journey!!, true, now, "unused")
        assertEquals(old.revision + 1, result.revision)
    }

    @Test fun freshnessOnlyPublicationOccursAtMostOncePerMinute() {
        val old = update()
        val fresh = old.copy(revision = now + 30_000,
            journey = old.journey!!.copy(lastSuccessfulFetchEpochMillis = now + 30_000))
        assertFalse(shouldPublishWearUpdate(old, fresh, now, now + 59_999))
        assertTrue(shouldPublishWearUpdate(old, fresh, now, now + 60_000))
    }

    @Test fun completedJourneysDoNotGenerateHeartbeatsDuringOtherTrips() {
        for (lifecycle in listOf(WearLifecycle.ENDED, WearLifecycle.REMOVED)) {
            val old = update().copy(lifecycle = lifecycle)
            assertFalse(shouldPublishWearUpdate(old, old.copy(revision = now + 1), now, now + 86_400_000))
        }
    }

    @Test fun smallProgressChangesCoalesceButBoardingDetailsPublishImmediately() {
        val old = update()
        assertFalse(shouldPublishWearUpdate(old, old.copy(journey = old.journey!!.copy(progress = 9)), now, now + 1))
        assertTrue(shouldPublishWearUpdate(old, old.copy(journey = old.journey!!.copy(progress = 10)), now, now + 1))
        assertTrue(shouldPublishWearUpdate(old, old.copy(journey = old.journey!!.copy(platform = "3")), now, now + 1))
        assertTrue(shouldPublishWearUpdate(old, old.copy(journey = old.journey!!.copy(seat = "107A")), now, now + 1))
    }

    @Test fun deletionAndTrackingEndPublishImmediately() {
        val old = update()
        assertTrue(shouldPublishWearUpdate(old, old.copy(lifecycle = WearLifecycle.REMOVED, journey = null), now, now + 1))
        assertTrue(shouldPublishWearUpdate(old, old.copy(lifecycle = WearLifecycle.ENDED), now, now + 1))
        assertTrue(shouldPublishWearUpdate(null, old, now, now))
    }
}
