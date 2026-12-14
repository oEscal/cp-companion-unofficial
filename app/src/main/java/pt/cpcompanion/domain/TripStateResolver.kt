package pt.cpcompanion.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import pt.cpcompanion.model.ExpectedTimeSource
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TrackingFailureCategory
import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.model.TrainStop
import pt.cpcompanion.model.TrainTrip

class TripResolutionException(message: String) : IllegalArgumentException(message)

class TripStateResolver {
    fun resolve(
        ticket: Ticket,
        trip: TrainTrip,
        now: Instant = Instant.now(),
        previousSnapshot: TrackingSnapshot? = null,
    ): TrackingSnapshot {
        if (ticket.trainNumber != trip.trainNumber) {
            throw TripResolutionException("Ticket and trip train numbers do not match")
        }
        val previousDelayAt = previousSnapshot
            ?.takeIf {
                it.ticketId == ticket.id &&
                    it.trainNumber == ticket.trainNumber &&
                    it.serviceDate == ticket.serviceDate
            }
            ?.let { it.delayObservedAtEpochMillis ?: it.lastSuccessfulFetchEpochMillis }

        val retainedDelayMinutes = previousSnapshot
            ?.delayMinutes
            ?.takeIf {
                previousDelayAt != null &&
                    now.toEpochMilli() - previousDelayAt in 0L..RETAINED_DELAY_MAX_AGE.toMillis()
            }

        val resolved = resolveStops(
            trip = trip,
            retainedDelayMinutes = retainedDelayMinutes,
        )
        val originIndex = resolved.indexOfFirst { it.source.station.code == ticket.originStationCode }
        val destinationIndex = resolved.indexOfFirst { it.source.station.code == ticket.destinationStationCode }
        if (originIndex < 0 || destinationIndex < 0) {
            throw TripResolutionException("The passenger stations are not present in this train trip")
        }
        if (originIndex >= destinationIndex) {
            throw TripResolutionException("The passenger destination must follow the origin")
        }

        val origin = resolved[originIndex]
        val destination = resolved[destinationIndex]
        val originBoardingScheduled = origin.scheduledDeparture ?: origin.scheduledArrival
        val originBoardingExpected = origin.expectedDeparture ?: origin.expectedArrival
        // At an intermediate station passengers need the arrival countdown, but activation is based on departure.
        val originEventScheduled = origin.scheduledArrival ?: origin.scheduledDeparture
        val originEventExpected = origin.expectedArrival ?: origin.expectedDeparture
        val destinationScheduled = destination.scheduledArrival ?: destination.scheduledDeparture
        val destinationExpected = destination.expectedArrival ?: destination.expectedDeparture

        val lastReportedIndex = trip.lastReportedStationCode?.let { code ->
            resolved.indexOfLast { it.source.station.code == code }.takeIf { it >= 0 }
        }
        val inferredIndex = resolved.indexOfLast { stop ->
            val event = stop.expectedDeparture ?: stop.expectedArrival ?: stop.scheduledDeparture ?: stop.scheduledArrival
            event?.toInstant()?.let { !it.isAfter(now) } == true
        }
        val currentIndex = maxOf(lastReportedIndex ?: -1, inferredIndex).coerceAtLeast(originIndex - 1)
        val durationToOrigin = originEventExpected?.let { Duration.between(now, it.toInstant()) }
        val minutesToDestination = destinationExpected?.let { Duration.between(now, it.toInstant()).toMinutes() }

        val serviceCancelled = trip.status.isTerminalCancellation()
        val originSuppressed = origin.source.isSuppressed
        val destinationSuppressed = destination.source.isSuppressed
        val intermediateSuppressed = resolved.subList(originIndex + 1, destinationIndex)
            .filter { it.source.isSuppressed }
        val cancelled = serviceCancelled || originSuppressed || destinationSuppressed
        val statusArrived = trip.status.isTerminalArrival()
        val destinationPassed = lastReportedIndex != null && lastReportedIndex >= destinationIndex
        val destinationTimeSource = destination.arrivalSource.ifUnknown(destination.departureSource)
        val reliableExpectedArrivalPassed = !trip.dataStale &&
            when (destinationTimeSource) {
                ExpectedTimeSource.OBSERVED, ExpectedTimeSource.CALCULATED_FROM_STOP_DELAY -> true
                ExpectedTimeSource.CALCULATED_FROM_TRAIN_DELAY -> trip.overallDelayMinutes != null
                else -> false
            } && destinationExpected?.let {
                now.isAfter(it.toInstant().plus(ARRIVAL_TIME_FALLBACK_GRACE))
            } == true
        val passengerHasDeparted = currentIndex >= originIndex ||
            originBoardingExpected?.let { !now.isBefore(it.toInstant()) } == true
        val boardingSoon = originEventExpected != null &&
            durationToOrigin != null &&
            durationToOrigin <= Duration.ofMinutes(5) &&
            // Keep the boarding phase after ETA until the train's departure is due.
            (!durationToOrigin.isNegative ||
                originBoardingExpected?.let { now.isBefore(it.toInstant()) } == true)

        val phase = when {
            trip.dataStale && (cancelled || statusArrived || destinationPassed) -> PassengerPhase.DATA_UNAVAILABLE
            cancelled -> PassengerPhase.CANCELLED
            statusArrived || destinationPassed || reliableExpectedArrivalPassed -> PassengerPhase.ARRIVED
            boardingSoon -> PassengerPhase.BOARDING_SOON
            originEventExpected != null && durationToOrigin != null && durationToOrigin > Duration.ofMinutes(60) ->
                PassengerPhase.PRE_TRIP
            originEventExpected != null && now.isBefore(originEventExpected.toInstant()) ->
                PassengerPhase.APPROACHING_ORIGIN
            destinationExpected != null && now.isBefore(destinationExpected.toInstant()) &&
                (minutesToDestination ?: Long.MAX_VALUE) <= 10 -> PassengerPhase.APPROACHING_DESTINATION
            passengerHasDeparted -> PassengerPhase.ON_BOARD
            else -> PassengerPhase.APPROACHING_ORIGIN
        }

        val nextStopIndex = (currentIndex + 1).coerceIn(originIndex, destinationIndex)
        val event = when (phase) {
            PassengerPhase.PRE_TRIP,
            PassengerPhase.APPROACHING_ORIGIN,
            PassengerPhase.BOARDING_SOON -> EventTime(originEventScheduled, originEventExpected, origin.arrivalSource.ifUnknown(origin.departureSource))
            PassengerPhase.ON_BOARD,
            PassengerPhase.APPROACHING_DESTINATION -> EventTime(destinationScheduled, destinationExpected, destination.arrivalSource.ifUnknown(destination.departureSource))
            else -> EventTime(null, null, ExpectedTimeSource.UNKNOWN)
        }

        val reportedDelay = when (phase) {
            PassengerPhase.PRE_TRIP,
            PassengerPhase.APPROACHING_ORIGIN,
            PassengerPhase.BOARDING_SOON ->
                origin.source.delayMinutes ?: trip.overallDelayMinutes

            else ->
                destination.source.delayMinutes ?: trip.overallDelayMinutes
        }
        val waitingForBoarding = phase in setOf(
            PassengerPhase.PRE_TRIP,
            PassengerPhase.APPROACHING_ORIGIN,
            PassengerPhase.BOARDING_SOON,
        )
        val trackingApproachLeg = waitingForBoarding && originIndex > 0
        val trackStartIndex = if (trackingApproachLeg) 0 else originIndex
        val trackEndIndex = if (trackingApproachLeg) originIndex else destinationIndex
        val trackedStops = buildList {
            add(resolved[trackStartIndex])
            resolved.subList(trackStartIndex + 1, trackEndIndex)
                .filterNot { it.source.isSuppressed }
                .forEach(::add)
            add(resolved[trackEndIndex])
        }
        val stopPositions = stopPositionsAlongRoute(trackedStops)
        val trackedLastReportedIndex = trip.lastReportedStationCode?.let { code ->
            trackedStops.indexOfLast { it.source.station.code == code }.takeIf { it >= 0 }
        }
        val progress = when {
            phase == PassengerPhase.ARRIVED -> PROGRESS_MAX
            waitingForBoarding && !trackingApproachLeg -> 0
            trackingApproachLeg && phase == PassengerPhase.BOARDING_SOON &&
                originEventExpected?.let { !now.isBefore(it.toInstant()) } == true -> PROGRESS_MAX
            else -> routeProgress(
                stops = trackedStops,
                stopPositions = stopPositions,
                now = now,
                lastReportedIndex = trackedLastReportedIndex,
            )
        }
        val progressMarkers = if (stopPositions.size > 2) {
            stopPositions.subList(1, stopPositions.lastIndex)
        } else {
            emptyList()
        }

        val disruptionMessage = when {
            serviceCancelled -> trip.messages.firstOrNull() ?: "The train service is cancelled"
            originSuppressed -> "The passenger origin stop is suppressed"
            destinationSuppressed -> "The passenger destination stop is suppressed"
            intermediateSuppressed.isNotEmpty() -> {
                val names = intermediateSuppressed.joinToString { it.source.station.name }
                "The train will skip: $names"
            }
            trip.hasDisruptions -> trip.messages.firstOrNull() ?: "CP reports a service disruption"
            else -> trip.messages.firstOrNull()
        }
        val staleMessage = trip.cooldownUntilEpochMillis?.let {
            "Rate limited; showing the last live data and retrying at ${formatTime(it)}"
        }

        return TrackingSnapshot(
            ticketId = ticket.id,
            trainNumber = ticket.trainNumber,
            serviceLabel = trip.serviceName ?: ticket.serviceLabel,
            serviceDate = ticket.serviceDate,
            phase = phase,
            originName = ticket.originName ?: origin.source.station.name,
            destinationName = ticket.destinationName ?: destination.source.station.name,
            nextStopName = trip.stops.getOrNull(nextStopIndex)?.station?.name,
            lastReportedStationName = lastReportedIndex?.let { trip.stops.getOrNull(it)?.station?.name },
            scheduledEventEpochMillis = event.scheduled?.toInstant()?.toEpochMilli(),
            expectedEventEpochMillis = event.expected?.toInstant()?.toEpochMilli(),
            scheduledOriginEpochMillis = originBoardingScheduled?.toInstant()?.toEpochMilli(),
            expectedOriginEpochMillis = originBoardingExpected?.toInstant()?.toEpochMilli(),
            expectedOriginArrivalEpochMillis = originEventExpected?.toInstant()?.toEpochMilli(),
            scheduledDestinationEpochMillis = destinationScheduled?.toInstant()?.toEpochMilli(),
            expectedDestinationEpochMillis = destinationExpected?.toInstant()?.toEpochMilli(),
            delayMinutes = reportedDelay ?: retainedDelayMinutes,
            delayObservedAtEpochMillis = when {
                reportedDelay != null -> trip.fetchedAtEpochMillis
                retainedDelayMinutes != null -> previousDelayAt
                else -> null
            },
            platform = when (phase) {
                PassengerPhase.PRE_TRIP,
                PassengerPhase.APPROACHING_ORIGIN,
                PassengerPhase.BOARDING_SOON,
                // Retain the boarding platform for the immediate "board now" alert.
                PassengerPhase.ON_BOARD -> origin.source.platform
                else -> destination.source.platform
            },
            carriage = ticket.carriage,
            seat = ticket.seat,
            progress = progress,
            progressMarkers = progressMarkers,
            message = disruptionMessage ?: staleMessage,
            lastSuccessfulFetchEpochMillis = trip.fetchedAtEpochMillis,
            lastAttemptEpochMillis = if (trip.dataStale) now.toEpochMilli() else trip.fetchedAtEpochMillis,
            updatedAtEpochMillis = trip.fetchedAtEpochMillis,
            consecutiveFailures = 0,
            dataStale = trip.dataStale,
            expectedTimeSource = event.source,
            failureCategory = if (trip.dataStale) TrackingFailureCategory.RATE_LIMITED else TrackingFailureCategory.NONE,
            retryAtEpochMillis = trip.cooldownUntilEpochMillis,
            currentStopIndex = currentIndex.takeIf { it >= 0 },
            passengerOriginIndex = originIndex,
            passengerDestinationIndex = destinationIndex,
            eventTimeZoneId = when (phase) {
                PassengerPhase.ON_BOARD,
                PassengerPhase.APPROACHING_DESTINATION,
                PassengerPhase.ARRIVED -> destinationExpected?.zone?.id
                    ?: destinationScheduled?.zone?.id
                    ?: StationTimeZoneResolver.resolve(destination.source.station.code).id
                else -> originEventExpected?.zone?.id
                    ?: originEventScheduled?.zone?.id
                    ?: StationTimeZoneResolver.resolve(origin.source.station.code).id
            },
            serviceHeartbeatEpochMillis = System.currentTimeMillis(),
        )
    }

    fun unavailable(
        previous: TrackingSnapshot,
        failures: Int,
        category: TrackingFailureCategory = TrackingFailureCategory.UNKNOWN_TRANSIENT,
        message: String? = null,
        retryAtEpochMillis: Long? = null,
    ): TrackingSnapshot = previous.copy(
        // Preserve the passenger phase so recovery does not re-fire phase alerts.
        consecutiveFailures = failures,
        dataStale = true,
        lastAttemptEpochMillis = System.currentTimeMillis(),
        failureCategory = category,
        message = message ?: previous.message,
        retryAtEpochMillis = retryAtEpochMillis,
        serviceHeartbeatEpochMillis = System.currentTimeMillis(),
    )

    /**
     * Maps every stop along the tracked route span onto 0..PROGRESS_MAX, with
     * index 0 anchored at 0 and the final stop anchored at PROGRESS_MAX.
     *
     * Prefers cumulative geographic distance when valid coordinates are present
     * for every stop on the tracked leg, falls back to timetable duration, and
     * finally to even route-order spacing.
     */
    private fun stopPositionsAlongRoute(stops: List<ResolvedStop>): List<Int> {
        if (stops.size <= 1) return listOf(0)
        if (stops.size == 2) return listOf(0, PROGRESS_MAX)

        val fractions = routeFractionsByDistance(stops)
            ?: routeFractionsByTime(stops)
            ?: List(stops.size) { index -> index.toDouble() / stops.lastIndex.toDouble() }

        val intermediateCount = stops.size - 2
        var previous = 0
        val intermediate = (1..intermediateCount).map { index ->
            val remainingAfter = intermediateCount - index
            val raw = (fractions[index].coerceIn(0.0, 1.0) * PROGRESS_MAX).roundToInt()
            val position = raw
                .coerceAtLeast(previous + 1)
                .coerceAtMost(PROGRESS_MAX - 1 - remainingAfter)
            previous = position
            position
        }

        return buildList(stops.size) {
            add(0)
            addAll(intermediate)
            add(PROGRESS_MAX)
        }
    }

    private fun routeFractionsByDistance(stops: List<ResolvedStop>): List<Double>? {
        if (stops.any { !it.source.hasValidCoordinates() }) return null

        val cumulative = DoubleArray(stops.size)
        for (index in 1 until stops.size) {
            val previous = stops[index - 1].source
            val current = stops[index].source
            cumulative[index] = cumulative[index - 1] + haversineMeters(
                lat1 = requireNotNull(previous.latitude),
                lon1 = requireNotNull(previous.longitude),
                lat2 = requireNotNull(current.latitude),
                lon2 = requireNotNull(current.longitude),
            )
        }
        val totalDistance = cumulative.last()
        if (totalDistance <= 0.0 || !totalDistance.isFinite()) return null

        return cumulative.map { distance -> (distance / totalDistance).coerceIn(0.0, 1.0) }
    }

    private fun routeFractionsByTime(stops: List<ResolvedStop>): List<Double>? {
        val start = stops.first().departureInstant() ?: return null
        val end = stops.last().arrivalInstant() ?: return null
        if (!end.isAfter(start)) return null

        val totalMillis = Duration.between(start, end).toMillis().toDouble()
        val raw = arrayOfNulls<Double>(stops.size)
        raw[0] = 0.0
        raw[stops.lastIndex] = 1.0

        for (index in 1 until stops.lastIndex) {
            val stopInstant = stops[index].stopInstant()
            if (stopInstant != null) {
                val elapsed = Duration.between(start, stopInstant).toMillis().coerceIn(0L, totalMillis.toLong())
                raw[index] = elapsed.toDouble() / totalMillis
            }
        }

        val fractions = DoubleArray(stops.size)
        var lastKnownIndex = 0
        for (index in 0 until stops.size) {
            val known = raw[index]
            if (known != null) {
                val clampedKnown = if (index == 0) 0.0 else maxOf(fractions[lastKnownIndex], known)
                if (index > lastKnownIndex + 1) {
                    val leftValue = fractions[lastKnownIndex]
                    val span = (index - lastKnownIndex).toDouble()
                    for (gapIndex in (lastKnownIndex + 1) until index) {
                        val ratio = (gapIndex - lastKnownIndex).toDouble() / span
                        fractions[gapIndex] = leftValue + ratio * (clampedKnown - leftValue)
                    }
                }
                fractions[index] = clampedKnown
                lastKnownIndex = index
            }
        }
        fractions[stops.lastIndex] = 1.0
        return fractions.toList()
    }

    /**
     * Interpolates current progress along the same 0..PROGRESS_MAX coordinate
     * system used for [stopPositions] so the moving tracker icon stays aligned
     * with every stop marker.
     */
    private fun routeProgress(
        stops: List<ResolvedStop>,
        stopPositions: List<Int>,
        now: Instant,
        lastReportedIndex: Int?,
    ): Int {
        val reportedPosition = lastReportedIndex
            ?.takeIf { it in stopPositions.indices }
            ?.let { stopPositions[it] }
            ?: 0

        if (stops.size < 2 || stopPositions.size != stops.size) {
            return reportedPosition.coerceIn(0, PROGRESS_MAX)
        }

        val arrivals = stops.mapIndexed { index, stop ->
            if (index == 0) stop.arrivalInstant() ?: stop.departureInstant()
            else stop.arrivalInstant()
        }
        val departures = stops.mapIndexed { index, stop ->
            if (index == stops.lastIndex) stop.departureInstant() ?: stop.arrivalInstant()
            else stop.departureInstant()
        }

        // If the train is currently dwelling at a stop, pin progress to that stop.
        for (index in stops.indices) {
            val arrival = arrivals[index]
            val departure = departures[index]
            if (arrival != null && departure != null && !now.isBefore(arrival) && !now.isAfter(departure)) {
                return maxOf(stopPositions[index], reportedPosition).coerceIn(0, PROGRESS_MAX)
            }
        }

        var leftIndex: Int? = null
        var leftInstant: Instant? = null
        for (index in stops.indices) {
            val candidate = departures[index] ?: arrivals[index] ?: continue
            if (!candidate.isAfter(now)) {
                leftIndex = index
                leftInstant = candidate
            }
        }

        if (leftIndex == null || leftInstant == null) {
            return reportedPosition.coerceIn(0, PROGRESS_MAX)
        }
        if (leftIndex == stops.lastIndex) {
            return PROGRESS_MAX
        }

        var rightIndex: Int? = null
        var rightInstant: Instant? = null
        for (index in (leftIndex + 1) until stops.size) {
            val candidate = arrivals[index] ?: departures[index] ?: continue
            if (!candidate.isBefore(now)) {
                rightIndex = index
                rightInstant = candidate
                break
            }
        }

        if (rightIndex == null || rightInstant == null) {
            return PROGRESS_MAX
        }

        val interpolated = if (rightInstant.isAfter(leftInstant)) {
            val legDuration = Duration.between(leftInstant, rightInstant).toMillis().toDouble()
            val legElapsed = Duration.between(leftInstant, now).toMillis().coerceIn(0L, legDuration.toLong()).toDouble()
            val fraction = legElapsed / legDuration
            (stopPositions[leftIndex] + fraction * (stopPositions[rightIndex] - stopPositions[leftIndex])).roundToInt()
        } else {
            stopPositions[leftIndex]
        }

        return maxOf(interpolated, reportedPosition).coerceIn(0, PROGRESS_MAX)
    }

    private fun ResolvedStop.arrivalInstant(): Instant? =
        (expectedArrival ?: scheduledArrival ?: expectedDeparture ?: scheduledDeparture)?.toInstant()

    private fun ResolvedStop.departureInstant(): Instant? =
        (expectedDeparture ?: scheduledDeparture ?: expectedArrival ?: scheduledArrival)?.toInstant()

    private fun ResolvedStop.stopInstant(): Instant? =
        (expectedArrival ?: expectedDeparture ?: scheduledArrival ?: scheduledDeparture)?.toInstant()

    private fun TrainStop.hasValidCoordinates(): Boolean {
        val lat = latitude ?: return false
        val lon = longitude ?: return false
        if (!lat.isFinite() || !lon.isFinite()) return false
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
        return lat != 0.0 || lon != 0.0
    }

    private fun haversineMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val radLat1 = Math.toRadians(lat1)
        val radLat2 = Math.toRadians(lat2)
        val sinHalfLat = sin(dLat / 2.0)
        val sinHalfLon = sin(dLon / 2.0)
        val a = sinHalfLat * sinHalfLat +
            cos(radLat1) * cos(radLat2) * sinHalfLon * sinHalfLon
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_METERS * c
    }

    private fun resolveStops(
        trip: TrainTrip,
        retainedDelayMinutes: Int?,
    ): List<ResolvedStop> {
        val serviceDate = LocalDate.parse(trip.serviceDate)
        var previous: Instant? = null
        return trip.stops.map { stop ->
            val zone = StationTimeZoneResolver.resolve(stop.station.code)
            val scheduledArrival = resolve(stop.scheduledArrival, serviceDate, zone, previous)
            previous = maxInstant(previous, scheduledArrival?.toInstant())
            val scheduledDeparture = resolve(stop.scheduledDeparture, serviceDate, zone, previous)
            previous = maxInstant(previous, scheduledDeparture?.toInstant())
            val arrival = expected(
                stop.expectedArrival,
                scheduledArrival,
                stop.delayMinutes,
                trip.overallDelayMinutes ?: retainedDelayMinutes,
                serviceDate,
                zone,
            )
            val departure = expected(
                stop.expectedDeparture,
                scheduledDeparture,
                stop.delayMinutes,
                trip.overallDelayMinutes ?: retainedDelayMinutes,
                serviceDate,
                zone,
            )
            ResolvedStop(
                source = stop,
                scheduledArrival = scheduledArrival,
                scheduledDeparture = scheduledDeparture,
                expectedArrival = arrival.time,
                expectedDeparture = departure.time,
                arrivalSource = arrival.source,
                departureSource = departure.source,
            )
        }
    }

    private fun expected(
        text: String?,
        scheduled: ZonedDateTime?,
        stopDelay: Int?,
        overallDelay: Int?,
        date: LocalDate,
        zone: ZoneId,
    ): ResolvedExpected {
        /*
        * Priority 1: use the ETA/ETD explicitly supplied by CP.
        */
        alignExpected(text, scheduled, date, zone)?.let { observed ->
            return ResolvedExpected(
                observed,
                ExpectedTimeSource.OBSERVED,
            )
        }

        if (scheduled == null) {
            return ResolvedExpected(
                null,
                ExpectedTimeSource.UNKNOWN,
            )
        }

        /*
        * Priority 2: use a meaningful stop-specific delay.
        *
        * CP can occasionally return zero for a stop while the train still has
        * a positive overall delay. In that case the overall delay is a better
        * fallback than reverting to the scheduled time.
        */
        if (
            stopDelay != null &&
            (stopDelay != 0 || overallDelay == null)
        ) {
            return ResolvedExpected(
                scheduled.plusMinutes(stopDelay.toLong()),
                ExpectedTimeSource.CALCULATED_FROM_STOP_DELAY,
            )
        }

        /*
        * Priority 3: calculate ETA/ETD from the train's overall delay.
        */
        if (overallDelay != null) {
            return ResolvedExpected(
                scheduled.plusMinutes(overallDelay.toLong()),
                ExpectedTimeSource.CALCULATED_FROM_TRAIN_DELAY,
            )
        }

        /*
        * Priority 4: no live delay information is available.
        */
        return ResolvedExpected(
            scheduled,
            ExpectedTimeSource.SCHEDULED_ONLY,
        )
    }

    private fun resolve(text: String?, date: LocalDate, zone: ZoneId, previous: Instant?): ZonedDateTime? {
        val time = parseTime(text) ?: return null
        var candidate = LocalDateTime.of(date, time).atZone(zone)
        while (previous != null && candidate.toInstant().isBefore(previous.minus(Duration.ofHours(2)))) {
            candidate = candidate.plusDays(1)
        }
        return candidate
    }

    private fun alignExpected(text: String?, scheduled: ZonedDateTime?, date: LocalDate, zone: ZoneId): ZonedDateTime? {
        val time = parseTime(text) ?: return null
        var candidate = LocalDateTime.of(scheduled?.toLocalDate() ?: date, time).atZone(zone)
        if (scheduled != null) {
            while (candidate.toInstant().isBefore(scheduled.toInstant().minus(Duration.ofHours(12)))) candidate = candidate.plusDays(1)
            while (candidate.toInstant().isAfter(scheduled.toInstant().plus(Duration.ofHours(12)))) candidate = candidate.minusDays(1)
        }
        return candidate
    }

    private fun parseTime(value: String?): LocalTime? = value
        ?.trim()
        ?.takeIf { it.matches(Regex("\\d{1,2}:\\d{2}")) }
        ?.let { runCatching { LocalTime.parse(it.padStart(5, '0')) }.getOrNull() }

    private fun maxInstant(a: Instant?, b: Instant?): Instant? = when {
        a == null -> b
        b == null -> a
        a.isAfter(b) -> a
        else -> b
    }

    private fun String?.isTerminalCancellation(): Boolean {
        val value = this?.lowercase().orEmpty()
        return listOf("cancel", "cancelado", "cancelada", "suprimido", "suppressed").any(value::contains)
    }

    private fun String?.isTerminalArrival(): Boolean {
        val value = this?.lowercase().orEmpty()
        return listOf("arrived", "completed", "terminado", "finalizado").any(value::contains)
    }

    private fun formatTime(epochMillis: Long): String = DateTimeFormatter.ofPattern("HH:mm")
        .format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))

    private fun ExpectedTimeSource.ifUnknown(other: ExpectedTimeSource): ExpectedTimeSource =
        if (this == ExpectedTimeSource.UNKNOWN) other else this

    private companion object {
        const val PROGRESS_MAX = 1000
        const val EARTH_RADIUS_METERS = 6_371_000.0
        val ARRIVAL_TIME_FALLBACK_GRACE: Duration = Duration.ofMinutes(20)
        val RETAINED_DELAY_MAX_AGE: Duration = Duration.ofMinutes(5)
    }

    private data class EventTime(
        val scheduled: ZonedDateTime?,
        val expected: ZonedDateTime?,
        val source: ExpectedTimeSource,
    )

    private data class ResolvedExpected(
        val time: ZonedDateTime?,
        val source: ExpectedTimeSource,
    )

    private data class ResolvedStop(
        val source: TrainStop,
        val scheduledArrival: ZonedDateTime?,
        val scheduledDeparture: ZonedDateTime?,
        val expectedArrival: ZonedDateTime?,
        val expectedDeparture: ZonedDateTime?,
        val arrivalSource: ExpectedTimeSource,
        val departureSource: ExpectedTimeSource,
    )
}
