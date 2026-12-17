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

    @Test fun syncWinningTheRaceWithListenerDeliversFreshEventExactlyOnce() {
        val previous = reduceWatchUpdate(null, update(phase = PassengerPhase.APPROACHING_ORIGIN), now, false)!!.entry
        val boarding = update(now + 1)
        val polled = reduceWatchUpdate(previous, boarding, now + 1, false)!!
        assertEquals(boarding.alert, polled.alert)
        assertNull(reduceWatchUpdate(polled.entry, boarding, now + 2, true))
        assertNull(reduceWatchUpdate(polled.entry, boarding.copy(revision = now + 3), now + 3, true)!!.alert)
    }

    @Test fun listenerWinningTheRaceWithSyncDoesNotReplayEvent() {
        val previous = reduceWatchUpdate(null, update(phase = PassengerPhase.APPROACHING_ORIGIN), now, false)!!.entry
        val boarding = update(now + 1)
        val live = reduceWatchUpdate(previous, boarding, now + 1, true)!!
        assertNotNull(live.alert)
        assertNull(reduceWatchUpdate(live.entry, boarding, now + 2, false))
    }

    @Test fun knownJourneySyncOnlyAlertsFreshEventsAndRespectsDismissal() {
        val previous = reduceWatchUpdate(null, update(phase = PassengerPhase.APPROACHING_ORIGIN), now, false)!!.entry
        val boarding = update(now + 1)
        assertNull(reduceWatchUpdate(previous, boarding, now + 120_000, false)!!.alert)
        assertNull(reduceWatchUpdate(previous.copy(dismissedSessionId = "session-1"), boarding, now + 1, false)!!.alert)
        val arrived = update(now + 1, phase = PassengerPhase.ARRIVED).copy(lifecycle = WearLifecycle.ENDED)
        assertEquals(PassengerPhase.ARRIVED, reduceWatchUpdate(previous, arrived, now + 1, false)!!.alert!!.phase)
    }

    @Test fun phoneRecoveryDoesNotConsumeFirstFreshBoardingEvent() {
        val journey = update().journey!!
        val recovered = nextWearUpdate(null, id, journey, false, now, "session-1")
        assertNull(recovered.alert)
        val firstLive = nextWearUpdate(recovered, id, journey, true, now + 1, "unused")
        assertEquals(PassengerPhase.BOARDING_SOON, firstLive.alert!!.phase)
        val restored = nextWearUpdate(firstLive, id, journey, false, now + 2, "unused")
        assertEquals(firstLive.alert, nextWearUpdate(restored, id, journey, true, now + 3, "unused").alert)
    }

    @Test fun boardingAndArrivalEventsSurvivePhoneRecoveryAndWatchPolling() {
        var sent = nextWearUpdate(null, id, update().journey!!.copy(phase = PassengerPhase.APPROACHING_ORIGIN),
            false, now, "session-1")
        var received = reduceWatchUpdate(null, sent, now, false)!!.entry
        for ((index, phase) in listOf(PassengerPhase.BOARDING_SOON, PassengerPhase.ON_BOARD,
            PassengerPhase.APPROACHING_DESTINATION, PassengerPhase.ARRIVED).withIndex()
        ) {
            val timestamp = now + index + 1
            // A phone restart recovers the latest snapshot before the fresh result arrives.
            sent = nextWearUpdate(sent, id, sent.journey!!.copy(phase = phase), false, timestamp, "unused")
            sent = nextWearUpdate(sent, id, requireNotNull(sent.journey), true, timestamp, "unused")
            val change = reduceWatchUpdate(received, sent, timestamp, false)!!
            assertEquals(phase, change.alert!!.phase)
            received = change.entry
            assertNull(reduceWatchUpdate(received, sent, timestamp, true))
        }
    }

    @Test fun completeJourneyAlertsOnlyAtMilestonesAndCancellationHasItsOwnAlert() {
        val phases = listOf(PassengerPhase.PRE_TRIP, PassengerPhase.APPROACHING_ORIGIN,
            PassengerPhase.APPROACHING_ORIGIN, PassengerPhase.BOARDING_SOON, PassengerPhase.BOARDING_SOON,
            PassengerPhase.ON_BOARD, PassengerPhase.ON_BOARD, PassengerPhase.APPROACHING_DESTINATION,
            PassengerPhase.APPROACHING_DESTINATION, PassengerPhase.ARRIVED, PassengerPhase.ARRIVED)
        var sent: WearUpdate? = null
        var received: WatchEntry? = null
        val alerts = mutableListOf<PassengerPhase>()
        for ((index, phase) in phases.withIndex()) {
            val timestamp = now + index * 1_000
            sent = nextWearUpdate(sent, id, update().journey!!.copy(phase = phase,
                lastSuccessfulFetchEpochMillis = timestamp), true, timestamp, "session-1")
            // Exercise the serialized Data Layer payload and alternating sync/listener delivery.
            val decoded = WearProtocol.decode(WearProtocol.encode(sent), id)!!
            val change = reduceWatchUpdate(received, decoded, timestamp, liveDelivery = index % 2 == 0)!!
            change.alert?.let { alerts += it.phase }
            received = WearProtocol.json.decodeFromString<WatchEntry>(
                WearProtocol.json.encodeToString(WatchEntry.serializer(), change.entry))
        }
        assertEquals(listOf(PassengerPhase.BOARDING_SOON, PassengerPhase.ON_BOARD,
            PassengerPhase.APPROACHING_DESTINATION, PassengerPhase.ARRIVED), alerts)

        val cancelled = nextWearUpdate(null, id, update().journey!!.copy(phase = PassengerPhase.CANCELLED),
            true, now, "cancelled-session")
        val first = reduceWatchUpdate(null, cancelled, now, liveDelivery = true)!!
        assertEquals(PassengerPhase.CANCELLED, first.alert!!.phase)
        assertNull(reduceWatchUpdate(first.entry, cancelled.copy(revision = now + 1), now + 1, liveDelivery = true)!!.alert)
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

    @Test fun terminalAlertUsesTripDetailsWithoutKeepingThemInTheWatchCache() {
        for (phase in listOf(PassengerPhase.ARRIVED, PassengerPhase.CANCELLED)) {
            val terminal = update(now + 1, phase = phase).copy(lifecycle = WearLifecycle.ENDED)
            val result = reduceWatchUpdate(WatchEntry(update()), terminal, now + 1, true)!!
            assertEquals(WearLifecycle.ENDED, result.entry.update.lifecycle)
            assertNull(result.entry.update.journey)
            assertNull(result.entry.update.alert)
            assertEquals(phase, result.alert!!.phase)
            assertEquals(terminal.journey, result.notificationEntry.update.journey)
            assertEquals(terminal.alert!!.id, result.entry.handledAlertId)
        }
    }

    @Test fun existingCacheCleanupPurgesAllFinishedJourneysAndPreservesActiveTracking() {
        val active = WatchEntry(update(), dismissedSessionId = "session-1", handledAlertId = "handled")
        assertEquals(active, active.withoutFinishedJourney())
        for (phase in listOf(PassengerPhase.ARRIVED, PassengerPhase.CANCELLED, PassengerPhase.STOPPED)) {
            val cached = active.copy(update = update(phase = phase).copy(lifecycle = WearLifecycle.ENDED))
            val cleaned = cached.withoutFinishedJourney()
            val encoded = WearProtocol.json.encodeToString(WatchEntry.serializer(), cleaned)
            val restored = WearProtocol.json.decodeFromString<WatchEntry>(encoded)
            assertNull(restored.update.journey)
            assertNull(restored.update.alert)
            assertFalse(encoded.contains("Aveiro"))
            assertFalse(encoded.contains("32A"))
            assertEquals(cached.update.revision, restored.update.revision)
            assertEquals(cached.update.sessionId, restored.update.sessionId)
            assertEquals(cached.dismissedSessionId, restored.dismissedSessionId)
            assertEquals(cached.handledAlertId, restored.handledAlertId)
        }
    }

    @Test fun completedJourneyDoesNotReappearOrReplayArrivalAfterReconnectOrRestart() {
        val active = WatchEntry(update(phase = PassengerPhase.APPROACHING_DESTINATION))
        val ended = update(now + 2, phase = PassengerPhase.ARRIVED).copy(lifecycle = WearLifecycle.ENDED)
        val result = reduceWatchUpdate(active, ended, now + 2, true)!!
        assertNotNull(result.alert)
        val restored = WearProtocol.json.decodeFromString<WatchEntry>(
            WearProtocol.json.encodeToString(WatchEntry.serializer(), result.entry))
        assertNull(reduceWatchUpdate(restored, update(now + 1), now + 3, true))
        assertNull(reduceWatchUpdate(restored, ended, now + 3, false))
        val reconnect = reduceWatchUpdate(restored, ended.copy(revision = now + 4), now + 4, false)!!
        assertNull(reconnect.entry.update.journey)
        assertNull(reconnect.alert)

        val restarted = reduceWatchUpdate(reconnect.entry, update(now + 5, session = "session-2"), now + 5, true)!!
        assertNotNull(restarted.entry.update.journey)
        assertFalse(restarted.entry.dismissed)
        assertNotNull(restarted.alert)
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

    @Test fun variableLatencyDoesNotSkipAThirtySecondRefresh() {
        val old = update(revision = now + 1_000)
        val next = old.copy(revision = now + 29_900,
            journey = old.journey!!.copy(lastSuccessfulFetchEpochMillis = now + 29_800))
        assertTrue(shouldPublishWearUpdate(old, next, nextPollAt = now + 59_900))
    }

    @Test fun republishingTheSameResultDoesNotPostponeFreshData() {
        val old = update()
        val next = old.copy(revision = now + 30_000,
            journey = old.journey!!.copy(lastSuccessfulFetchEpochMillis = now + 30_000))
        assertTrue(shouldPublishWearUpdate(old.copy(revision = now + 29_000), next, now + 60_000))
        assertFalse(shouldPublishWearUpdate(old, old, now + 60_000))
    }

    @Test fun coalesceOnlyIfTheNextPollIsWithinThirtySecondsOfThePublishedReading() {
        val old = update()
        val fresh = old.copy(revision = now + 10_000,
            journey = old.journey!!.copy(lastSuccessfulFetchEpochMillis = now + 10_000))
        assertFalse(shouldPublishWearUpdate(old, fresh, nextPollAt = now + 30_000))
        assertTrue(shouldPublishWearUpdate(old, fresh, nextPollAt = now + 30_001))
    }

    @Test fun withoutARetryDeadlineTheOriginalChipExpiryStillApplies() {
        val journey = update().journey!!.copy(dataStale = true)
        val expiry = now + WearProtocol.STALE_AFTER_MILLIS
        assertTrue(journey.isStale(now + 30_000))
        assertEquals(expiry, journey.ongoingUntil(now + 30_000))
        assertEquals(expiry, journey.ongoingUntil(expiry - 1))
        assertNull(journey.ongoingUntil(expiry))
        assertNull(nextWearUpdate(null, id, journey, true, now + 30_000, "session").alert)
        for (phase in listOf(PassengerPhase.DATA_UNAVAILABLE, PassengerPhase.CANCELLED,
            PassengerPhase.ARRIVED, PassengerPhase.STOPPED)) {
            assertNull(journey.copy(phase = phase).ongoingUntil(now))
        }
    }

    @Test fun retryDeadlineKeepsOnlyAnActiveStaticChipAndDoesNotReplayAlerts() {
        val staleAt = now + WearProtocol.STALE_AFTER_MILLIS
        val retryUntil = staleAt + 90_000
        val journey = update().journey!!.copy(dataStale = true, retryIndicatorUntilEpochMillis = retryUntil)
        val retry = nextWearUpdate(null, id, journey, true, staleAt, "session")
        assertNull(retry.alert)
        assertEquals(retryUntil, journey.ongoingUntil(staleAt))
        assertNull(journey.ongoingUntil(retryUntil))
        assertNull(journey.copy(dataStale = false).ongoingUntil(staleAt))
        assertNull(journey.copy(phase = PassengerPhase.ARRIVED).ongoingUntil(staleAt))
        val extended = retry.copy(revision = staleAt + 1,
            journey = journey.copy(retryIndicatorUntilEpochMillis = retryUntil + 30_000))
        assertTrue(shouldPublishWearUpdate(retry, extended, staleAt + 10_000))
        assertFalse(shouldPublishWearUpdate(extended, extended.copy(revision = retryUntil), retryUntil + 10_000))
        val dismissed = WatchEntry(retry, dismissedSessionId = retry.sessionId)
        assertTrue(reduceWatchUpdate(dismissed, extended, staleAt + 1, true)!!.entry.dismissed)
    }

    @Test fun completedJourneysDoNotGenerateHeartbeatsDuringOtherTrips() {
        for (lifecycle in listOf(WearLifecycle.ENDED, WearLifecycle.REMOVED)) {
            val old = update().copy(lifecycle = lifecycle)
            assertFalse(shouldPublishWearUpdate(old, old.copy(revision = now + 1), now + 86_400_000))
        }
    }

    @Test fun smallProgressChangesCoalesceButBoardingDetailsPublishImmediately() {
        val old = update()
        val journey = requireNotNull(old.journey)
        assertFalse(shouldPublishWearUpdate(old, old.copy(journey = journey.copy(progress = 9)), now + 1))
        assertTrue(shouldPublishWearUpdate(old, old.copy(journey = journey.copy(progress = 10)), now + 1))
        assertTrue(shouldPublishWearUpdate(old, old.copy(journey = journey.copy(platform = "3")), now + 1))
        assertTrue(shouldPublishWearUpdate(old, old.copy(journey = journey.copy(seat = "107A")), now + 1))
    }

    @Test fun deletionAndTrackingEndPublishImmediately() {
        val old = update()
        assertTrue(shouldPublishWearUpdate(old, old.copy(lifecycle = WearLifecycle.REMOVED, journey = null), now + 1))
        assertTrue(shouldPublishWearUpdate(old, old.copy(lifecycle = WearLifecycle.ENDED), now + 1))
        assertTrue(shouldPublishWearUpdate(null, old, now))
    }
}
