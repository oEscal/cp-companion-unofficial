package pt.cpcompanion.domain

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.model.StationBoardEntry

class StationBoardFiltersTest {
    private val zone = ZoneId.of("Europe/Lisbon")
    private val date = LocalDate.of(2026, 12, 2)

    @Test
    fun multipleSelectedTypesMatchEitherServiceButRejectOthers() {
        val types = setOf(TrainType.REGIONAL, TrainType.INTERCIDADES)
        assertTrue(matches(entry("12:00", "R"), types = types))
        assertTrue(matches(entry("12:00", "IC"), types = types))
        assertFalse(matches(entry("12:00", "AP"), types = types))
    }

    @Test
    fun clearingTypesIncludesAllServicesIncludingUnknownOnes() {
        assertTrue(matches(entry("12:00", "AP")))
        assertTrue(matches(entry("12:00", "unknown")))
        assertTrue(matches(entry("12:00", "unknown"), types = setOf(TrainType.OTHER)))
    }

    @Test
    fun timeRangeIncludesBothBoundaryMinutes() {
        assertFalse(matches(entry("09:59"), from = 600, until = 720))
        assertTrue(matches(entry("10:00"), from = 600, until = 720))
        assertTrue(matches(entry("12:00"), from = 600, until = 720))
        assertFalse(matches(entry("12:01"), from = 600, until = 720))
    }

    @Test
    fun rangeCanHaveJustOneBoundary() {
        assertTrue(matches(entry("23:00"), from = 600))
        assertFalse(matches(entry("09:00"), from = 600))
        assertTrue(matches(entry("01:00"), until = 120))
        assertFalse(matches(entry("03:00"), until = 120))
    }

    @Test
    fun overnightRangeIncludesLateAndEarlyServices() {
        assertTrue(matches(entry("23:30"), from = 1380, until = 60))
        assertTrue(matches(entry("00:30"), from = 1380, until = 60))
        assertTrue(matches(entry("01:00"), from = 1380, until = 60))
        assertFalse(matches(entry("12:00"), from = 1380, until = 60))
    }

    @Test
    fun delayCanMoveServiceIntoOrOutOfRange() {
        assertTrue(matches(entry("09:45").copy(delayMinutes = 30), from = 600, until = 660))
        assertFalse(matches(entry("10:50").copy(delayMinutes = 20), from = 600, until = 660))
        assertTrue(matches(entry("09:00").copy(expectedDeparture = "10:15"), from = 600, until = 660))
    }

    @Test
    fun arrivalAndDepartureRangesUseTheirOwnExpectedTime() {
        val entry = entry("10:30").copy(scheduledArrival = "10:00", expectedArrival = "10:15")
        assertTrue(matches(entry, from = 610, until = 620, departures = false))
        assertFalse(matches(entry, from = 610, until = 620, departures = true))
    }

    @Test
    fun servicesWithoutTimesOnlyMatchWhenNoTimeFilterIsApplied() {
        val entry = entry(null)
        assertTrue(matches(entry))
        assertFalse(matches(entry, from = 600, until = 660))
    }

    @Test
    fun typeAndTimeFiltersAreCombined() {
        val entry = entry("10:30", "R")
        assertTrue(matches(entry, setOf(TrainType.REGIONAL), 600, 660))
        assertFalse(matches(entry, setOf(TrainType.INTERCIDADES), 600, 660))
        assertFalse(matches(entry, setOf(TrainType.REGIONAL), 700, 800))
    }

    @Test
    fun selectingPastHoursDoesNotBypassTheExistingHistoryOptIn() {
        val entry = entry("10:30")
        val now = date.atTime(18, 0).atZone(zone)
        assertTrue(matches(entry, from = 600, until = 660))
        assertFalse(entry.isVisibleOnBoard(date, departures = true, showPast = false, now = now))
        assertTrue(entry.isVisibleOnBoard(date, departures = true, showPast = true, now = now))
    }

    private fun entry(departure: String?, code: String = "R") = StationBoardEntry(
        trainNumber = "123", serviceDate = date.toString(), serviceCode = code, scheduledDeparture = departure,
    )

    private fun matches(
        entry: StationBoardEntry, types: Set<TrainType> = emptySet(),
        from: Int? = null, until: Int? = null, departures: Boolean = true,
    ): Boolean = entry.matchesBoardFilters(types, from, until, departures, zone)
}
