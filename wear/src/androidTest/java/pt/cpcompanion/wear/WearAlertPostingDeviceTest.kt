package pt.cpcompanion.wear

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WatchEntry
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearUpdate
import pt.cpcompanion.wear.shared.nextWearUpdate
import pt.cpcompanion.wear.shared.reduceWatchUpdate

/** Verifies Android accepts the alert on the vibrating channel; motor feedback needs a real watch. */
@RunWith(AndroidJUnit4::class)
class WearAlertPostingDeviceTest {
    @get:Rule val permission: TestRule = if (Build.VERSION.SDK_INT >= 33)
        GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS) else RuleChain.emptyRuleChain()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val factory get() = WearNotifications(context)
    private val ticketIds = mutableListOf<String>()

    @Before fun requireUnmutedNotifications() {
        factory.createChannels()
        // Never change a real watch's channel or Do Not Disturb preferences to make a test pass.
        assumeTrue("App notifications are disabled", manager.areNotificationsEnabled())
        assumeTrue("Do Not Disturb is active", manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL)
        assumeTrue("Journey-alert vibration is disabled", factory.alertsCanVibrate())
    }

    @After fun removeOnlyTestNotifications() {
        ticketIds.forEach { factory.cancel(it) }
    }

    @Test fun journeyMilestonesReachTheVibratingChannelAndRoutineUpdatesStaySilent() {
        postJourney(listOf(PassengerPhase.BOARDING_SOON, PassengerPhase.ON_BOARD,
            PassengerPhase.APPROACHING_DESTINATION, PassengerPhase.ARRIVED))
        postJourney(listOf(PassengerPhase.CANCELLED))
    }

    private fun postJourney(phases: List<PassengerPhase>) {
        val id = UUID.randomUUID().toString().also(ticketIds::add)
        val session = UUID.randomUUID().toString()
        var update: WearUpdate? = null
        var entry: WatchEntry? = null
        for (phase in phases) {
            // Separate milestones so Android's notification-rate limit doesn't mask the test.
            SystemClock.sleep(1_200)
            val now = System.currentTimeMillis()
            val journey = WearJourney(trainNumber = "TEST", serviceDate = "2026-12-05", phase = phase,
                originName = "Test origin", destinationName = "Test destination",
                lastSuccessfulFetchEpochMillis = now, carriage = "10", seat = "32A")
            val sent = nextWearUpdate(update, id, journey, true, now, session)
            val received = requireNotNull(reduceWatchUpdate(entry, sent, now, liveDelivery = true))
            val alert = requireNotNull(received.alert)
            factory.show(received.entry, alert, now)

            val posted = awaitPostedAlert(id, alert.createdAtEpochMillis)
            assertEquals(WearNotifications.ALERT_CHANNEL, posted.notification.channelId)
            assertEquals(0, posted.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE)
            val channel = requireNotNull(manager.getNotificationChannel(posted.notification.channelId))
            assertTrue(channel.importance >= NotificationManager.IMPORTANCE_DEFAULT)
            assertTrue(channel.shouldVibrate())
            assertTrue(channel.vibrationPattern.any { it > 0 })

            // A fresh routine result must retain the event notification without reposting it.
            val heartbeatTime = System.currentTimeMillis()
            update = nextWearUpdate(sent, id, journey.copy(lastSuccessfulFetchEpochMillis = heartbeatTime),
                true, heartbeatTime, session)
            val heartbeat = requireNotNull(reduceWatchUpdate(received.entry, requireNotNull(update),
                heartbeatTime, liveDelivery = true))
            assertNull(heartbeat.alert)
            factory.show(heartbeat.entry, heartbeat.alert, heartbeatTime)
            assertEquals(posted.postTime, awaitPostedAlert(id, alert.createdAtEpochMillis).postTime)
            entry = heartbeat.entry
        }
    }

    private fun awaitPostedAlert(id: String, eventTime: Long): android.service.notification.StatusBarNotification {
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (SystemClock.elapsedRealtime() < deadline) {
            manager.activeNotifications.firstOrNull {
                it.tag == WearNotifications.alertTag(id) && it.notification.`when` == eventTime
            }?.let { return it }
            SystemClock.sleep(25)
        }
        error("Android did not post the journey event")
    }
}
