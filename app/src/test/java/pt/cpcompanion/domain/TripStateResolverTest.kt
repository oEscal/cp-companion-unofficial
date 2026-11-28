package pt.cpcompanion.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.StationRef
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TrainStop
import pt.cpcompanion.model.TrainTrip

class TripStateResolverTest {
    private val resolver = TripStateResolver()

    @Test
    fun moreThanOneHourBeforeOrigin_remainsPreTrip() {
        val date = LocalDate.of(2026, 7, 11)
        val now = date.atTime(18, 30).atZone(ZoneId.of("Europe/Lisbon")).toInstant()
        val snapshot = resolver.resolve(ticket(date), trip(date), now)

        assertEquals(PassengerPhase.PRE_TRIP, snapshot.phase)
    }

    @Test
    fun fiveMinutesBeforeOrigin_entersBoardingSoonAndCarriesSeatData() {
        val date = LocalDate.of(2026, 7, 11)
        val now = date.atTime(20, 1).atZone(ZoneId.of("Europe/Lisbon")).toInstant()
        val snapshot = resolver.resolve(ticket(date), trip(date), now)

        assertEquals(PassengerPhase.BOARDING_SOON, snapshot.phase)
        assertEquals("4", snapshot.carriage)
        assertEquals("32A", snapshot.seat)
        assertEquals("7", snapshot.platform)
    }

    @Test
    fun intermediateBoardingStation_countsDownToArrivalButReminderUsesDeparture() {
        val date = LocalDate.of(2026, 7, 11)
        val ticket = ticket(date).copy(
            originStationCode = "94-35170",
            originName = "Bencanta",
        )
        val now = date.atTime(20, 7).atZone(ZoneId.of("Europe/Lisbon")).toInstant()
        val snapshot = resolver.resolve(ticket, trip(date), now)

        assertEquals(PassengerPhase.APPROACHING_ORIGIN, snapshot.phase)
        assertEquals(
            date.atTime(20, 13).atZone(ZoneId.of("Europe/Lisbon")).toInstant().toEpochMilli(),
            snapshot.expectedEventEpochMillis,
        )
        assertEquals(
            date.atTime(20, 10).atZone(ZoneId.of("Europe/Lisbon")).toInstant().toEpochMilli(),
            snapshot.scheduledOriginEpochMillis,
        )
    }

    @Test
    fun arrivalJustPassedBeforeDeparture_staysBoardingSoonAndKeepsSeatChip() {
        val date = LocalDate.of(2026, 7, 11)
        val ticket = ticket(date).copy(
            originStationCode = "94-35170",
            originName = "Bencanta",
        )
        val delayedDepartureTrip = trip(date).copy(
            stops = trip(date).stops.map { stop ->
                if (stop.station.code == "94-35170") {
                    stop.copy(expectedDeparture = "20:15")
                } else {
                    stop
                }
            },
        )
        val now = date.atTime(20, 13, 30).atZone(ZoneId.of("Europe/Lisbon")).toInstant()
        val snapshot = resolver.resolve(ticket, delayedDepartureTrip, now)

        assertEquals(PassengerPhase.BOARDING_SOON, snapshot.phase)
        assertEquals("C4·32A", StatusChipFormatter.format(snapshot, now.toEpochMilli()))
    }

    @Test
    fun afterOriginBeforeDestination_entersOnBoard() {
        val date = LocalDate.of(2026, 7, 11)
        val now = date.atTime(20, 20).atZone(ZoneId.of("Europe/Lisbon")).toInstant()
        val snapshot = resolver.resolve(ticket(date), trip(date), now)

        assertEquals(PassengerPhase.ON_BOARD, snapshot.phase)
        assertEquals("Figueira da Foz", snapshot.destinationName)
        assertEquals("7", snapshot.platform)
        assertEquals(
            date.atTime(21, 8).atZone(ZoneId.of("Europe/Lisbon")).toInstant().toEpochMilli(),
            snapshot.expectedEventEpochMillis,
        )
    }

    @Test
    fun nearDestination_entersApproachingDestination() {
        val date = LocalDate.of(2026, 7, 11)
        val now = date.atTime(20, 58).atZone(ZoneId.of("Europe/Lisbon")).toInstant()
        val snapshot = resolver.resolve(ticket(date), trip(date), now)

        assertEquals(PassengerPhase.APPROACHING_DESTINATION, snapshot.phase)
    }

    @Test
    fun delayWithoutEta_derivesExpectedArrivalAndDoesNotArriveEarly() {
        val date = LocalDate.of(2026, 7, 11)
        val delayedTrip = trip(date).copy(
            overallDelayMinutes = 20,
            stops = trip(date).stops.map { it.copy(expectedArrival = null, expectedDeparture = null, delayMinutes = 20) },
        )
        val now = date.atTime(21, 10).atZone(ZoneId.of("Europe/Lisbon")).toInstant()
        val snapshot = resolver.resolve(ticket(date), delayedTrip, now)

        assertEquals(PassengerPhase.ON_BOARD, snapshot.phase)
        assertEquals(
            date.atTime(21, 25).atZone(ZoneId.of("Europe/Lisbon")).toInstant().toEpochMilli(),
            snapshot.expectedDestinationEpochMillis,
        )
    }

    @Test
    fun temporarilyMissingDelay_reusesRecentPreviousDelay() {
        val date = LocalDate.of(2026, 7, 11)
        val zone = ZoneId.of("Europe/Lisbon")
        val firstNow = date.atTime(20, 0).atZone(zone).toInstant()

        val delayedTrip = trip(date).copy(
            overallDelayMinutes = 12,
            stops = trip(date).stops.map {
                it.copy(
                    expectedArrival = null,
                    expectedDeparture = null,
                    delayMinutes = null,
                )
            },
            fetchedAtEpochMillis = firstNow.toEpochMilli(),
        )

        val previous = resolver.resolve(
            ticket = ticket(date),
            trip = delayedTrip,
            now = firstNow,
        )

        val missingDelayTrip = delayedTrip.copy(
            overallDelayMinutes = null,
            fetchedAtEpochMillis = firstNow.plusSeconds(30).toEpochMilli(),
        )

        val current = resolver.resolve(
            ticket = ticket(date),
            trip = missingDelayTrip,
            now = firstNow.plusSeconds(30),
            previousSnapshot = previous,
        )

        assertEquals(12, current.delayMinutes)

        assertEquals(
            date.atTime(20, 14)
                .atZone(zone)
                .toInstant()
                .toEpochMilli(),
            current.expectedOriginEpochMillis,
        )
    }

    @Test
    fun suppressedIntermediateStop_isDisruptionNotJourneyCancellation() {
        val date = LocalDate.of(2026, 7, 11)
        val stops = trip(date).stops.toMutableList().apply {
            this[1] = this[1].copy(suppressionCode = "SKIP", suppressionDesignation = "Stop suppressed")
        }
        val snapshot = resolver.resolve(
            ticket(date),
            trip(date).copy(stops = stops),
            date.atTime(20, 20).atZone(ZoneId.of("Europe/Lisbon")).toInstant(),
        )

        assertEquals(PassengerPhase.ON_BOARD, snapshot.phase)
    }

    @Test
    fun suppressedDestination_isTerminalForPassengerJourney() {
        val date = LocalDate.of(2026, 7, 11)
        val stops = trip(date).stops.toMutableList().apply {
            this[lastIndex] = this[lastIndex].copy(suppressionCode = "SKIP")
        }
        val snapshot = resolver.resolve(ticket(date), trip(date).copy(stops = stops), Instant.now())

        assertEquals(PassengerPhase.CANCELLED, snapshot.phase)
    }


    @Test
    fun scheduledOnlyArrivalInPast_doesNotCompleteWithoutObservedProgress() {
        val date = LocalDate.of(2026, 7, 11)
        val noLiveTimes = trip(date).copy(
            overallDelayMinutes = null,
            lastReportedStationCode = "94-35170",
            stops = trip(date).stops.map {
                it.copy(expectedArrival = null, expectedDeparture = null, delayMinutes = null)
            },
        )
        val now = date.atTime(21, 12).atZone(ZoneId.of("Europe/Lisbon")).toInstant()

        val snapshot = resolver.resolve(ticket(date), noLiveTimes, now)

        assertEquals(PassengerPhase.ON_BOARD, snapshot.phase)
    }

    @Test
    fun observedArrivalPastGrace_canCompleteWhenFresh() {
        val date = LocalDate.of(2026, 7, 11)
        val now = date.atTime(21, 29).atZone(ZoneId.of("Europe/Lisbon")).toInstant()

        val snapshot = resolver.resolve(ticket(date), trip(date), now)

        assertEquals(PassengerPhase.ARRIVED, snapshot.phase)
    }

    @Test
    fun unavailablePreservesPhaseAndSuccessfulTimestamp() {
        val date = LocalDate.of(2026, 7, 11)
        val now = date.atTime(20, 20).atZone(ZoneId.of("Europe/Lisbon")).toInstant()
        val live = resolver.resolve(ticket(date), trip(date), now)
        val unavailable = resolver.unavailable(live, failures = 2)

        assertEquals(live.phase, unavailable.phase)
        assertEquals(live.lastSuccessfulFetchEpochMillis, unavailable.lastSuccessfulFetchEpochMillis)
        assertEquals(2, unavailable.consecutiveFailures)
    }

    @Test
    fun twoStopTrip_hasNoIntermediateMarkersAndProgressTracksBetweenEndpoints() {
        val date = LocalDate.of(2026, 7, 11)
        val zone = ZoneId.of("Europe/Lisbon")
        val twoStopTrip = trip(date).copy(
            overallDelayMinutes = 0,
            stops = listOf(
                TrainStop(
                    station = StationRef("S0", "Origin"),
                    scheduledDeparture = "20:00",
                    latitude = 41.1489,
                    longitude = -8.5856,
                ),
                TrainStop(
                    station = StationRef("S1", "Destination"),
                    scheduledArrival = "21:00",
                    latitude = 40.2033,
                    longitude = -8.4103,
                ),
            ),
        )
        val snapshot = resolver.resolve(
            ticket = ticket(date).copy(
                originStationCode = "S0",
                destinationStationCode = "S1",
                originName = "Origin",
                destinationName = "Destination",
            ),
            trip = twoStopTrip,
            now = date.atTime(20, 30).atZone(zone).toInstant(),
        )

        assertEquals(PassengerPhase.ON_BOARD, snapshot.phase)
        assertEquals(emptyList<Int>(), snapshot.progressMarkers)
        assertEquals(500, snapshot.progress)
    }

    @Test
    fun progressLineContainsEveryPassengerCallingPoint() {
        val date = LocalDate.of(2026, 7, 11)
        val zone = ZoneId.of("Europe/Lisbon")
        val stops = (0 until 12).map { index ->
            TrainStop(
                station = StationRef("S$index", "Station $index"),
                scheduledArrival = if (index == 0) null else "%02d:%02d".format(20 + (index * 5) / 60, (index * 5) % 60),
                scheduledDeparture = if (index == 11) null else "%02d:%02d".format(20 + (index * 5) / 60, (index * 5) % 60),
            )
        }
        val snapshot = resolver.resolve(
            ticket = ticket(date).copy(
                originStationCode = "S0",
                destinationStationCode = "S11",
                originName = "Station 0",
                destinationName = "Station 11",
            ),
            trip = trip(date).copy(stops = stops, overallDelayMinutes = 0),
            now = date.atTime(19, 30).atZone(zone).toInstant(),
        )

        assertEquals(10, snapshot.progressMarkers.size)
        assertEquals(
            listOf(91, 182, 273, 364, 455, 545, 636, 727, 818, 909),
            snapshot.progressMarkers,
        )
        assertEquals(0, snapshot.progress)
        assertTrue(snapshot.progressMarkers.zipWithNext().all { (left, right) -> left < right })
    }

    @Test
    fun progressMarkersReflectGeographicDistanceAndSyncProgressToStopPositions() {
        val date = LocalDate.of(2026, 7, 11)
        val zone = ZoneId.of("Europe/Lisbon")
        // Equal latitudes along meridian: 0.1 deg -> 0.3 deg -> 1.0 deg (10% and 30% of total distance).
        val stops = listOf(
            TrainStop(
                station = StationRef("G0", "Start"),
                scheduledDeparture = "20:00",
                latitude = 40.0,
                longitude = -8.5,
            ),
            TrainStop(
                station = StationRef("G1", "Near Start"),
                scheduledArrival = "20:20",
                scheduledDeparture = "20:20",
                latitude = 40.1,
                longitude = -8.5,
            ),
            TrainStop(
                station = StationRef("G2", "Third Way"),
                scheduledArrival = "20:40",
                scheduledDeparture = "20:40",
                latitude = 40.3,
                longitude = -8.5,
            ),
            TrainStop(
                station = StationRef("G3", "End"),
                scheduledArrival = "21:00",
                latitude = 41.0,
                longitude = -8.5,
            ),
        )
        val geoTrip = trip(date).copy(stops = stops, overallDelayMinutes = 0)
        val geoTicket = ticket(date).copy(
            originStationCode = "G0",
            destinationStationCode = "G3",
            originName = "Start",
            destinationName = "End",
        )

        val atStop1 = resolver.resolve(
            ticket = geoTicket,
            trip = geoTrip,
            now = date.atTime(20, 20).atZone(zone).toInstant(),
        )
        assertEquals(listOf(100, 300), atStop1.progressMarkers)
        assertEquals(100, atStop1.progress)

        val halfwaySecondLeg = resolver.resolve(
            ticket = geoTicket,
            trip = geoTrip,
            now = date.atTime(20, 30).atZone(zone).toInstant(),
        )
        assertEquals(200, halfwaySecondLeg.progress)

        val halfwayFinalLeg = resolver.resolve(
            ticket = geoTicket,
            trip = geoTrip,
            now = date.atTime(20, 50).atZone(zone).toInstant(),
        )
        assertEquals(650, halfwayFinalLeg.progress)
    }

    @Test
    fun progressMarkersStayStrictlyIncreasingWhenTimesAreClusteredWithoutCoordinates() {
        val date = LocalDate.of(2026, 7, 11)
        val zone = ZoneId.of("Europe/Lisbon")
        val times = listOf(
            "20:00", "20:10", "20:20", "20:30", "20:40", "20:41",
            "20:41", "20:41", "20:42", "20:42", "20:43", "21:00",
        )
        val stops = times.mapIndexed { index, time ->
            TrainStop(
                station = StationRef("C$index", "Clustered $index"),
                scheduledArrival = if (index == 0) null else time,
                scheduledDeparture = if (index == times.lastIndex) null else time,
            )
        }

        val snapshot = resolver.resolve(
            ticket = ticket(date).copy(
                originStationCode = "C0",
                destinationStationCode = "C11",
                originName = "Clustered 0",
                destinationName = "Clustered 11",
            ),
            trip = trip(date).copy(stops = stops, overallDelayMinutes = 0),
            now = date.atTime(19, 30).atZone(zone).toInstant(),
        )

        assertEquals(10, snapshot.progressMarkers.size)
        assertTrue(snapshot.progressMarkers.all { it in 1..999 })
        assertTrue(snapshot.progressMarkers.zipWithNext().all { (left, right) -> left < right })
        // First stop at +10 min of 60 min sits near 167, while the 20:40..20:43 cluster stays around 667..720.
        assertEquals(167, snapshot.progressMarkers[0])
        assertEquals(667, snapshot.progressMarkers[3])
    }

    @Test
    fun waitingAtIntermediateStation_tracksApproachingTrainLegWithDistanceAndProgress() {
        val date = LocalDate.of(2026, 7, 11)
        val zone = ZoneId.of("Europe/Lisbon")
        val stops = listOf(
            TrainStop(
                station = StationRef("T0", "Train Origin"),
                scheduledDeparture = "19:00",
                latitude = 41.0,
                longitude = -8.5,
            ),
            TrainStop(
                station = StationRef("T1", "Prior Stop"),
                scheduledArrival = "19:20",
                scheduledDeparture = "19:20",
                latitude = 40.75,
                longitude = -8.5,
            ),
            TrainStop(
                station = StationRef("T2", "Passenger Boarding"),
                scheduledArrival = "20:00",
                scheduledDeparture = "20:02",
                latitude = 40.0,
                longitude = -8.5,
            ),
            TrainStop(
                station = StationRef("T3", "Mid Ride"),
                scheduledArrival = "20:30",
                scheduledDeparture = "20:30",
                latitude = 39.5,
                longitude = -8.5,
            ),
            TrainStop(
                station = StationRef("T4", "Passenger Destination"),
                scheduledArrival = "21:00",
                latitude = 39.0,
                longitude = -8.5,
            ),
        )
        val multiLegTrip = trip(date).copy(stops = stops, overallDelayMinutes = 0)
        val intermediateTicket = ticket(date).copy(
            originStationCode = "T2",
            destinationStationCode = "T4",
            originName = "Passenger Boarding",
            destinationName = "Passenger Destination",
        )

        // While approaching boarding station (halfway in time between T1 and T2):
        val approaching = resolver.resolve(
            ticket = intermediateTicket,
            trip = multiLegTrip,
            now = date.atTime(19, 40).atZone(zone).toInstant(),
        )
        assertEquals(PassengerPhase.APPROACHING_ORIGIN, approaching.phase)
        // Approach leg T0 -> T1 -> T2 has T1 at 0.25 / 1.00 = 250.
        assertEquals(listOf(250), approaching.progressMarkers)
        // Halfway between T1 (250) and T2 (1000) -> 625.
        assertEquals(625, approaching.progress)

        // While dwelling at boarding station (arrived 20:00, departs 20:02):
        val dwellingAtOrigin = resolver.resolve(
            ticket = intermediateTicket,
            trip = multiLegTrip,
            now = date.atTime(20, 1).atZone(zone).toInstant(),
        )
        assertEquals(PassengerPhase.BOARDING_SOON, dwellingAtOrigin.phase)
        assertEquals(listOf(250), dwellingAtOrigin.progressMarkers)
        assertEquals(1000, dwellingAtOrigin.progress)

        // Once on board, tracker switches to passenger trip T2 -> T3 -> T4 (T3 at 500):
        val onBoard = resolver.resolve(
            ticket = intermediateTicket,
            trip = multiLegTrip,
            now = date.atTime(20, 30).atZone(zone).toInstant(),
        )
        assertEquals(PassengerPhase.ON_BOARD, onBoard.phase)
        assertEquals(listOf(500), onBoard.progressMarkers)
        assertEquals(500, onBoard.progress)
    }

    @Test
    fun waitingAtTrainFirstStation_showsUpcomingPassengerRouteAtZeroProgress() {
        val date = LocalDate.of(2026, 7, 11)
        val zone = ZoneId.of("Europe/Lisbon")
        val now = date.atTime(19, 50).atZone(zone).toInstant()
        val snapshot = resolver.resolve(ticket(date), trip(date), now)

        assertEquals(PassengerPhase.APPROACHING_ORIGIN, snapshot.phase)
        // Coimbra-B (20:05) -> Bencanta (20:13) -> Figueira da Foz (21:08): 8 / 63 = 127.
        assertEquals(listOf(127), snapshot.progressMarkers)
        assertEquals(0, snapshot.progress)
    }

    @Test(expected = TripResolutionException::class)
    fun reversedPassengerSegment_isRejected() {
        val date = LocalDate.of(2026, 7, 11)
        resolver.resolve(
            ticket(date).copy(originStationCode = "94-64113", destinationStationCode = "94-36004"),
            trip(date),
            Instant.now(),
        )
    }

    private fun ticket(date: LocalDate) = Ticket(
        id = "ticket",
        trainNumber = "16828",
        serviceDate = date.toString(),
        originStationCode = "94-36004",
        destinationStationCode = "94-64113",
        originName = "Coimbra-B",
        destinationName = "Figueira da Foz",
        carriage = "4",
        seat = "32A",
    )

    private fun trip(date: LocalDate) = TrainTrip(
        trainNumber = "16828",
        serviceDate = date.toString(),
        serviceName = "Urbano",
        status = "IN_TRANSIT",
        lastReportedStationCode = null,
        overallDelayMinutes = 3,
        stops = listOf(
            TrainStop(
                StationRef("94-36004", "Coimbra-B"),
                scheduledDeparture = "20:02",
                expectedDeparture = "20:05",
                platform = "7",
                delayMinutes = 3,
            ),
            TrainStop(
                StationRef("94-35170", "Bencanta"),
                scheduledArrival = "20:10",
                scheduledDeparture = "20:10",
                expectedArrival = "20:13",
                expectedDeparture = "20:13",
                delayMinutes = 3,
            ),
            TrainStop(
                StationRef("94-64113", "Figueira da Foz"),
                scheduledArrival = "21:05",
                expectedArrival = "21:08",
                platform = "2",
                delayMinutes = 3,
            ),
        ),
        fetchedAtEpochMillis = System.currentTimeMillis(),
    )
}
