package pt.cpcompanion.data

import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.TrainTrackerApplication
import pt.cpcompanion.model.FavoriteTrip
import pt.cpcompanion.model.StationRef

class TripFavoritesTest {
    @Test
    fun segmentsDeduplicateEditAndPersistWithoutChangingOtherFavoritesOrTracking() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TrainTrackerApplication>()
        val stores = app.container.stores
        stores.awaitReady()
        val preferences = AppPreferences(app)
        val train = UUID.randomUUID().toString()
        val first = FavoriteTrip(train, StationRef("A", "Origin"), StationRef("B", "Destination"), serviceName = "Regional")
        val second = first.copy(destination = StationRef("C", "Another destination"))
        val edited = first.copy(origin = StationRef("X", "New origin"))
        val stations = stores.favoriteStationCodes.value
        val trainStars = stores.favoriteTrainNumbers.value
        val tickets = stores.tickets.value
        val activeTickets = stores.activeTicketIds.value
        val tracking = stores.tracking.value
        suspend fun awaitPersisted(expected: Set<FavoriteTrip>) = withTimeout(5_000L) {
            while (true) {
                val persisted = preferences.readString("favorite_trips_v1")?.let {
                    Json.decodeFromString<List<FavoriteTrip>>(it)
                }.orEmpty().filter { it.trainNumber == train }.toSet()
                if (persisted == expected) break
                delay(10L)
            }
        }
        try {
            stores.saveFavoriteTrip(first)
            stores.saveFavoriteTrip(first.copy(serviceName = "Updated label"))
            stores.saveFavoriteTrip(second)
            assertEquals(2, stores.favoriteTrips.value.count { it.trainNumber == train })
            assertEquals("Updated label", stores.favoriteTrips.value.single { it.key == first.key }.serviceName)

            stores.saveFavoriteTrip(edited, previousKey = first.key)
            assertFalse(stores.favoriteTrips.value.any { it.key == first.key })
            awaitPersisted(setOf(second, edited))
            val reloaded = AppStores(app)
            reloaded.awaitReady()
            assertEquals(setOf(second, edited), reloaded.favoriteTrips.value.filter { it.trainNumber == train }.toSet())
            assertEquals(stations, reloaded.favoriteStationCodes.value)
            assertEquals(trainStars, reloaded.favoriteTrainNumbers.value)
            assertEquals(tickets, stores.tickets.value)
            assertEquals(activeTickets, stores.activeTicketIds.value)
            assertEquals(tracking, stores.tracking.value)

            // Editing onto an existing segment merges the duplicate instead of creating a third card.
            stores.saveFavoriteTrip(second, previousKey = edited.key)
            assertEquals(listOf(second), stores.favoriteTrips.value.filter { it.trainNumber == train })
            stores.removeFavoriteTrip(second.key)
            awaitPersisted(emptySet())
            val reloadedAgain = AppStores(app)
            reloadedAgain.awaitReady()
            assertTrue(reloadedAgain.favoriteTrips.value.none { it.trainNumber == train })
        } finally {
            stores.favoriteTrips.value.filter { it.trainNumber == train }.forEach { stores.removeFavoriteTrip(it.key) }
            awaitPersisted(emptySet())
        }
    }
}
