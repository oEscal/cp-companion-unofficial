package pt.cpcompanion.domain

import java.time.Instant
import java.time.LocalDate
import pt.cpcompanion.model.TrainTrip

internal fun TrainTrip.isFutureService(now: Instant = Instant.now()): Boolean {
    val date = runCatching { LocalDate.parse(serviceDate) }.getOrNull() ?: return false
    val zone = StationTimeZoneResolver.resolve(stops.firstOrNull()?.station?.code.orEmpty())
    return date.isAfter(now.atZone(zone).toLocalDate())
}

internal fun TrainTrip.withoutFutureLiveData(now: Instant = Instant.now()): TrainTrip {
    if (!isFutureService(now)) return this
    // The timetable response can include the train number's current live run even for a future date.
    return copy(
        status = null,
        overallDelayMinutes = null,
        lastReportedStationCode = null,
        latitude = null,
        longitude = null,
        hasDisruptions = false,
        messages = emptyList(),
        stops = stops.map { stop ->
            stop.copy(
                expectedArrival = null,
                expectedDeparture = null,
                platform = null,
                delayMinutes = null,
                suppressionCode = null,
                suppressionDesignation = null,
            )
        },
    )
}
