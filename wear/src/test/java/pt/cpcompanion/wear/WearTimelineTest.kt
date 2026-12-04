package pt.cpcompanion.wear

import org.junit.Assert.assertEquals
import org.junit.Test
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearStop

class WearTimelineTest {
    private val journey = WearJourney(
        trainNumber = "133", serviceDate = "2026-12-04", phase = PassengerPhase.ON_BOARD,
        originName = "Aveiro", destinationName = "Porto", lastSuccessfulFetchEpochMillis = 0,
        passengerOriginIndex = 1, passengerDestinationIndex = 3,
        stops = listOf(WearStop("0", "Coimbra"), WearStop("1", "Aveiro"),
            WearStop("2", "Gaia"), WearStop("3", "Porto"), WearStop("4", "Braga")),
    )

    @Test fun passedStopsIncludeApproachBeforePassengerOrigin() {
        val trip = journey.copy(currentStopIndex = 1)
        assertEquals(listOf(StopPosition.PASSED, StopPosition.PASSED, StopPosition.NEXT,
            StopPosition.AHEAD, StopPosition.AHEAD), trip.stops.indices.map(trip::stopPosition))
    }

    @Test fun repeatedStationNamesUseRouteIndexRatherThanName() {
        val trip = journey.copy(currentStopIndex = 1, nextStopName = "Aveiro",
            stops = journey.stops.toMutableList().apply { set(2, WearStop("2", "Aveiro")) })
        assertEquals(StopPosition.PASSED, trip.stopPosition(1))
        assertEquals(StopPosition.NEXT, trip.stopPosition(2))
    }

    @Test fun skippedStopsAreNeverShownAsVisitedOrAsNext() {
        val stops = journey.stops.toMutableList().apply { set(2, get(2).copy(suppressed = true)) }
        val trip = journey.copy(currentStopIndex = 1, stops = stops)
        assertEquals(StopPosition.SUPPRESSED, trip.stopPosition(2))
        assertEquals(StopPosition.NEXT, trip.stopPosition(3))
        assertEquals(StopPosition.SUPPRESSED, trip.copy(currentStopIndex = 3).stopPosition(2))
    }

    @Test fun noProgressDoesNotInventPassedStops() {
        val trip = journey.copy(nextStopName = "Aveiro")
        assertEquals(StopPosition.AHEAD, trip.stopPosition(0))
        assertEquals(StopPosition.NEXT, trip.stopPosition(1))
        assertEquals(StopPosition.AHEAD, journey.stopPosition(1))
    }

    @Test fun passengerArrivalDoesNotMarkRemainderOfTrainRoutePassed() {
        val trip = journey.copy(currentStopIndex = 3, phase = PassengerPhase.ARRIVED)
        assertEquals(StopPosition.PASSED, trip.stopPosition(3))
        assertEquals(StopPosition.NEXT, trip.stopPosition(4))
    }
}
