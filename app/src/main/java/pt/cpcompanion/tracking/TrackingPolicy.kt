package pt.cpcompanion.tracking

import androidx.annotation.StringRes
import pt.cpcompanion.R
import pt.cpcompanion.model.MAX_TRACKING_INTERVAL_MILLIS
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TicketActivationMethod
import pt.cpcompanion.model.TicketAutomationState
import pt.cpcompanion.model.TrackingSnapshot

internal object TrackingPolicy {
    private const val MINUTE = 60_000L
    private const val ARRIVAL_GRACE = 60 * MINUTE
    private const val MAX_EXTENSION = 6 * ARRIVAL_GRACE
    private const val MAX_OUTAGE = 20 * MINUTE
    private const val RETRY_STEP = 30_000L
    const val MAX_RETRY_INTERVAL = 2 * MINUTE

    /** A later ETA can extend a session, but even a continuously moving ETA has a fixed limit. */
    fun checkpoint(ticket: Ticket, previous: TrackingSnapshot?, current: TrackingSnapshot): TrackingSnapshot {
        val scheduled = ticket.scheduledArrivalEpochMillis ?: current.scheduledDestinationEpochMillis
        val expected = current.expectedDestinationEpochMillis
            ?: current.liveTrip?.overallDelayMinutes?.let { scheduled?.plus(it * MINUTE) }
        val limit = previous?.trackingLimitEpochMillis ?: (scheduled ?: expected)?.plus(MAX_EXTENSION)
        // Keep the last known delay allowance if a subsequent response loses live timing.
        val arrival = if (scheduled == null) expected else maxOf(scheduled, expected ?: scheduled)
        val deadline = when {
            current.dataStale && previous?.trackingDeadlineEpochMillis != null -> previous.trackingDeadlineEpochMillis
            arrival == null -> previous?.trackingDeadlineEpochMillis
                ?: ((ticket.scheduledDepartureEpochMillis ?: current.scheduledOriginEpochMillis
                    ?: current.lastAttemptEpochMillis) + MAX_EXTENSION)
            previous?.trackingLimitEpochMillis == null -> arrival + ARRIVAL_GRACE
            else -> maxOf(previous.trackingDeadlineEpochMillis ?: 0L, arrival + ARRIVAL_GRACE)
        }.coerceAtMost(limit ?: Long.MAX_VALUE)
        return current.copy(
            awaitingFirstFreshData = current.dataStale && (previous?.awaitingFirstFreshData ?: true),
            consecutiveFailures = if (current.dataStale) current.consecutiveFailures.coerceAtLeast(1) else 0,
            trackingDeadlineEpochMillis = deadline,
            trackingLimitEpochMillis = limit,
            unavailableSinceEpochMillis = if (current.dataStale) {
                previous?.unavailableSinceEpochMillis ?: current.lastAttemptEpochMillis
            } else null,
        )
    }

    /** Older checkpoints have neither deadline. Use their saved timestamps, never the restart time. */
    fun restore(ticket: Ticket, saved: TrackingSnapshot): TrackingSnapshot {
        if (saved.trackingDeadlineEpochMillis != null) return saved
        return checkpoint(ticket, null, saved).copy(
            awaitingFirstFreshData = saved.awaitingFirstFreshData,
            unavailableSinceEpochMillis = if (saved.dataStale) saved.lastSuccessfulFetchEpochMillis else null,
        )
    }

    fun stopAt(snapshot: TrackingSnapshot): Long = minOf(
        requireNotNull(snapshot.trackingDeadlineEpochMillis),
        snapshot.unavailableSinceEpochMillis?.plus(MAX_OUTAGE) ?: Long.MAX_VALUE,
    )

    @StringRes
    fun stopReason(snapshot: TrackingSnapshot, now: Long): Int? = when {
        now < stopAt(snapshot) -> null
        snapshot.unavailableSinceEpochMillis?.let { now - it >= MAX_OUTAGE } == true ->
            R.string.tracking_outage_timeout
        else -> R.string.tracking_arrival_timeout
    }

    @StringRes
    fun recoveryStopReason(ticket: Ticket, saved: TrackingSnapshot?, now: Long): Int? {
        if (saved != null) return stopReason(restore(ticket, saved), now)
        // A process can die between claiming a ticket and saving its first CP response.
        val deadline = ticket.scheduledArrivalEpochMillis?.plus(ARRIVAL_GRACE)
            ?: (ticket.scheduledDepartureEpochMillis ?: ticket.lastAutomationAttemptEpochMillis)?.plus(MAX_EXTENSION)
        return if (deadline != null && now >= deadline) R.string.tracking_arrival_timeout else null
    }

    fun failedTicket(ticket: Ticket, message: String): Ticket = ticket.copy(
        automaticTrackingEnabled = false,
        automationState = TicketAutomationState.FAILED,
        automationMessage = message,
        activationMethod = TicketActivationMethod.NONE,
        activationEpochMillis = null,
        schedulingFingerprint = null,
        completedAtEpochMillis = null,
    )

    fun nextCheckAt(snapshot: TrackingSnapshot, now: Long, attemptStartedAt: Long = now): Long {
        // Count request and processing time toward the interval. Never overlap requests
        // or try to catch up with a burst after a slow response.
        val interval = if (snapshot.dataStale) {
            minOf(snapshot.consecutiveFailures.coerceAtLeast(1) * RETRY_STEP, MAX_RETRY_INTERVAL)
        } else {
            pollInterval(snapshot, now)
        }
        val cooldown = snapshot.retryAtEpochMillis?.takeIf { snapshot.dataStale }
        val next = cooldown?.coerceAtLeast(now + 5_000L)
            ?: (minOf(attemptStartedAt, now) + interval).coerceAtLeast(now)
        return minOf(next, stopAt(snapshot))
    }

    fun pollInterval(snapshot: TrackingSnapshot, now: Long): Long {
        val remaining = when (snapshot.phase) {
            PassengerPhase.BOARDING_SOON, PassengerPhase.APPROACHING_DESTINATION -> return 10_000L
            PassengerPhase.PRE_TRIP, PassengerPhase.APPROACHING_ORIGIN ->
                snapshot.expectedOriginArrivalEpochMillis ?: snapshot.expectedOriginEpochMillis
            PassengerPhase.ON_BOARD -> snapshot.expectedDestinationEpochMillis
            else -> null
        }?.minus(now) ?: return MAX_TRACKING_INTERVAL_MILLIS
        return if (remaining > -2 * MINUTE && remaining <= 10 * MINUTE) 10_000L else MAX_TRACKING_INTERVAL_MILLIS
    }
}
