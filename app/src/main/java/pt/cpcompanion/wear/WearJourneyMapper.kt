package pt.cpcompanion.wear

import pt.cpcompanion.model.MAX_TRACKING_INTERVAL_MILLIS
import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.model.TrainTrip
import pt.cpcompanion.tracking.TrackingPolicy
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearLifecycle
import pt.cpcompanion.wear.shared.WearProtocol
import pt.cpcompanion.wear.shared.WearStop
import pt.cpcompanion.wear.shared.WearUpdate

/** Finished trips only need the final alert, passenger summary and ordering information. */
internal fun WearUpdate.forWearDelivery(): WearUpdate =
    if (lifecycle == WearLifecycle.ENDED && journey != null) {
        copy(journey = journey?.copy(stops = emptyList(), messages = emptyList()))
    } else this

// Allow one normal delivery interval after the retry. Replaying a checkpoint must
// never move this deadline, even when CP has imposed a much longer cooldown.
private fun TrackingSnapshot.retryIndicatorUntil(): Long? {
    if (!dataStale || awaitingFirstFreshData || trackingDeadlineEpochMillis == null) return null
    val retry = TrackingPolicy.nextCheckAt(this, lastAttemptEpochMillis)
        .coerceAtMost(lastAttemptEpochMillis + TrackingPolicy.MAX_RETRY_INTERVAL)
    val expiry = lastSuccessfulFetchEpochMillis + WearProtocol.STALE_AFTER_MILLIS
    return minOf(TrackingPolicy.stopAt(this), maxOf(expiry, retry + MAX_TRACKING_INTERVAL_MILLIS))
}

internal fun TrackingSnapshot.toWearJourney(trip: TrainTrip?, previous: WearJourney?): WearJourney = WearJourney(
    trainNumber = trainNumber,
    serviceLabel = serviceLabel ?: trip?.serviceName ?: previous?.serviceLabel,
    serviceDate = serviceDate,
    phase = phase,
    originName = originName,
    destinationName = destinationName,
    nextStopName = nextStopName,
    scheduledEventEpochMillis = scheduledEventEpochMillis,
    expectedEventEpochMillis = expectedEventEpochMillis,
    scheduledOriginEpochMillis = scheduledOriginEpochMillis,
    expectedOriginEpochMillis = expectedOriginEpochMillis,
    scheduledDestinationEpochMillis = scheduledDestinationEpochMillis,
    expectedDestinationEpochMillis = expectedDestinationEpochMillis,
    delayMinutes = delayMinutes,
    platform = platform,
    carriage = carriage,
    seat = seat,
    progress = progress,
    progressMax = progressMax,
    currentStopIndex = currentStopIndex,
    passengerOriginIndex = passengerOriginIndex,
    passengerDestinationIndex = passengerDestinationIndex,
    lastSuccessfulFetchEpochMillis = lastSuccessfulFetchEpochMillis,
    retryIndicatorUntilEpochMillis = retryIndicatorUntil(),
    dataStale = dataStale,
    eventTimeZoneId = eventTimeZoneId,
    messages = ((trip?.messages ?: previous?.messages.orEmpty()) + listOfNotNull(message)).distinct(),
    stops = trip?.stops?.map {
        WearStop(
            code = it.station.code, name = it.station.name,
            scheduledArrival = it.scheduledArrival, scheduledDeparture = it.scheduledDeparture,
            expectedArrival = it.expectedArrival, expectedDeparture = it.expectedDeparture,
            platform = it.platform, suppressed = it.isSuppressed,
        )
    } ?: previous?.stops.orEmpty(),
)
