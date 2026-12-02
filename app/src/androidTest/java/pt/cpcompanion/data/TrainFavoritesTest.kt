package pt.cpcompanion.data

import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.TrainTrackerApplication

class TrainFavoritesTest {
    @Test
    fun starringAndUnstarringPersistWithoutChangingStationFavorites() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TrainTrackerApplication>()
        val stores = app.container.stores
        stores.awaitReady()
        val preferences = AppPreferences(app)
        val train = UUID.randomUUID().toString()
        val stations = stores.favoriteStationCodes.value
        suspend fun awaitPersisted(starred: Boolean) = withTimeout(5_000L) {
            while ((train in preferences.readString("favorite_train_numbers").orEmpty().split(',')) != starred) {
                delay(10L)
            }
        }
        try {
            stores.toggleFavoriteTrain(train)
            assertTrue(train in stores.favoriteTrainNumbers.value)
            awaitPersisted(true)
            val reloaded = AppStores(app)
            reloaded.awaitReady()
            assertTrue(train in reloaded.favoriteTrainNumbers.value)
            assertEquals(stations, reloaded.favoriteStationCodes.value)

            stores.toggleFavoriteTrain(train)
            assertFalse(train in stores.favoriteTrainNumbers.value)
            awaitPersisted(false)
            val reloadedAgain = AppStores(app)
            reloadedAgain.awaitReady()
            assertFalse(train in reloadedAgain.favoriteTrainNumbers.value)
            assertEquals(stations, reloadedAgain.favoriteStationCodes.value)
        } finally {
            if (train in stores.favoriteTrainNumbers.value) stores.toggleFavoriteTrain(train)
            awaitPersisted(false)
        }
    }
}
