package pt.cpcompanion.tracking

import android.Manifest
import android.content.pm.PackageManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pt.cpcompanion.domain.StatusChipFormatter
import pt.cpcompanion.TrainTrackerApplication
import pt.cpcompanion.automation.TicketActivationLauncher
import pt.cpcompanion.automation.TicketActivationScheduler
import pt.cpcompanion.automation.TicketAutomationReconciler
import pt.cpcompanion.domain.TripResolutionException
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TicketActivationMethod
import pt.cpcompanion.model.TicketAutomationState
import pt.cpcompanion.model.TrackingFailureCategory
import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.network.ApiConfigurationException
import pt.cpcompanion.network.ApiCooldownException
import pt.cpcompanion.network.ApiHttpException
import pt.cpcompanion.notifications.TrackingNotificationFactory

class TrainTrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trackingJobs = ConcurrentHashMap<String, Job>()
    private val promotionRetryJobs = ConcurrentHashMap<String, Job>()
    private val lastNotificationSignatures = ConcurrentHashMap<String, String>()
    private val promotionRetryKeys = ConcurrentHashMap<String, String>()

    /** Ticket whose notification currently owns the foreground-service slot. */
    @Volatile
    private var foregroundTicketId: String? = null

    private val container by lazy { (application as TrainTrackerApplication).container }

    override fun onCreate() {
        super.onCreate()
        container.notifications.createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val requested = intent.getStringExtra(EXTRA_TICKET_ID)
            if (requested != null) {
                stopTracking(requested, userInitiated = true)
            } else {
                container.stores.activeTicketIds.value.toList().forEach { ticketId ->
                    stopTracking(ticketId, userInitiated = true)
                }
            }
            return START_NOT_STICKY
        }

        val explicitTicketId = intent?.getStringExtra(EXTRA_TICKET_ID)?.takeIf(String::isNotBlank)
        val requestedTicketIds = explicitTicketId?.let(::listOf)
            ?: container.stores.activeTicketIds.value.toList()
        if (requestedTicketIds.isEmpty()) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        var startedAny = false
        requestedTicketIds.forEach { ticketId ->
            if (startRequestedTicket(ticketId)) startedAny = true
        }
        if (!startedAny && trackingJobs.isEmpty() && foregroundTicketId == null) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    /** Start or recover one independently tracked passenger journey. */
    @Synchronized
    private fun startRequestedTicket(ticketId: String): Boolean {
        if (container.stores.ticket(ticketId)?.automaticTrackingEnabled == false) return false
        if (!container.stores.claimActiveTicket(ticketId)) return false
        container.stores.updateAutomation(
            ticketId,
            TicketAutomationState.TRACKING,
            message = "Automatic tracking is running",
            attemptedAtEpochMillis = System.currentTimeMillis(),
        )
        val placeholder = container.stores.tracking(ticketId) ?: placeholder(ticketId)
        val notificationPosted = try {
            postInitialNotification(placeholder)
        } catch (_: SecurityException) {
            false
        }
        if (!notificationPosted) {
            container.stores.updateAutomation(
                ticketId,
                TicketAutomationState.BLOCKED_NOTIFICATION_PERMISSION,
                message = "Android blocked the required foreground notification",
            )
            container.stores.clearTracking(ticketId)
            TrackingSessionRegistry.markStopped(ticketId)
            return false
        }
        TrackingSessionRegistry.markStarted(ticketId)
        if (trackingJobs[ticketId]?.isActive != true) {
            startLoop(ticketId)
        } else {
            TrackingSessionRegistry.heartbeat(ticketId)
        }
        return true
    }

    override fun onDestroy() {
        TrackingSessionRegistry.markStopped()
        trackingJobs.values.forEach(Job::cancel)
        promotionRetryJobs.values.forEach(Job::cancel)
        trackingJobs.clear()
        promotionRetryJobs.clear()
        scope.cancel()
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val activeIds = container.stores.activeTicketIds.value.toList()
        activeIds.forEach { ticketId ->
            TicketActivationScheduler.cancel(this, ticketId)
            container.stores.updateTicket(ticketId) { ticket ->
                ticket.copy(
                    automaticTrackingEnabled = false,
                    automationState = TicketAutomationState.FAILED,
                    automationMessage = "Android ended the foreground service after its time budget; re-enable this ticket to retry",
                )
            }
            val current = container.stores.tracking(ticketId) ?: placeholder(ticketId)
            updateNotification(
                current.copy(
                    phase = PassengerPhase.STOPPED,
                    dataStale = true,
                    failureCategory = TrackingFailureCategory.FOREGROUND_SERVICE_BLOCKED,
                    message = "Android ended live tracking after its foreground-service time budget",
                    lastAttemptEpochMillis = System.currentTimeMillis(),
                ),
                force = true,
            )
        }
        activeIds.forEach { stopTracking(it, userInitiated = false, removeNotification = false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startLoop(ticketId: String) {
        trackingJobs.remove(ticketId)?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            container.stores.awaitReady()
            while (isActive) {
                val ticket = container.stores.ticket(ticketId)
                if (ticket == null || !ticket.automaticTrackingEnabled) {
                    stopTracking(ticketId, userInitiated = false)
                    return@launch
                }
                val previous = container.stores.tracking(ticketId)?.let { TrackingPolicy.restore(ticket, it) }
                if (previous != null) {
                    val now = System.currentTimeMillis()
                    TrackingPolicy.stopReason(previous, now)?.let {
                        failSession(ticketId, previous, getString(it))
                        return@launch
                    }
                    // A sticky restart must respect an outstanding CP cooldown too.
                    val retryAt = previous.retryAtEpochMillis
                    if (previous.dataStale && retryAt != null && retryAt > now) {
                        delayWithHeartbeat(ticketId, minOf(retryAt, TrackingPolicy.stopAt(previous)))
                        continue
                    }
                }
                val failures = (previous?.consecutiveFailures ?: 0) + 1
                val attemptStartedAt = System.currentTimeMillis()
                val current = try {
                    val resolvedTicket = resolveStationsIfNeeded(ticket) ?: continue
                    val trip = container.repository.trip(ticket.trainNumber, LocalDate.parse(ticket.serviceDate))
                    val resolved = if (trip.dataStale && previous != null) {
                        container.resolver.unavailable(
                            previous = previous,
                            failures = failures,
                            category = TrackingFailureCategory.RATE_LIMITED,
                            message = trip.cooldownUntilEpochMillis?.let { retryAt ->
                                "Rate limited; showing the last live data and retrying at ${formatTime(retryAt)}"
                            } ?: "Rate limited; showing the last live data",
                            retryAtEpochMillis = trip.cooldownUntilEpochMillis,
                        )
                    } else {
                        container.resolver.resolve(resolvedTicket, trip, previousSnapshot = previous)
                    }
                    resolved.copy(liveTrip = trip)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    val classified = classify(error)
                    val unavailable = container.resolver.unavailable(
                        previous = previous ?: placeholder(ticketId),
                        failures = failures,
                        category = classified.category,
                        message = classified.userMessage,
                        retryAtEpochMillis = classified.retryAtEpochMillis,
                    )
                    if (!classified.transient) {
                        failSession(ticketId, unavailable, classified.userMessage)
                        return@launch
                    }
                    unavailable
                }
                if (!isActive) return@launch
                val snapshot = TrackingPolicy.checkpoint(ticket, previous, current)
                val terminal = !snapshot.dataStale &&
                    (snapshot.phase == PassengerPhase.ARRIVED || snapshot.phase == PassengerPhase.CANCELLED)
                if (!terminal) {
                    TrackingPolicy.stopReason(snapshot, System.currentTimeMillis())?.let {
                        failSession(ticketId, snapshot, getString(it))
                        return@launch
                    }
                }
                container.stores.saveTracking(snapshot)
                container.wearSync.update(snapshot, snapshot.liveTrip)
                TrackingSessionRegistry.heartbeat(ticketId)
                if (!updateNotification(snapshot)) {
                    blockForNotificationPermission()
                    return@launch
                }
                if (!snapshot.dataStale && snapshot.phase.isImportantAlertPhase() && snapshot.phase != previous?.phase) {
                    try {
                        container.notifications.postImportantAlert(snapshot)
                    } catch (_: SecurityException) {
                        blockForNotificationPermission()
                        return@launch
                    }
                }
                if (terminal) {
                    delay(3_000)
                    finishSession(snapshot)
                    return@launch
                }
                delayWithHeartbeat(ticketId, TrackingPolicy.nextCheckAt(snapshot, System.currentTimeMillis(), attemptStartedAt))
            }
        }
        trackingJobs[ticketId] = job
        job.start()
    }

    private suspend fun resolveStationsIfNeeded(ticket: Ticket): Ticket? {
        if (ticket.originStationCode.isNotBlank() && ticket.destinationStationCode.isNotBlank()) return ticket
        var stations = container.repository.cachedStations()
        var resolved = container.smsTicketImporter.resolveTicketStations(ticket, stations)
        if (resolved.originStationCode.isBlank() || resolved.destinationStationCode.isBlank()) {
            stations = container.repository.refreshStations(forceRefresh = false)
            resolved = container.smsTicketImporter.resolveTicketStations(ticket, stations)
        }
        if (resolved.originStationCode.isBlank() || resolved.destinationStationCode.isBlank()) {
            throw TripResolutionException("The ticket stations could not be matched")
        }
        return container.stores.replaceTicketIfUnchanged(ticket, resolved)
    }

    @Synchronized
    private fun postInitialNotification(snapshot: TrackingSnapshot): Boolean {
        return if (foregroundTicketId == null) {
            startInForeground(snapshot)
            true
        } else {
            // A Service has one foreground-service notification slot. Keep the
            // oldest journey in that slot and publish every additional journey
            // as its own ongoing notification with a stable per-ticket ID.
            updateNotification(snapshot, force = true)
        }
    }

    private fun startInForeground(
        snapshot: TrackingSnapshot,
    ) {
        val type =
            if (Build.VERSION.SDK_INT >= 34) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }

        ServiceCompat.startForeground(
            this,
            TrackingNotificationFactory.notificationIdFor(snapshot.ticketId),
            container.notifications.build(snapshot),
            type,
        )
        foregroundTicketId = snapshot.ticketId
        lastNotificationSignatures[snapshot.ticketId] = notificationSignature(snapshot)

        schedulePromotionRetry(snapshot)
    }


    private fun updateNotification(
        snapshot: TrackingSnapshot,
        force: Boolean = false,
    ): Boolean {
        val signature = notificationSignature(snapshot)

        if (
            !force &&
            signature == lastNotificationSignatures[snapshot.ticketId]
        ) {
            return true
        }

        if (
            Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        if (!TicketActivationLauncher.notificationsUsable(this)) {
            return false
        }

        return try {
            NotificationManagerCompat.from(this).notify(
                TrackingNotificationFactory.notificationIdFor(snapshot.ticketId),
                container.notifications.build(snapshot),
            )

            lastNotificationSignatures[snapshot.ticketId] = signature
            schedulePromotionRetry(snapshot)

            true
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Some Android 16 System UI implementations do not immediately surface the
     * chip after the first promotion request. Repost the same notification once
     * after a short delay when Android allows promotion but has not yet promoted
     * the notification.
     */
    private fun schedulePromotionRetry(
        snapshot: TrackingSnapshot,
    ) {
        if (
            !container.notifications
                .promotionRequested(snapshot) ||
            !container.notifications
                .canPostPromotion()
        ) {
            promotionRetryJobs.remove(snapshot.ticketId)?.cancel()
            promotionRetryKeys.remove(snapshot.ticketId)
            return
        }

        /*
        * Retry once for each eligible journey phase. This prevents a retry loop
        * on every 10–30 second CP polling update.
        */
        val retryKey =
            "${snapshot.ticketId}|${snapshot.phase}"

        if (promotionRetryKeys[snapshot.ticketId] == retryKey) {
            return
        }

        promotionRetryKeys[snapshot.ticketId] = retryKey

        promotionRetryJobs.remove(snapshot.ticketId)?.cancel()
        promotionRetryJobs[snapshot.ticketId] = scope.launch {
            delay(PROMOTION_RETRY_DELAY_MS)

            if (Build.VERSION.SDK_INT < 36) {
                return@launch
            }

            val latestSnapshot =
                container.stores.tracking(snapshot.ticketId) ?: snapshot

            if (
                !container.notifications
                    .promotionRequested(latestSnapshot) ||
                !container.notifications
                    .canPostPromotion() ||
                container.notifications
                    .isTrackingNotificationPromoted(snapshot.ticketId)
            ) {
                return@launch
            }

            /*
            * Force one same-ID update. setOnlyAlertOnce prevents this from
            * producing another sound or vibration.
            */
            updateNotification(
                snapshot = latestSnapshot,
                force = true,
            )
        }
    }

    private fun blockForNotificationPermission() {
        container.stores.activeTicketIds.value.forEach { activeId ->
            container.stores.updateAutomation(
                activeId,
                TicketAutomationState.BLOCKED_NOTIFICATION_PERMISSION,
                message = "Notification permission or the tracking channel was disabled while tracking",
            )
        }
        container.stores.activeTicketIds.value.toList().forEach { activeId ->
            stopTracking(activeId, userInitiated = false)
        }
        TicketAutomationReconciler.enqueue(this)
    }

    private fun finishSession(finalSnapshot: TrackingSnapshot) {
        updateNotification(finalSnapshot, force = true)
        val ticketId = finalSnapshot.ticketId
        TicketActivationScheduler.cancel(this, ticketId)
        container.stores.updateTicket(ticketId) { ticket ->
            ticket.copy(
                automaticTrackingEnabled = false,
                automationState = TicketAutomationState.COMPLETED,
                activationEpochMillis = null,
                activationMethod = TicketActivationMethod.NONE,
                schedulingFingerprint = null,
                automationMessage = if (finalSnapshot.phase == PassengerPhase.CANCELLED) {
                    "Tracking ended because the passenger endpoint was cancelled or suppressed"
                } else {
                    "Passenger destination reached"
                },
                lastAutomationAttemptEpochMillis = System.currentTimeMillis(),
                completedAtEpochMillis = System.currentTimeMillis(),
            )
        }
        endSession(ticketId, removeNotification = false)
    }

    private fun failSession(ticketId: String, snapshot: TrackingSnapshot, message: String) {
        TicketActivationScheduler.cancel(this, ticketId)
        container.stores.updateTicket(ticketId) { ticket ->
            TrackingPolicy.failedTicket(ticket, message)
        }
        updateNotification(
            snapshot.copy(
                phase = PassengerPhase.STOPPED,
                message = message,
                dataStale = true,
                lastAttemptEpochMillis = System.currentTimeMillis(),
            ),
            force = true,
        )
        endSession(ticketId, removeNotification = false)
        TicketAutomationReconciler.enqueue(this)
    }

    private fun stopTracking(
        ticketId: String,
        userInitiated: Boolean,
        removeNotification: Boolean = true,
    ) {
        val current = container.stores.tracking(ticketId)
        if (userInitiated) {
            TicketActivationScheduler.cancel(this, ticketId)
            container.stores.updateTicket(ticketId) { ticket ->
                ticket.copy(
                    automaticTrackingEnabled = false,
                    automationState = TicketAutomationState.DISABLED,
                    automationMessage = "Tracking stopped and automatic activation disabled for this ticket",
                    activationEpochMillis = null,
                    activationMethod = TicketActivationMethod.NONE,
                    schedulingFingerprint = null,
                    lastAutomationAttemptEpochMillis = System.currentTimeMillis(),
                    completedAtEpochMillis = null,
                )
            }
            if (current != null) {
                updateNotification(
                    current.copy(
                        phase = PassengerPhase.STOPPED,
                        message = null,
                        lastAttemptEpochMillis = System.currentTimeMillis(),
                        updatedAtEpochMillis = current.lastSuccessfulFetchEpochMillis,
                    ),
                    force = true,
                )
            } else {
                // A ticket can be deleted immediately after its stop command is sent.
                // In that race there is no snapshot left to turn into a terminal notification.
                NotificationManagerCompat.from(this).cancel(
                    TrackingNotificationFactory.notificationIdFor(ticketId),
                )
            }
        } else if (removeNotification) {
            NotificationManagerCompat.from(this).cancel(
                TrackingNotificationFactory.notificationIdFor(ticketId),
            )
        }
        endSession(ticketId, removeNotification = removeNotification && !userInitiated)
        TicketAutomationReconciler.enqueue(this)
    }

    @Synchronized
    private fun endSession(ticketId: String, removeNotification: Boolean) {
        container.wearSync.end(ticketId)
        trackingJobs.remove(ticketId)?.cancel()
        promotionRetryJobs.remove(ticketId)?.cancel()
        promotionRetryKeys.remove(ticketId)
        lastNotificationSignatures.remove(ticketId)
        TrackingSessionRegistry.markStopped(ticketId)
        container.stores.clearTracking(ticketId)

        val remaining = trackingJobs.keys.firstOrNull()
        if (foregroundTicketId == ticketId) {
            if (remaining != null) {
                val snapshot = container.stores.tracking(remaining) ?: placeholder(remaining)
                val type = if (Build.VERSION.SDK_INT >= 34) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                }
                ServiceCompat.startForeground(
                    this,
                    TrackingNotificationFactory.notificationIdFor(remaining),
                    container.notifications.build(snapshot),
                    type,
                )
                foregroundTicketId = remaining
            } else {
                ServiceCompat.stopForeground(
                    this,
                    if (removeNotification) ServiceCompat.STOP_FOREGROUND_REMOVE else ServiceCompat.STOP_FOREGROUND_DETACH,
                )
                foregroundTicketId = null
                stopSelf()
            }
        } else if (trackingJobs.isEmpty()) {
            ServiceCompat.stopForeground(
                this,
                if (removeNotification) ServiceCompat.STOP_FOREGROUND_REMOVE else ServiceCompat.STOP_FOREGROUND_DETACH,
            )
            foregroundTicketId = null
            stopSelf()
        }
    }

    private fun placeholder(ticketId: String): TrackingSnapshot {
        val ticket = container.stores.ticket(ticketId)
        val now = System.currentTimeMillis()
        return TrackingSnapshot(
            ticketId = ticketId,
            trainNumber = ticket?.trainNumber ?: "—",
            serviceLabel = ticket?.serviceLabel,
            serviceDate = ticket?.serviceDate.orEmpty(),
            phase = PassengerPhase.DATA_UNAVAILABLE,
            originName = ticket?.originName ?: ticket?.originStationCode ?: "Origin",
            destinationName = ticket?.destinationName ?: ticket?.destinationStationCode ?: "Destination",
            carriage = ticket?.carriage,
            seat = ticket?.seat,
            message = "Starting live tracking",
            lastSuccessfulFetchEpochMillis = now,
            lastAttemptEpochMillis = now,
            updatedAtEpochMillis = now,
            dataStale = true,
            serviceHeartbeatEpochMillis = now,
        )
    }

    private suspend fun delayWithHeartbeat(ticketId: String, untilEpochMillis: Long) {
        while (true) {
            val remaining = untilEpochMillis - System.currentTimeMillis()
            if (remaining <= 0L) return
            delay(minOf(remaining, HEARTBEAT_INTERVAL_MS))
            TrackingSessionRegistry.heartbeat(ticketId)
        }
    }

    private fun classify(error: Throwable): ClassifiedFailure = when (error) {
        is ApiCooldownException -> ClassifiedFailure(
            true,
            TrackingFailureCategory.RATE_LIMITED,
            "Rate limited; retrying at ${formatTime(error.retryAtEpochMillis)}",
            error.retryAtEpochMillis,
        )
        is ApiHttpException -> when {
            error.statusCode == 429 -> ClassifiedFailure(
                true,
                TrackingFailureCategory.RATE_LIMITED,
                error.message ?: "CP rate limited live updates",
                error.retryAfterEpochMillis,
            )
            error.statusCode == 404 -> ClassifiedFailure(
                false,
                TrackingFailureCategory.TRIP_NOT_FOUND,
                "CP could not find this train trip",
            )
            error.statusCode in setOf(401, 403) -> ClassifiedFailure(
                true,
                TrackingFailureCategory.AUTHORIZATION_OR_CONFIGURATION,
                "CP service authorization is temporarily unavailable",
            )
            error.statusCode in 400..499 -> ClassifiedFailure(
                false,
                TrackingFailureCategory.PERMANENT_INVALID_TICKET,
                "The ticket cannot be tracked with the current CP trip endpoint",
            )
            else -> ClassifiedFailure(true, TrackingFailureCategory.UNKNOWN_TRANSIENT, "CP service temporarily unavailable")
        }
        is TripResolutionException -> ClassifiedFailure(
            false,
            TrackingFailureCategory.TICKET_TRIP_MISMATCH,
            error.message ?: "Ticket and trip do not match",
        )
        is ApiConfigurationException -> ClassifiedFailure(
            true,
            TrackingFailureCategory.AUTHORIZATION_OR_CONFIGURATION,
            error.message ?: "CP configuration unavailable",
        )
        is SocketTimeoutException -> ClassifiedFailure(true, TrackingFailureCategory.TIMEOUT, "CP live update timed out")
        is UnknownHostException -> ClassifiedFailure(true, TrackingFailureCategory.NETWORK_UNAVAILABLE, "Network unavailable")
        is IOException -> ClassifiedFailure(true, TrackingFailureCategory.NETWORK_UNAVAILABLE, error.message ?: "Network unavailable")
        is IllegalArgumentException -> ClassifiedFailure(
            false,
            TrackingFailureCategory.PERMANENT_INVALID_TICKET,
            error.message ?: "Invalid ticket data",
        )
        else -> ClassifiedFailure(true, TrackingFailureCategory.UNKNOWN_TRANSIENT, error.message ?: "Live update failed")
    }

    private fun notificationSignature(
        snapshot: TrackingSnapshot,
    ): String = listOf(
        snapshot.phase,
        container.notifications.promotionStateKey(snapshot),
        snapshot.expectedEventEpochMillis,
        snapshot.expectedOriginEpochMillis,
        snapshot.expectedOriginArrivalEpochMillis,
        snapshot.expectedDestinationEpochMillis,
        snapshot.delayMinutes,
        snapshot.platform,
        snapshot.carriage,
        snapshot.seat,
        snapshot.nextStopName,
        snapshot.progress / 10,
        snapshot.progressMarkers.joinToString(","),
        StatusChipFormatter.format(snapshot),
        snapshot.dataStale,
        snapshot.retryAtEpochMillis,
        snapshot.message,
    ).joinToString("|")

    private fun PassengerPhase.isImportantAlertPhase(): Boolean = this in setOf(
        PassengerPhase.BOARDING_SOON,
        PassengerPhase.ON_BOARD,
        PassengerPhase.APPROACHING_DESTINATION,
        PassengerPhase.ARRIVED,
        PassengerPhase.CANCELLED,
    )

    private fun formatTime(epochMillis: Long): String = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        .format(Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.systemDefault()))

    private data class ClassifiedFailure(
        val transient: Boolean,
        val category: TrackingFailureCategory,
        val userMessage: String,
        val retryAtEpochMillis: Long? = null,
    )

    companion object {
        const val ACTION_START = "pt.cpcompanion.action.START_TRACKING"
        const val ACTION_STOP = "pt.cpcompanion.action.STOP_TRACKING"
        const val EXTRA_TICKET_ID = "ticket_id"
        private const val PROMOTION_RETRY_DELAY_MS = 2_000L
        private const val HEARTBEAT_INTERVAL_MS = 60_000L

        fun start(context: Context, ticketId: String) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TrainTrackingService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_TICKET_ID, ticketId),
            )
        }

        fun stop(context: Context, ticketId: String? = null) {
            val intent = Intent(context, TrainTrackingService::class.java).setAction(ACTION_STOP)
            if (ticketId != null) intent.putExtra(EXTRA_TICKET_ID, ticketId)
            context.startService(intent)
        }
    }
}
