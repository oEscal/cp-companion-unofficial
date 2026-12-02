package pt.cpcompanion.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import pt.cpcompanion.model.Station

@RunWith(AndroidJUnit4::class)
class NavigationStateTest {
    @Test
    fun stationRouteRoundTripsThroughSavedStateEncoding() {
        val screen = AppScreen.StationScreen(
            Station(code = "94-10000", name = "Lisboa Oriente", timeZoneId = "Europe/Lisbon"),
        )
        assertEquals(screen, MainViewModel.decodeScreen(MainViewModel.encodeScreen(screen)))
    }

    @Test
    fun tripRouteRoundTripsThroughSavedStateEncoding() {
        val screen = AppScreen.TripScreen("123", "2026-07-12", "ticket|with delimiter")
        assertEquals(screen, MainViewModel.decodeScreen(MainViewModel.encodeScreen(screen)))
    }

    @Test
    fun favoriteTripRoutePreservesSegmentWhenRestoredOrChangingDate() {
        val screen = AppScreen.TripScreen("123", "2026-07-12", favoriteTripKey = "train|origin|destination%")
        assertEquals(screen, MainViewModel.decodeScreen(MainViewModel.encodeScreen(screen)))
        val anotherDate = screen.copy(date = "2026-07-13", ticketId = null)
        assertEquals(screen.favoriteTripKey, anotherDate.favoriteTripKey)
        assertEquals(anotherDate, MainViewModel.decodeScreen(MainViewModel.encodeScreen(anotherDate)))
    }

    @Test
    fun routesSavedBeforeTripFavoritesStillDecode() {
        assertEquals(AppScreen.TripScreen("123", "2026-07-12", "ticket"), MainViewModel.decodeScreen("trip|123|2026-07-12|ticket"))
        assertEquals(AppScreen.TripScreen("123", "2026-07-12"), MainViewModel.decodeScreen("trip|123|2026-07-12"))
    }
}
