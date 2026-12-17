package pt.cpcompanion.wear

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.assertTextEquals
import androidx.activity.ComponentActivity
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.ongoing.SerializationHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WatchEntry
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearAlert
import pt.cpcompanion.wear.shared.WearLifecycle
import pt.cpcompanion.wear.shared.WearProtocol
import pt.cpcompanion.wear.shared.WearUpdate

@RunWith(AndroidJUnit4::class)
class WearJourneyDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Before fun keepTestScreenAwake() {
        compose.activityRule.scenario.onActivity {
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            it.setTurnScreenOn(true)
        }
    }
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val id = "00000000-0000-0000-0000-000000000001"
    private val now = System.currentTimeMillis()
    private fun entry() = WatchEntry(WearUpdate(ticketId = id, sessionId = "test-session", revision = now,
        lifecycle = WearLifecycle.ACTIVE, journey = WearJourney(trainNumber = "133", serviceDate = "2026-12-04",
            phase = PassengerPhase.BOARDING_SOON, originName = "Aveiro", destinationName = "Porto",
            carriage = "24", seat = "107A", lastSuccessfulFetchEpochMillis = now)))

    @Test fun boardingViewRetainsLongSeatAndTwoDigitCarriage() {
        compose.setContent { MaterialTheme { BoardingValues(entry().update.journey!!) } }
        compose.onNodeWithTag("boarding-carriage").assertTextEquals("24")
        compose.onNodeWithTag("boarding-seat").assertTextEquals("107A")
    }

    @Test fun missingCarriageDoesNotHideKnownSeat() {
        compose.setContent { MaterialTheme { BoardingValues(entry().update.journey!!.copy(carriage = null)) } }
        compose.onNodeWithTag("boarding-carriage").assertTextEquals(context.getString(R.string.not_provided))
        compose.onNodeWithTag("boarding-seat").assertTextEquals("107A")
    }

    @Test fun tripHeaderShowsServiceAcronymBesideArrivalCountdown() {
        val journey = entry().update.journey!!.copy(trainNumber = "620", serviceLabel = "Intercidades",
            expectedEventEpochMillis = now + 60_000)
        compose.setContent { MaterialTheme { TripHeader(journey, now) } }
        compose.onNodeWithText("IC 620").assertExists()
        compose.onNodeWithText("Intercidades 620").assertDoesNotExist()
        compose.onNodeWithTag("arrival-countdown").assertTextEquals("1:00")
    }

    @Test fun trackingNotificationUsesAvailablePresentationAndOpensWatchTrip() {
        val factory = WearNotifications(context).apply { createChannels() }
        val notification = factory.buildTracking(entry(), now)
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        if (Build.VERSION.SDK_INT >= 37) {
            assertTrue(notification.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
            assertEquals("C24·107A", notification.shortCriticalText)
            assertFalse(SerializationHelper.hasOngoingActivity(notification))
        } else {
            assertFalse(notification.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
            assertTrue(SerializationHelper.hasOngoingActivity(notification))
        }
        assertTrue(notification.extras.getString(Notification.EXTRA_TITLE)!!.contains("107A"))
        assertEquals(context.packageName, notification.contentIntent.creatorPackage)
        assertEquals(if (Build.VERSION.SDK_INT >= 37) 1 else 2, notification.actions.size)
        assertNotNull(notification.deleteIntent)
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
    }

    @Test fun journeyEventsUseVibratingChannelAndCanAlertForEveryNewEvent() {
        val factory = WearNotifications(context).apply { createChannels() }
        val channel = context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(WearNotifications.ALERT_CHANNEL)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertTrue(channel.shouldVibrate())
        assertTrue(channel.vibrationPattern.any { it > 0 })
        for (phase in listOf(PassengerPhase.BOARDING_SOON, PassengerPhase.ON_BOARD,
            PassengerPhase.APPROACHING_DESTINATION, PassengerPhase.ARRIVED, PassengerPhase.CANCELLED)
        ) {
            val alert = WearAlert("event:$phase", phase, now)
            val notification = factory.buildAlert(entry(), alert)
            assertEquals(WearNotifications.ALERT_CHANNEL, notification.channelId)
            assertEquals(0, notification.flags and Notification.FLAG_ONLY_ALERT_ONCE)
            assertTrue(notification.flags and Notification.FLAG_LOCAL_ONLY != 0)
            assertEquals(now, notification.`when`)
        }
    }

    @Test fun temporaryFailureKeepsStaticChipUntilTheOriginalExpiryAndRecoversCountdown() {
        val factory = WearNotifications(context).apply { createChannels() }
        val base = entry()
        val journey = base.update.journey!!.copy(phase = PassengerPhase.APPROACHING_ORIGIN,
            expectedEventEpochMillis = now + 1_800_000, dataStale = true)
        val failed = base.copy(update = base.update.copy(journey = journey))
        val notification = factory.buildTracking(failed, now + 60_000)
        assertEquals(60_000L, notification.timeoutAfter)
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)!!.contains(context.getString(R.string.stale_data)))
        if (Build.VERSION.SDK_INT >= 37) {
            assertTrue(notification.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
            assertEquals(journey.trainNumber, notification.shortCriticalText)
        } else {
            assertTrue(SerializationHelper.hasOngoingActivity(notification))
        }
        val fresh = journey.copy(dataStale = false, lastSuccessfulFetchEpochMillis = now + 90_000)
        val recovered = factory.buildTracking(base.copy(update = base.update.copy(journey = fresh)), now + 90_000)
        assertTrue(recovered.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(WearProtocol.STALE_AFTER_MILLIS, recovered.timeoutAfter)
    }

    @Test fun confirmedRetryKeepsAStaticIndicatorAfterTheCountdownExpires() {
        val factory = WearNotifications(context).apply { createChannels() }
        val base = entry()
        val journey = base.update.journey!!.copy(phase = PassengerPhase.APPROACHING_DESTINATION,
            expectedEventEpochMillis = now + 600_000, dataStale = true, retryIndicatorUntilEpochMillis = now + 220_000)
        val failed = base.copy(update = base.update.copy(journey = journey))
        val notification = factory.buildTracking(failed, now + 150_000)
        assertEquals(70_000L, notification.timeoutAfter)
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        if (Build.VERSION.SDK_INT >= 37) {
            assertTrue(notification.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
            assertEquals(journey.trainNumber, notification.shortCriticalText)
        } else {
            assertTrue(SerializationHelper.hasOngoingActivity(notification))
        }
        val expired = factory.buildTracking(failed, now + 220_000)
        assertFalse(expired.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertFalse(SerializationHelper.hasOngoingActivity(expired))
    }

    @Test fun staleNotificationDoesNotRequestPromotionOrRunCountdown() {
        val factory = WearNotifications(context).apply { createChannels() }
        val notification = factory.buildTracking(entry(), now + WearProtocol.STALE_AFTER_MILLIS)
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)!!.contains(context.getString(R.string.stale_data)))
    }

    @Test fun boardingWithoutSeatInformationKeepsEventCountdown() {
        val base = entry()
        val missing = base.copy(update = base.update.copy(journey = base.update.journey!!.copy(
            carriage = null, seat = null, expectedEventEpochMillis = now + 60_000)))
        val factory = WearNotifications(context).apply { createChannels() }
        val notification = factory.buildTracking(missing, now)
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(context.getString(R.string.boarding_soon), notification.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test fun tripRoutingDistinguishesMultipleJourneysAndRejectsBadIds() {
        val other = "00000000-0000-0000-0000-000000000002"
        assertEquals(id, ticketFromIntent(Intent().setData(Uri.parse("cpcompanion://trip/$id"))))
        assertEquals(other, ticketFromIntent(Intent().putExtra(WearNotifications.EXTRA_TICKET_ID, other)))
        assertNull(ticketFromIntent(Intent().setData(Uri.parse("https://example.com/trip/$id"))))
        assertNull(ticketFromIntent(Intent().putExtra(WearNotifications.EXTRA_TICKET_ID, "bad-id")))
    }

    @Test fun encryptedCacheRestoresDismissalAndDoesNotContainPlainSeatData() {
        val cache = EncryptedWearCache(context, "test-journeys.enc")
        val data = WearProtocol.json.encodeToString(WatchEntry.serializer(), entry().copy(dismissedSessionId = "test-session"))
        cache.write(data)
        assertEquals(data, EncryptedWearCache(context, "test-journeys.enc").read())
        assertFalse(context.getFileStreamPath("test-journeys.enc").readBytes().toString(Charsets.UTF_8).contains("Aveiro"))
        val file = context.getFileStreamPath("test-journeys.enc")
        assertTrue(file.renameTo(java.io.File(file.path + ".bak")))
        assertEquals(data, EncryptedWearCache(context, "test-journeys.enc").read())
        context.deleteFile("test-journeys.enc")
    }
}
