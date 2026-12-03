package pt.cpcompanion.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingNotificationProgressTest {
    @Test
    fun twoStopTrip_producesNoIntermediatePoints() {
        assertEquals(
            emptyList<Int>(),
            TrackingNotificationFactory.selectProgressPointPositions(
                markers = emptyList(),
                progressMax = 1000,
            ),
        )
    }

    @Test
    fun upToFourIntermediateStops_preservesAllExactPositionsInsideBounds() {
        val markers = listOf(120, 350, 680, 910)
        assertEquals(
            markers,
            TrackingNotificationFactory.selectProgressPointPositions(
                markers = markers,
                progressMax = 1000,
            ),
        )
    }

    @Test
    fun moreThanFourIntermediateStops_samplesFourAcrossFullLineInsteadOfStoppingInMiddle() {
        val sixStops = listOf(143, 286, 429, 571, 714, 857)
        val selected = TrackingNotificationFactory.selectProgressPointPositions(
            markers = sixStops,
            progressMax = 1000,
        )

        assertEquals(4, selected.size)
        assertEquals(listOf(143, 429, 571, 857), selected)
        assertTrue(selected.last() > 800)
    }

    @Test
    fun tenIntermediateStops_samplesSymmetricallyAcrossEntireRoute() {
        val tenStops = listOf(91, 182, 273, 364, 455, 545, 636, 727, 818, 909)
        val selected = TrackingNotificationFactory.selectProgressPointPositions(
            markers = tenStops,
            progressMax = 1000,
        )

        assertEquals(listOf(91, 364, 636, 909), selected)
    }

    @Test
    fun clusteredEarlyStopsAndDistantLaterStops_preservesFullSpatialSpan() {
        val stops = listOf(20, 40, 60, 80, 100, 120, 140, 450, 720, 910)
        val selected = TrackingNotificationFactory.selectProgressPointPositions(
            markers = stops,
            progressMax = 1000,
        )

        assertEquals(4, selected.size)
        assertEquals(listOf(20, 450, 720, 910), selected)
    }

    @Test
    fun outOfRangeOrDuplicateMarkers_stayStrictlyInsideOpenRange() {
        val selected = TrackingNotificationFactory.selectProgressPointPositions(
            markers = listOf(0, 500, 500, 1000),
            progressMax = 1000,
        )

        assertEquals(4, selected.size)
        assertTrue(selected.all { it in 1..999 })
        assertTrue(selected.zipWithNext().all { (left, right) -> left < right })
    }
}
