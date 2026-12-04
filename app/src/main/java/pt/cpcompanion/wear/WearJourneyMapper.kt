package pt.cpcompanion.wear

import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.model.TrainTrip
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearStop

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
