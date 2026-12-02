package pt.cpcompanion.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import pt.cpcompanion.R
import pt.cpcompanion.model.FavoriteTrip
import pt.cpcompanion.model.StationRef
import pt.cpcompanion.model.TrainStop
import pt.cpcompanion.model.TrainTrip

class FavoriteTripUiTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val trip = TrainTrip(
        trainNumber = "123",
        serviceDate = "2026-07-12",
        serviceName = "Intercidades",
        stops = listOf(
            TrainStop(StationRef("A", "Lisboa Oriente")),
            TrainStop(StationRef("B", "Coimbra-B")),
            TrainStop(StationRef("C", "Aveiro")),
            TrainStop(StationRef("D", "Porto Campanhã")),
        ),
        fetchedAtEpochMillis = 0L,
    )
    private val favorite = FavoriteTrip(trip.trainNumber, trip.stops[1].station, trip.stops[2].station, serviceName = trip.serviceName)

    @Test
    fun favoriteDialogSavesOnlyAfterConfirmationAndHasNoSeatFields() {
        var saved: Pair<String, String>? = null
        compose.setContent {
            DialogHost {
                FavoriteTripDialog(trip, "B", "C", onDismiss = {}, onSave = { origin, destination -> saved = origin to destination })
            }
        }
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithText("Coimbra-B").assertExists()
        compose.onNodeWithText("Aveiro").assertExists()
        compose.onNodeWithText(context.getString(R.string.seat_optional)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.carriage_optional)).assertDoesNotExist()
        compose.onNodeWithTag("favorite-trip-save").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("B" to "C", saved) }
    }

    @Test
    fun cancellingFavoriteDoesNotSave() {
        var saved = false
        var dismissed = false
        compose.setContent {
            DialogHost {
                FavoriteTripDialog(trip, onDismiss = { dismissed = true }, onSave = { _, _ -> saved = true })
            }
        }
        compose.onNodeWithTag("favorite-trip-cancel").performClick()
        compose.runOnIdle { assertTrue(dismissed); assertFalse(saved) }
    }

    @Test
    fun missingOriginRequiresAnExplicitCorrectionInsteadOfSubstitutingStations() {
        var saved: Pair<String, String>? = null
        val changedRoute = trip.copy(serviceDate = "2026-07-13", stops = trip.stops.filterNot { it.station.code == "B" })
        compose.setContent {
            DialogHost {
                FavoriteTripDialog(changedRoute, "B", "C", editing = true, onDismiss = {}, onSave = { origin, destination ->
                    saved = origin to destination
                })
            }
        }
        compose.onNodeWithTag("favorite-trip-save").assertIsNotEnabled()
        compose.runOnIdle { assertNull(saved) }
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("trip-segment-origin")))
            .performTextReplacement("Lisboa")
        compose.onNodeWithText("Lisboa Oriente").performClick()
        compose.onNodeWithTag("favorite-trip-save").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("A" to "C", saved) }
    }

    @Test
    fun reversedFavoriteCannotBeSaved() {
        compose.setContent {
            DialogHost { FavoriteTripDialog(trip, "C", "B", onDismiss = {}, onSave = { _, _ -> error("Invalid segment saved") }) }
        }
        compose.onNodeWithTag("favorite-trip-save").assertIsNotEnabled()
    }

    @Test
    fun editingOriginRequiresChoosingALaterDestinationExplicitly() {
        var saved: Pair<String, String>? = null
        compose.setContent {
            DialogHost {
                FavoriteTripDialog(trip, "B", "C", editing = true, onDismiss = {}, onSave = { origin, destination ->
                    saved = origin to destination
                })
            }
        }
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("trip-segment-origin")))
            .performTextReplacement("Ave")
        compose.onNodeWithText("Aveiro").performClick()
        compose.onNodeWithTag("favorite-trip-save").assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("trip-segment-destination")))
            .performTextReplacement("Porto")
        compose.onNodeWithText("Porto Campanhã").performClick()
        compose.onNodeWithTag("favorite-trip-save").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("C" to "D", saved) }
    }

    @Test
    fun changingDateRevalidatesTheFavoriteAgainstTheNewTimetable() {
        var currentTrip by mutableStateOf(trip)
        compose.setContent {
            DialogHost { FavoriteTripDialog(currentTrip, "B", "C", onDismiss = {}, onSave = { _, _ -> }) }
        }
        compose.onNodeWithTag("favorite-trip-save").assertIsEnabled()
        compose.runOnIdle { currentTrip = trip.copy(serviceDate = "2026-07-13", stops = trip.stops.reversed()) }
        compose.onNodeWithTag("favorite-trip-save").assertIsNotEnabled()
    }

    @Test
    fun passengerDialogPrefillsTheFavoriteAndWaitsForExplicitSave() {
        var saved: List<String>? = null
        compose.setContent {
            DialogHost {
                CreateTrackingTicketDialog(trip, favorite.origin.code, favorite.destination.code, onDismiss = {}, onCreate = { o, d, c, s ->
                    saved = listOf(o, d, c, s)
                })
            }
        }
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithText("Coimbra-B").assertTextContains("Coimbra-B")
        compose.onNodeWithText("Aveiro").assertTextContains("Aveiro")
        compose.onNodeWithTag("passenger-segment-save").performClick()
        compose.runOnIdle { assertEquals(listOf("B", "C", "", ""), saved) }
    }

    @Test
    fun invalidFavoriteDisablesPassengerSegmentAction() {
        compose.setContent {
            MaterialTheme {
                TripHero(trip, null, false, {}, canSaveSegment = false, createTracking = { error("Invalid segment opened") }, trackExisting = null, favoriteTrip = {})
            }
        }
        compose.onNodeWithText(context.getString(R.string.save_passenger_segment)).assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.favorite_trip_action)).assertIsEnabled()
    }

    @Test
    fun favoriteCardUsesSavedMetadataWithoutACatalogAndRemoveDoesNotOpenIt() {
        var opened = false
        var removed = false
        compose.setContent { MaterialTheme { FavoriteTripResult(favorite, onClick = { opened = true }, onRemove = { removed = true }) } }
        val route = context.getString(R.string.route_between, favorite.origin.name, favorite.destination.name)
        compose.onNodeWithText(route).assertExists()
        compose.onNodeWithContentDescription(
            context.getString(R.string.remove_favorite_trip_description, favorite.trainNumber, favorite.origin.name, favorite.destination.name),
        ).performClick()
        compose.runOnIdle { assertTrue(removed); assertFalse(opened) }
        compose.onNodeWithText(route).performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun DialogHost(content: @Composable () -> Unit) {
        MaterialTheme {
            InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }, content = content)
        }
    }
}
