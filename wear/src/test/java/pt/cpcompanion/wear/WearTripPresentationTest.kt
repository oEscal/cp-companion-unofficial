package pt.cpcompanion.wear

import org.junit.Assert.*
import org.junit.Test
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WearJourney

class WearTripPresentationTest {
    private val now = 1_000_000L
    private val journey = WearJourney(
        trainNumber = "133", serviceDate = "2026-12-04", phase = PassengerPhase.BOARDING_SOON,
        originName = "Aveiro", destinationName = "Porto", carriage = "24", seat = "107A",
        expectedEventEpochMillis = now + 90_000, expectedOriginEpochMillis = now + 390_000,
        expectedDestinationEpochMillis = now + 3_900_000, lastSuccessfulFetchEpochMillis = now,
    )

    @Test fun headingsUseServiceAcronymsInsteadOfFullNames() {
        for ((label, acronym) in listOf(
            "Intercidades" to "IC", "  inter cidades  " to "IC", "IC" to "IC",
            "Alfa Pendular" to "AP", "Alfa" to "AP", "AP" to "AP",
            "Inter-Regional" to "IR", "Inter Regional" to "IR", "IR" to "IR",
            "Regional" to "R", "R" to "R", "Comboios Urbanos do Porto" to "U", "Urbano" to "U",
            "Internacional" to "IN", "Celta" to "IN", "INT" to "IN",
        )) {
            assertEquals(label, "$acronym 620", journey.copy(trainNumber = "620", serviceLabel = label).trainHeadingText())
        }
    }

    @Test fun missingOrUnrecognizedServiceDoesNotInventAnAcronym() {
        for (label in listOf(null, "", "  ")) {
            assertEquals("133", journey.copy(serviceLabel = label).trainHeadingText())
        }
        assertEquals("Special 133", journey.copy(serviceLabel = " Special ").trainHeadingText())
    }

    @Test fun boardingCountsDownToTrainArrivalNotDepartureAfterDwell() {
        assertEquals(now + 90_000, journey.arrivalTarget())
        assertEquals("1:30", countdownText(countdownSeconds(journey.arrivalTarget()!!, now)))
        assertEquals(0, countdownSeconds(journey.arrivalTarget()!!, now + 100_000).toInt())
    }

    @Test fun onBoardHeaderKeepsSeatsForEntireTripAndCountsDownToDestination() {
        val trip = journey.copy(phase = PassengerPhase.ON_BOARD)
        val later = now + 1_000_000
        assertFalse(trip.showsSeat(later)) // The notification chip still matches the phone's window.
        assertTrue(trip.hasSeatHeader(later))
        assertEquals(now + 3_900_000, trip.arrivalTarget())
        assertEquals("48:20", countdownText(countdownSeconds(trip.arrivalTarget()!!, later)))
        assertTrue(trip.copy(phase = PassengerPhase.APPROACHING_DESTINATION).hasSeatHeader(later))
    }

    @Test fun changedDelaysAndMissingExpectedTimesUseCorrectArrivalTarget() {
        val delayed = journey.copy(expectedEventEpochMillis = now + 180_000)
        assertEquals("3:00", countdownText(countdownSeconds(delayed.arrivalTarget()!!, now)))
        assertEquals(now + 60_000, journey.copy(expectedEventEpochMillis = null,
            scheduledEventEpochMillis = now + 60_000).arrivalTarget())
        assertEquals(now + 3_600_000, journey.copy(phase = PassengerPhase.ON_BOARD,
            expectedDestinationEpochMillis = null, scheduledDestinationEpochMillis = now + 3_600_000).arrivalTarget())
    }

    @Test fun countdownDoesNotInventMissingTimeOrContinueAfterEnd() {
        assertNull(journey.copy(expectedEventEpochMillis = null).arrivalTarget())
        for (phase in listOf(PassengerPhase.ARRIVED, PassengerPhase.CANCELLED, PassengerPhase.STOPPED)) {
            assertNull(journey.copy(phase = phase).arrivalTarget())
            assertFalse(journey.copy(phase = phase).hasSeatHeader(now))
        }
        assertEquals("1:05:00", countdownText(3_900))
        assertEquals(1, countdownSeconds(now + 1, now).toInt())
    }

    @Test fun carriageChipAlwaysHasPrefixAndRetainsIndividualKnownValues() {
        assertEquals("C24·107A", journey.seatChipText())
        assertEquals("107A", journey.copy(carriage = null).seatChipText())
        assertEquals("C24", journey.copy(seat = null).seatChipText())
        assertEquals("", journey.copy(carriage = " ", seat = "").seatChipText())
    }
}
