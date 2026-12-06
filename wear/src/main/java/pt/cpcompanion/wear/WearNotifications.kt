package pt.cpcompanion.wear

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import androidx.core.net.toUri
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WatchEntry
import pt.cpcompanion.wear.shared.WearAlert
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearLifecycle
import pt.cpcompanion.wear.shared.WearProtocol

internal class WearNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannel(NotificationChannel(TRACKING_CHANNEL, context.getString(R.string.tracking_channel), NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        })
        manager.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, context.getString(R.string.alert_channel), NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 100, 180)
        })
    }

    fun hasNotificationPermission(): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    // Older Wear versions do not have a promotion setting to enable.
    fun promotionEnabled(): Boolean = Build.VERSION.SDK_INT < 37 || manager.canPostPromotedNotifications()

    fun canPostTracking(): Boolean = hasNotificationPermission() && manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(TRACKING_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun alertsCanVibrate(): Boolean {
        val channel = manager.getNotificationChannel(ALERT_CHANNEL) ?: return true // Setup still in progress.
        return channel.importance >= NotificationManager.IMPORTANCE_DEFAULT && channel.shouldVibrate()
    }

    fun show(entry: WatchEntry, alert: WearAlert?, now: Long = System.currentTimeMillis()) {
        val update = entry.update
        val journey = update.journey
        if (update.lifecycle == WearLifecycle.REMOVED || entry.dismissed) {
            cancel(update.ticketId)
            return
        }
        if (update.lifecycle == WearLifecycle.ENDED) manager.cancel(trackingTag(update.ticketId), TRACKING_ID)
        else if (journey == null) {
            cancel(update.ticketId)
            return
        } else if (canPostTracking()) {
            try { manager.notify(trackingTag(update.ticketId), TRACKING_ID, buildTracking(entry, now)) }
            catch (_: SecurityException) { /* Permission changed after checking. */ }
        }
        // A metadata-only ended entry must not cancel or recreate the final arrival alert on refresh.
        if (alert != null && journey != null && manager.areNotificationsEnabled() && hasNotificationPermission()) {
            try { manager.notify(alertTag(update.ticketId), ALERT_ID, buildAlert(entry, alert)) }
            catch (_: SecurityException) { /* Respect notification permission changes. */ }
        }
    }

    internal fun buildAlert(entry: WatchEntry, alert: WearAlert): Notification {
        val journey = requireNotNull(entry.update.journey)
        val text = listOf(
            context.getString(R.string.train_number, journey.trainNumber),
            "${journey.originName} → ${journey.destinationName}",
            boardingText(journey),
        ).filter(String::isNotBlank).joinToString("\n")
        return Notification.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(context.getString(if (alert.phase == PassengerPhase.ON_BOARD) R.string.board_now else phaseLabel(alert.phase)))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openTrip(entry.update.ticketId))
            .addAction(openAction(entry.update.ticketId))
            .setWhen(alert.createdAtEpochMillis)
            .setOnlyAlertOnce(false) // Each deduplicated journey event must be able to alert.
            .setLocalOnly(true)
            .setCategory(Notification.CATEGORY_EVENT)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
    }

    internal fun buildTracking(entry: WatchEntry, now: Long): Notification {
        return if (Build.VERSION.SDK_INT >= 37) buildLiveTracking(entry, now) else buildLegacyTracking(entry, now)
    }

    // Keep Wear OS 7's native notification path independent from the compatibility implementation.
    @RequiresApi(37)
    private fun buildLiveTracking(entry: WatchEntry, now: Long): Notification {
        val update = entry.update
        val journey = requireNotNull(update.journey)
        val stale = journey.isStale(now)
        val expiry = if (stale) 0L else journey.lastSuccessfulFetchEpochMillis + WearProtocol.STALE_AFTER_MILLIS
        val seatVisible = journey.showsSeat(now)
        val seatText = boardingText(journey)
        val route = "${journey.originName} → ${journey.destinationName}"
        val status = context.getString(phaseLabel(journey.phase))
        val title = if (seatVisible) seatText.ifBlank { status }
        else context.getString(R.string.train_number, journey.trainNumber)
        val details = listOfNotNull(
            if (seatVisible) context.getString(R.string.train_number, journey.trainNumber) else status,
            route,
            journey.expectedEventEpochMillis?.let { epoch ->
                runCatching { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of(journey.eventTimeZoneId)).format(Instant.ofEpochMilli(epoch)) }
                    .getOrNull()?.let { "${context.getString(R.string.expected)} $it" }
            },
            journey.delayMinutes?.let { context.getString(R.string.delay_minutes, it) },
            journey.platform?.takeIf(String::isNotBlank)?.let { context.getString(R.string.platform_value, it) },
            journey.nextStopName?.let { context.getString(R.string.next_stop_value, it) },
            if (stale) context.getString(R.string.stale_data) else null,
        ).joinToString(" · ")
        val max = journey.progressMax.coerceAtLeast(1)
        val builder = Notification.Builder(context, TRACKING_CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(title)
            .setContentText(details)
            .setSubText(route)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setColorized(false)
            .setContentIntent(openTrip(update.ticketId))
            .setDeleteIntent(dismissIntent(update.ticketId, update.sessionId, expiry))
            .addAction(openAction(update.ticketId))
            .setRequestPromotedOngoing(!stale)
        if (stale) builder.setStyle(Notification.BigTextStyle().bigText(details))
        else {
            builder.setStyle(Notification.ProgressStyle()
                .setProgressSegments(listOf(Notification.ProgressStyle.Segment(max)))
                .setProgress(journey.progress.coerceIn(0, max)))
            // System timeout prevents an old countdown remaining apparently live if delivery stops.
            builder.setTimeoutAfter((journey.lastSuccessfulFetchEpochMillis + WearProtocol.STALE_AFTER_MILLIS - now).coerceAtLeast(1))
            if (seatVisible && seatText.isNotBlank()) {
                journey.seatChipText().takeIf(String::isNotBlank)?.let(builder::setShortCriticalText)
            } else {
                val event = journey.expectedEventEpochMillis ?: journey.scheduledEventEpochMillis
                if (event != null && event > now) {
                    builder.setWhen(event).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                }
            }
        }
        return builder.build()
    }

    private fun buildLegacyTracking(entry: WatchEntry, now: Long): Notification {
        val update = entry.update
        val journey = requireNotNull(update.journey)
        val stale = journey.isStale(now)
        val expiry = if (stale) 0L else journey.lastSuccessfulFetchEpochMillis + WearProtocol.STALE_AFTER_MILLIS
        val seatVisible = journey.showsSeat(now)
        val route = "${journey.originName} → ${journey.destinationName}"
        val status = context.getString(phaseLabel(journey.phase))
        val title = if (seatVisible) boardingText(journey).ifBlank { status }
        else context.getString(R.string.train_number, journey.trainNumber)
        val details = listOfNotNull(
            if (seatVisible) context.getString(R.string.train_number, journey.trainNumber) else status,
            route,
            journey.expectedEventEpochMillis?.let { epoch ->
                runCatching { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of(journey.eventTimeZoneId)).format(Instant.ofEpochMilli(epoch)) }
                    .getOrNull()?.let { "${context.getString(R.string.expected)} $it" }
            },
            journey.delayMinutes?.let { context.getString(R.string.delay_minutes, it) },
            journey.platform?.takeIf(String::isNotBlank)?.let { context.getString(R.string.platform_value, it) },
            journey.nextStopName?.let { context.getString(R.string.next_stop_value, it) },
            if (stale) context.getString(R.string.stale_data) else null,
        ).joinToString(" · ")
        val openTrip = openTrip(update.ticketId)
        val builder = NotificationCompat.Builder(context, TRACKING_CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(title)
            .setContentText(details)
            .setSubText(route)
            .setStyle(NotificationCompat.BigTextStyle().bigText(details))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setColorized(false)
            .setContentIntent(openTrip)
            .setDeleteIntent(dismissIntent(update.ticketId, update.sessionId, expiry))
            .setLocusId(LocusIdCompat(update.ticketId))
            .addAction(R.drawable.ic_train, context.getString(R.string.open_trip), openTrip)
            // Some older versions cannot swipe away an ongoing notification.
            .addAction(0, context.getString(R.string.hide_notification), dismissIntent(update.ticketId, update.sessionId, 0))
        if (!stale) {
            val max = journey.progressMax.coerceAtLeast(1)
            builder.setProgress(max, journey.progress.coerceIn(0, max), false)
                .setTimeoutAfter((expiry - now).coerceAtLeast(1))
            val ongoingStatus = Status.Builder().addPart("info", Status.TextPart(
                if (seatVisible) journey.seatChipText().ifBlank { status } else title))
            val event = journey.expectedEventEpochMillis ?: journey.scheduledEventEpochMillis
            if (event != null && event > now) {
                builder.setWhen(event).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                ongoingStatus.addPart("eta", Status.TimerPart(SystemClock.elapsedRealtime() + (event - now)))
                    .addTemplate("#info# · #eta#")
            } else ongoingStatus.addTemplate("#info#")
            OngoingActivity.Builder(context, trackingTag(update.ticketId), TRACKING_ID, builder)
                .setStaticIcon(R.drawable.ic_train)
                .setTouchIntent(openTrip)
                .setStatus(ongoingStatus.build())
                .build().apply(context)
        }
        return builder.build()
    }

    private fun boardingText(journey: WearJourney): String = listOfNotNull(
        journey.carriage?.takeIf(String::isNotBlank)?.let { context.getString(R.string.carriage_value, it) },
        journey.seat?.takeIf(String::isNotBlank)?.let { context.getString(R.string.seat_value, it) },
    ).joinToString(" · ")

    fun cancel(ticketId: String) {
        manager.cancel(trackingTag(ticketId), TRACKING_ID)
        manager.cancel(alertTag(ticketId), ALERT_ID)
    }

    private fun openTrip(ticketId: String): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java)
            .setData("cpcompanion://trip/$ticketId".toUri())
            .putExtra(EXTRA_TICKET_ID, ticketId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openAction(ticketId: String): Notification.Action = Notification.Action.Builder(
        Icon.createWithResource(context, R.drawable.ic_train), context.getString(R.string.open_trip), openTrip(ticketId),
    ).build()

    private fun dismissIntent(ticketId: String, sessionId: String, expiry: Long): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, DismissJourneyReceiver::class.java)
            .setData("cpcompanion://dismiss/$ticketId/$sessionId?expiry=$expiry".toUri())
            .putExtra(EXTRA_TICKET_ID, ticketId).putExtra(EXTRA_SESSION_ID, sessionId)
            .putExtra(EXTRA_EXPIRY, expiry),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val TRACKING_CHANNEL = "journey_tracking"
        const val ALERT_CHANNEL = "journey_alerts"
        const val EXTRA_TICKET_ID = "ticket_id"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_EXPIRY = "expiry"
        const val TRACKING_ID = 1
        const val ALERT_ID = 2
        fun trackingTag(id: String) = "journey:$id"
        fun alertTag(id: String) = "alert:$id"
    }
}

internal fun phaseLabel(phase: PassengerPhase): Int = when (phase) {
    PassengerPhase.PRE_TRIP, PassengerPhase.APPROACHING_ORIGIN -> R.string.approaching_origin
    PassengerPhase.BOARDING_SOON -> R.string.boarding_soon
    PassengerPhase.ON_BOARD -> R.string.on_board
    PassengerPhase.APPROACHING_DESTINATION -> R.string.approaching_destination
    PassengerPhase.ARRIVED -> R.string.arrived
    PassengerPhase.CANCELLED -> R.string.cancelled
    PassengerPhase.STOPPED -> R.string.stopped
    PassengerPhase.DATA_UNAVAILABLE -> R.string.stale_data
}
