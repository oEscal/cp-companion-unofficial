package pt.cpcompanion.wear

import android.content.Context
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.SdkSuppress
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearStop
import pt.cpcompanion.wear.shared.WatchEntry
import pt.cpcompanion.wear.shared.WearUpdate
import pt.cpcompanion.wear.shared.WearLifecycle

class WearInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun keepTestScreenAwake() {
        compose.activityRule.scenario.onActivity {
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            it.setTurnScreenOn(true)
        }
    }

    @Test @SdkSuppress(maxSdkVersion = 36)
    fun unsupportedPromotionSettingsAreNotShownOnOlderWear() {
        compose.setContent {
            WearApp(entries = emptyMap(), loaded = true, selectedTicketId = null,
                notificationsEnabled = true, promotionEnabled = false, synchronizing = false,
                onSelect = {}, onEnableNotifications = {}, onPromotionSettings = {},
                onSync = {}, onShowNotification = {})
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithText(context.getString(R.string.promotion_disabled)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.live_update_settings)).assertDoesNotExist()
    }

    @Test fun pullAtTopRefreshesOnceAndBusyPullDoesNotRepeat() {
        var refreshes = 0
        var refreshing by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                PullToRefresh(refreshing = refreshing, onRefresh = { refreshes++; refreshing = true }) {
                    TransformingLazyColumn(state = rememberTransformingLazyColumnState(), modifier = Modifier.fillMaxSize()) {
                        items(30) { Text("Station $it") }
                    }
                }
            }
        }
        pullDown()
        compose.runOnIdle { assertEquals(1, refreshes) }
        pullDown()
        compose.runOnIdle { assertEquals(1, refreshes) }
    }

    @Test fun scrollingDownTheStationListDoesNotRefresh() {
        var refreshes = 0
        compose.setContent {
            MaterialTheme {
                PullToRefresh(refreshing = false, onRefresh = { refreshes++ }) {
                    TransformingLazyColumn(state = rememberTransformingLazyColumnState(), modifier = Modifier.fillMaxSize()) {
                        items(60) { Text("Station $it") }
                    }
                }
            }
        }
        compose.onNodeWithTag("refresh-container").performTouchInput {
            swipe(Offset(center.x, height * .8f), Offset(center.x, height * .25f), 600)
        }
        compose.runOnIdle { assertEquals(0, refreshes) }
        compose.onNodeWithTag("refresh-container").performTouchInput {
            swipe(Offset(center.x, height * .4f), Offset(center.x, height * .5f), 600)
        }
        compose.runOnIdle { assertEquals(0, refreshes) }
    }

    @Test fun shortPullDoesNotRefresh() {
        var refreshes = 0
        compose.setContent {
            MaterialTheme {
                PullToRefresh(refreshing = false, onRefresh = { refreshes++ }) {
                    TransformingLazyColumn(state = rememberTransformingLazyColumnState(), modifier = Modifier.fillMaxSize()) {
                        item { Text("Journey") }
                    }
                }
            }
        }
        compose.onNodeWithTag("refresh-container").performTouchInput {
            swipe(Offset(center.x, height * .4f), Offset(center.x, height * .5f), 600)
        }
        compose.runOnIdle { assertEquals(0, refreshes) }
    }

    @Test fun visualPassedMarkerAlsoHasAccessibleStatus() {
        val trip = WearJourney(
            trainNumber = "133", serviceDate = "2026-12-04", phase = PassengerPhase.ON_BOARD,
            originName = "Aveiro", destinationName = "Porto", currentStopIndex = 0,
            lastSuccessfulFetchEpochMillis = System.currentTimeMillis(),
            stops = listOf(WearStop("1", "Aveiro"), WearStop("2", "Porto")),
        )
        compose.setContent { MaterialTheme { StationRow(trip, 0) } }
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithTag("station-0").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, context.getString(R.string.passed_stop)))
    }

    @Test fun boardingValuesLeadTheTripScreenAndSystemSwipeReturnsHome() {
        val id = "00000000-0000-0000-0000-000000000001"
        var selected by mutableStateOf<String?>(id)
        val trip = sampleJourney().copy(phase = PassengerPhase.BOARDING_SOON)
        val entry = WatchEntry(WearUpdate(ticketId = id, sessionId = "ui-fixture",
            revision = 1, lifecycle = WearLifecycle.ACTIVE, journey = trip))
        compose.setContent {
            WearApp(entries = mapOf(id to entry), loaded = true, selectedTicketId = selected,
                notificationsEnabled = true, promotionEnabled = true, synchronizing = false,
                onSelect = { selected = it }, onEnableNotifications = {}, onPromotionSettings = {},
                onSync = {}, onShowNotification = {})
        }
        compose.onNodeWithTag("boarding-carriage").assertTextEquals("24").assertIsDisplayed()
        compose.onNodeWithTag("boarding-seat").assertTextEquals("107A").assertIsDisplayed()
        compose.onNodeWithTag("arrival-countdown").assertIsDisplayed()
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithText(context.getString(R.string.train_countdown)).assertIsDisplayed()
        screenshot("boarding")
        val width = context.resources.displayMetrics.widthPixels
        val middle = context.resources.displayMetrics.heightPixels / 2
        // Go through the OS gesture recognizer, not Compose's synthetic touch injection.
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("input swipe 2 $middle ${width - 10} $middle 500").close()
        compose.waitUntil(5_000) { selected == null }
        compose.mainClock.advanceTimeBy(300)
        screenshot("journeys")
    }

    @Test fun postBoardingTripKeepsSeatsAndDestinationCountdownAtTop() {
        val id = "00000000-0000-0000-0000-000000000001"
        val trip = sampleJourney().copy(expectedOriginEpochMillis = System.currentTimeMillis() - 1_200_000)
        val entry = WatchEntry(WearUpdate(ticketId = id, sessionId = "ui-fixture",
            revision = 1, lifecycle = WearLifecycle.ACTIVE, journey = trip))
        compose.setContent {
            WearApp(entries = mapOf(id to entry), loaded = true, selectedTicketId = id,
                notificationsEnabled = true, promotionEnabled = true, synchronizing = false,
                onSelect = {}, onEnableNotifications = {}, onPromotionSettings = {},
                onSync = {}, onShowNotification = {})
        }
        compose.onNodeWithTag("boarding-carriage").assertTextEquals("24").assertIsDisplayed()
        compose.onNodeWithTag("boarding-seat").assertTextEquals("107A").assertIsDisplayed()
        compose.onNodeWithTag("arrival-countdown").assertIsDisplayed()
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithText(context.getString(R.string.destination_countdown)).assertIsDisplayed()
        screenshot("onboard")
    }

    @Test fun countdownUsesArrivalDuringDwellAndSwitchesToDestination() {
        val now = 1_000_000L
        var trip by mutableStateOf(sampleJourney().copy(phase = PassengerPhase.BOARDING_SOON,
            expectedEventEpochMillis = now + 90_000, expectedOriginEpochMillis = now + 390_000,
            expectedDestinationEpochMillis = now + 1_200_000, lastSuccessfulFetchEpochMillis = now))
        compose.setContent { MaterialTheme { TripHeader(trip, now) } }
        compose.onNodeWithTag("arrival-countdown").assertTextEquals("1:30")
        compose.runOnIdle { trip = trip.copy(phase = PassengerPhase.ON_BOARD) }
        compose.onNodeWithTag("arrival-countdown").assertTextEquals("20:00")
    }

    @Test fun staleHeaderDoesNotPresentAFrozenCountdownAsLive() {
        val now = Instant.parse("2026-12-04T10:00:00Z").toEpochMilli()
        val trip = sampleJourney().copy(phase = PassengerPhase.BOARDING_SOON,
            expectedEventEpochMillis = now + 120_000,
            lastSuccessfulFetchEpochMillis = now - 120_000)
        compose.setContent { MaterialTheme { TripHeader(trip, now) } }
        compose.onNodeWithTag("arrival-countdown").assertTextEquals("10:02")
    }

    @Test fun tappingTheSameTripAgainRestoresTheHeaderAfterScrolling() {
        val id = "00000000-0000-0000-0000-000000000001"
        var request by mutableStateOf(0L)
        val entry = WatchEntry(WearUpdate(ticketId = id, sessionId = "ui-fixture",
            revision = 1, lifecycle = WearLifecycle.ACTIVE, journey = sampleJourney()))
        compose.setContent {
            WearApp(entries = mapOf(id to entry), loaded = true, selectedTicketId = id,
                notificationsEnabled = true, promotionEnabled = true, synchronizing = false,
                onSelect = {}, onEnableNotifications = {}, onPromotionSettings = {},
                onSync = {}, onShowNotification = {}, tripOpenRequest = request)
        }
        compose.onNodeWithTag("arrival-countdown").assertIsDisplayed()
        compose.onNodeWithTag("refresh-container").performTouchInput {
            swipe(Offset(center.x, height * .8f), Offset(center.x, height * .2f), 600)
        }
        compose.onNodeWithTag("arrival-countdown").assertIsNotDisplayed()
        compose.runOnIdle { request += 1 }
        compose.onNodeWithTag("arrival-countdown").assertIsDisplayed()
    }

    @Test fun platformsAreOnlyShownForPassengerEndpoints() {
        val trip = sampleJourney().copy(stops = listOf(
            WearStop("1", "Aveiro", platform = "A"),
            WearStop("2", "Espinho", platform = "B"),
            WearStop("3", "Gaia", platform = "C"),
            WearStop("4", "Porto Campanhã", platform = "D")))
        var index by mutableStateOf(0)
        compose.setContent { MaterialTheme { StationRow(trip, index) } }
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithText(context.getString(R.string.platform_value, "A")).assertIsDisplayed()
        compose.runOnIdle { index = 1 }
        compose.onNodeWithText(context.getString(R.string.platform_value, "B")).assertDoesNotExist()
        compose.runOnIdle { index = 3 }
        compose.onNodeWithText(context.getString(R.string.platform_value, "D")).assertIsDisplayed()
    }

    @Test fun connectedTimelineShowsPassedNextAndSkippedStops() {
        val trip = sampleJourney()
        compose.setContent {
            MaterialTheme {
                TransformingLazyColumn(state = rememberTransformingLazyColumnState(),
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                    contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.Top) {
                    items(trip.stops.size) { StationRow(trip, it) }
                }
            }
        }
        compose.onNodeWithTag("station-0").assertIsDisplayed()
        screenshot("timeline")
    }

    private fun sampleJourney() = WearJourney(
        trainNumber = "133", serviceLabel = "IC", serviceDate = "2026-12-04",
        phase = PassengerPhase.ON_BOARD, originName = "Aveiro", destinationName = "Porto Campanhã",
        carriage = "24", seat = "107A", platform = "2", delayMinutes = 5,
        currentStopIndex = 0, passengerOriginIndex = 0, passengerDestinationIndex = 3,
        progress = 450, lastSuccessfulFetchEpochMillis = System.currentTimeMillis(),
        expectedEventEpochMillis = System.currentTimeMillis() + 180_000,
        expectedOriginEpochMillis = System.currentTimeMillis() + 300_000,
        expectedDestinationEpochMillis = System.currentTimeMillis() + 3_900_000,
        stops = listOf(WearStop("1", "Aveiro", scheduledDeparture = "10:00"),
            WearStop("2", "Espinho", scheduledArrival = "10:25", expectedArrival = "10:30"),
            WearStop("3", "Gaia", suppressed = true), WearStop("4", "Porto Campanhã")),
    )

    private fun screenshot(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.cacheDir, "wear-ui-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun pullDown() {
        compose.onNodeWithTag("refresh-container").performTouchInput {
            swipe(Offset(center.x, height * .25f), Offset(center.x, height * .85f), 600)
        }
    }
}
