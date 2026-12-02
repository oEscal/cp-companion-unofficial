package pt.cpcompanion.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteTripTest {
    private val favorite = FavoriteTrip(
        trainNumber = "123",
        origin = StationRef("B", "Coimbra-B"),
        destination = StationRef("C", "Aveiro"),
        serviceCode = "IC",
        serviceName = "Intercidades",
    )

    @Test
    fun identityUsesTrainAndOrderedStationCodesInsteadOfDisplayMetadata() {
        assertEquals(favorite.key, favorite.copy(origin = favorite.origin.copy(name = "Renamed"), serviceName = "New label").key)
        assertNotEquals(favorite.key, favorite.copy(trainNumber = "124").key)
        assertNotEquals(favorite.key, favorite.copy(destination = StationRef("D", "Porto")).key)
        assertNotEquals(favorite.key, favorite.copy(origin = favorite.destination, destination = favorite.origin).key)
        assertNotEquals(
            favorite.copy(trainNumber = "a|b", origin = StationRef("c", "C")).key,
            favorite.copy(trainNumber = "a", origin = StationRef("b|c", "C")).key,
        )
    }

    @Test
    fun serializedFavoritesHaveNoTicketOrDateStateAndRetainOfflineDisplayMetadata() {
        val encoded = Json.encodeToString(favorite)
        val restored = Json.decodeFromString<FavoriteTrip>(encoded)

        assertEquals(favorite, restored)
        assertEquals(favorite.key, restored.key)
        assertTrue(restored.searchText.contains("coimbra-b"))
        assertTrue(restored.searchText.contains("aveiro"))
        assertTrue(restored.searchText.contains("123"))
        assertFalse(encoded.contains("serviceDate"))
        assertFalse(encoded.contains("ticket"))
        assertFalse(encoded.contains("seat"))
        assertFalse(encoded.contains("carriage"))
    }

    @Test
    fun segmentIsResolvedAgainOnEveryServiceDate() {
        assertEquals(1..2, favorite.segmentIn(trip("2026-07-12", "A", "B", "C", "D")))
        assertEquals(0..2, favorite.segmentIn(trip("2026-07-13", "B", "X", "C")))
        assertNull(favorite.segmentIn(trip("2026-07-14", "A", "C", "D")))
        assertNull(favorite.segmentIn(trip("2026-07-15", "C", "B")))
        assertNull(favorite.segmentIn(trip("2026-07-16", "B", "C").copy(trainNumber = "456")))
    }

    @Test
    fun segmentValidationRejectsMissingIdenticalAndReversedEndpoints() {
        val trip = trip("2026-07-12", "A", "B", "C", "D")
        assertEquals(0..3, trip.segmentIndices("A", "D"))
        assertNull(trip.segmentIndices(null, "D"))
        assertNull(trip.segmentIndices("A", null))
        assertNull(trip.segmentIndices("A", "missing"))
        assertNull(trip.segmentIndices("C", "C"))
        assertNull(trip.segmentIndices("C", "B"))
        val malformed = trip.copy(stops = listOf(TrainStop(StationRef("", "Missing code"))) + trip.stops)
        assertNull(malformed.segmentIndices("", "D"))
    }

    private fun trip(date: String, vararg stationCodes: String) = TrainTrip(
        trainNumber = favorite.trainNumber,
        serviceDate = date,
        stops = stationCodes.map { TrainStop(StationRef(it, it)) },
        fetchedAtEpochMillis = 0L,
    )
}
