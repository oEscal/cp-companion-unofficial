package pt.cpcompanion.wear

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.rule.GrantPermissionRule
import androidx.wear.ongoing.SerializationHelper
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WatchEntry
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearLifecycle
import pt.cpcompanion.wear.shared.WearProtocol
import pt.cpcompanion.wear.shared.WearUpdate

@RunWith(AndroidJUnit4::class)
@SdkSuppress(maxSdkVersion = 36)
class WearCompatibilityDeviceTest {
    @get:Rule val permission: TestRule = if (Build.VERSION.SDK_INT >= 33)
        GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS) else RuleChain.emptyRuleChain()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val factory get() = WearNotifications(context).apply { createChannels() }
    private val now = System.currentTimeMillis()
    private val id = "00000000-0000-0000-0000-000000000001"
    private fun entry() = WatchEntry(WearUpdate(ticketId = id, sessionId = "compat-test", revision = now,
        lifecycle = WearLifecycle.ACTIVE, journey = WearJourney(trainNumber = "133", serviceDate = "2026-12-05",
            phase = PassengerPhase.BOARDING_SOON, originName = "Aveiro", destinationName = "Porto",
            carriage = "24", seat = "107A", progress = 250, progressMax = 1000,
            expectedEventEpochMillis = now + 90_000, lastSuccessfulFetchEpochMillis = now)))

    @Test fun olderWearDoesNotRequireUnsupportedPermissionsOrPromotion() {
        assertTrue(factory.promotionEnabled())
        if (Build.VERSION.SDK_INT < 33) assertTrue(factory.hasNotificationPermission())
    }

    @Test fun ongoingActivityKeepsSeatDetailsProgressAndSystemCountdown() {
        val notification = factory.buildTracking(entry(), now)
        assertEquals(WearNotifications.TRACKING_CHANNEL, notification.channelId)
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertEquals(250, notification.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals(1000, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(now + 90_000, notification.`when`)
        assertEquals(WearProtocol.STALE_AFTER_MILLIS, notification.timeoutAfter)
        val ongoing = requireNotNull(SerializationHelper.create(notification))
        assertEquals(notification.contentIntent, ongoing.touchIntent)
        val status = requireNotNull(ongoing.status)
        val clock = SystemClock.elapsedRealtime()
        assertTrue(status.getText(context, clock).contains("C24·107A"))
        assertTrue(status.getNextChangeTimeMillis(clock) < Long.MAX_VALUE)
    }

    @Test fun staleDataDropsOngoingActivityAndCountdown() {
        val notification = factory.buildTracking(entry(), now + WearProtocol.STALE_AFTER_MILLIS)
        assertFalse(SerializationHelper.hasOngoingActivity(notification))
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(0L, notification.timeoutAfter)
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)!!.contains(context.getString(R.string.stale_data)))
    }

    @Test fun knownCarriageOrSeatIsKeptWithoutInventingTheOtherAssignment() {
        val base = entry()
        for ((carriage, seat, expected) in listOf(Triple("24", null, "C24"), Triple(null, "107A", "107A"))) {
            val partial = base.copy(update = base.update.copy(journey = base.update.journey!!.copy(carriage = carriage, seat = seat)))
            val ongoing = requireNotNull(SerializationHelper.create(factory.buildTracking(partial, now)))
            assertTrue(requireNotNull(ongoing.status).getText(context, SystemClock.elapsedRealtime()).startsWith(expected))
        }
    }

    @Test fun tripTargetsRemainDistinctAndProvideOpenAndHideActions() {
        val first = factory.buildTracking(entry(), now)
        val otherId = "00000000-0000-0000-0000-000000000002"
        val secondEntry = entry().let { it.copy(update = it.update.copy(ticketId = otherId)) }
        val second = factory.buildTracking(secondEntry, now)
        assertNotEquals(first.contentIntent, second.contentIntent)
        assertEquals(first.contentIntent, factory.buildTracking(entry(), now).contentIntent)
        assertEquals(id, first.locusId!!.id)
        assertEquals(otherId, second.locusId!!.id)
        for (notification in listOf(first, second)) {
            assertEquals(context.getString(R.string.open_trip), notification.actions[0].title.toString())
            assertEquals(notification.contentIntent, notification.actions[0].actionIntent)
            assertEquals(context.getString(R.string.hide_notification), notification.actions[1].title.toString())
            assertNotNull(notification.actions[1].actionIntent)
            assertNotNull(notification.deleteIntent)
        }
    }

    @Test fun hideActionDismissesOnlyItsJourneyAndRefreshDoesNotRestoreIt() = runBlocking {
        assumeTrue("Tracking notifications are disabled", factory.canPostTracking())
        val repository = (context.applicationContext as WearApplication).repository
        val updates = List(2) { entry().update.copy(ticketId = UUID.randomUUID().toString(), sessionId = UUID.randomUUID().toString()) }
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            updates.forEach { repository.accept(it, liveDelivery = false) }
            val first = requireNotNull(repository.entries.value[updates[0].ticketId])
            factory.buildTracking(first, now).actions[1].actionIntent.send()
            val deadline = SystemClock.elapsedRealtime() + 5_000
            while (repository.entries.value[updates[0].ticketId]?.dismissed != true && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(25)
            }
            repository.accept(updates[0].copy(revision = updates[0].revision + 1), liveDelivery = false)
            repository.refresh()
            val hidden = requireNotNull(repository.entries.value[updates[0].ticketId])
            assertTrue(hidden.dismissed)
            assertEquals(WearLifecycle.ACTIVE, hidden.update.lifecycle)
            assertFalse(requireNotNull(repository.entries.value[updates[1].ticketId]).dismissed)
            assertFalse(manager.activeNotifications.any { it.tag == WearNotifications.trackingTag(updates[0].ticketId) })
            assertTrue(manager.activeNotifications.any { it.tag == WearNotifications.trackingTag(updates[1].ticketId) })
        } finally {
            updates.forEach {
                repository.accept(it.copy(revision = it.revision + 1000, lifecycle = WearLifecycle.REMOVED, journey = null, alert = null),
                    liveDelivery = false)
            }
        }
    }
}
