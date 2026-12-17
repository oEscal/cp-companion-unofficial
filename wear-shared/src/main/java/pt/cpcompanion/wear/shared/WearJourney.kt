package pt.cpcompanion.wear.shared

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import pt.cpcompanion.model.MAX_TRACKING_INTERVAL_MILLIS
import pt.cpcompanion.model.PassengerPhase

object WearProtocol {
    const val VERSION = 1
    const val JOURNEY_PREFIX = "/cp-companion/journey/"
    const val REQUEST_SYNC = "/cp-companion/request-sync"
    const val PHONE_CAPABILITY = "cp_companion_phone"
    const val WATCH_CAPABILITY = "cp_companion_watch"
    const val JOURNEY_BRIDGE_TAG = "cp_companion_journey"
    const val PAYLOAD_KEY = "journey"
    const val ASSET_KEY = "journey_asset"
    const val MAX_PAYLOAD_BYTES = 1_048_576
    const val STALE_AFTER_MILLIS = 120_000L
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun validTicketId(id: String): Boolean = id.length == 36 &&
        runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    fun path(ticketId: String): String {
        require(validTicketId(ticketId))
        return JOURNEY_PREFIX + ticketId
    }

    fun ticketId(path: String?): String? = path?.takeIf { it.startsWith(JOURNEY_PREFIX) }
        ?.removePrefix(JOURNEY_PREFIX)?.takeIf(::validTicketId)

    fun encode(update: WearUpdate): ByteArray = json.encodeToString(update).toByteArray(Charsets.UTF_8)

    fun decode(bytes: ByteArray, expectedTicketId: String): WearUpdate? {
        if (bytes.size > MAX_PAYLOAD_BYTES) return null
        return runCatching { json.decodeFromString<WearUpdate>(bytes.toString(Charsets.UTF_8)) }
            .getOrNull()?.takeIf {
                it.schemaVersion == VERSION && validTicketId(it.ticketId) &&
                    it.ticketId == expectedTicketId && it.revision > 0 && it.sessionId.isNotBlank() &&
                    ((it.lifecycle == WearLifecycle.REMOVED && it.journey == null) ||
                        (it.lifecycle != WearLifecycle.REMOVED && it.journey != null))
            }
    }
}

@Serializable
enum class WearLifecycle { ACTIVE, ENDED, REMOVED }

@Serializable
data class WearAlert(val id: String, val phase: PassengerPhase, val createdAtEpochMillis: Long)

@Serializable
data class WearStop(
    val code: String,
    val name: String,
    val scheduledArrival: String? = null,
    val scheduledDeparture: String? = null,
    val expectedArrival: String? = null,
    val expectedDeparture: String? = null,
    val platform: String? = null,
    val suppressed: Boolean = false,
)

@Serializable
data class WearJourney(
    val trainNumber: String,
    val serviceLabel: String? = null,
    val serviceDate: String,
    val phase: PassengerPhase,
    val originName: String,
    val destinationName: String,
    val nextStopName: String? = null,
    val scheduledEventEpochMillis: Long? = null,
    val expectedEventEpochMillis: Long? = null,
    val scheduledOriginEpochMillis: Long? = null,
    val expectedOriginEpochMillis: Long? = null,
    val scheduledDestinationEpochMillis: Long? = null,
    val expectedDestinationEpochMillis: Long? = null,
    val delayMinutes: Int? = null,
    val platform: String? = null,
    val carriage: String? = null,
    val seat: String? = null,
    val progress: Int = 0,
    val progressMax: Int = 1000,
    val currentStopIndex: Int? = null,
    val passengerOriginIndex: Int? = null,
    val passengerDestinationIndex: Int? = null,
    val lastSuccessfulFetchEpochMillis: Long,
    val dataStale: Boolean = false,
    val eventTimeZoneId: String = "Europe/Lisbon",
    val messages: List<String> = emptyList(),
    val stops: List<WearStop> = emptyList(),
    // Only the static indicator can outlast the CP result during confirmed phone retries.
    val retryIndicatorUntilEpochMillis: Long? = null,
) {
    fun isStale(now: Long): Boolean = dataStale ||
        now - lastSuccessfulFetchEpochMillis >= WearProtocol.STALE_AFTER_MILLIS

    /** A retry never refreshes the countdown, timing data or alerts. */
    fun ongoingUntil(now: Long): Long? = when (phase) {
        PassengerPhase.PRE_TRIP, PassengerPhase.APPROACHING_ORIGIN, PassengerPhase.BOARDING_SOON,
        PassengerPhase.ON_BOARD, PassengerPhase.APPROACHING_DESTINATION -> {
            val expiry = lastSuccessfulFetchEpochMillis + WearProtocol.STALE_AFTER_MILLIS
            val deadline = if (dataStale) retryIndicatorUntilEpochMillis ?: expiry else expiry
            deadline.takeIf { it > now }
        }
        else -> null
    }

    fun showsSeat(now: Long): Boolean = BoardingDisplay.showsSeat(phase, expectedOriginEpochMillis, now)
}

@Serializable
data class WearUpdate(
    val schemaVersion: Int = WearProtocol.VERSION,
    val ticketId: String,
    val sessionId: String,
    val revision: Long,
    val lifecycle: WearLifecycle,
    val journey: WearJourney? = null,
    val alert: WearAlert? = null,
)

/** Recovering a terminal snapshot belongs to its original session, not a new arrival alert. */
fun nextWearUpdate(previous: WearUpdate?, ticketId: String, journey: WearJourney, allowAlert: Boolean, now: Long, newSessionId: String): WearUpdate {
    val terminal = journey.phase in setOf(PassengerPhase.ARRIVED, PassengerPhase.CANCELLED, PassengerPhase.STOPPED)
    val session = previous?.takeIf { it.lifecycle == WearLifecycle.ACTIVE || terminal }?.sessionId ?: newSessionId
    val revision = maxOf(now, (previous?.revision ?: 0L) + 1)
    // Recovery can load a phase without emitting its event; the next fresh result must still alert.
    val alert = if (allowAlert && !journey.isStale(now) && journey.phase.isWearAlertPhase() &&
        (previous?.sessionId != session || previous.journey?.phase != journey.phase || previous.alert?.phase != journey.phase)
    ) WearAlert("$session:$revision:${journey.phase}", journey.phase, now)
    else previous?.alert?.takeIf { previous.sessionId == session }
    return WearUpdate(ticketId = ticketId, sessionId = session, revision = revision,
        lifecycle = if (terminal) WearLifecycle.ENDED else WearLifecycle.ACTIVE, journey = journey, alert = alert)
}

@Serializable
data class WatchEntry(
    val update: WearUpdate,
    val dismissedSessionId: String? = null,
    val handledAlertId: String? = null,
) {
    val dismissed: Boolean get() = dismissedSessionId == update.sessionId
}

/** Keep only ordering/dismissal metadata after tracking ends, so old deliveries cannot restore it. */
fun WatchEntry.withoutFinishedJourney(): WatchEntry = if (update.lifecycle == WearLifecycle.ACTIVE) this
else copy(update = update.copy(journey = null, alert = null))

data class WatchChange(val entry: WatchEntry, val alert: WearAlert?, val notificationEntry: WatchEntry = entry)

/**
 * Persist before notifying. Finished journey details are used only for the final notification.
 * A sync is silent for an unknown journey, but must deliver a new, fresh event for a known
 * journey: polling can beat the live listener to the same revision.
 */
fun reduceWatchUpdate(previous: WatchEntry?, update: WearUpdate, now: Long, liveDelivery: Boolean): WatchChange? {
    if (previous != null && update.revision <= previous.update.revision) return null
    val entry = WatchEntry(
        update = update,
        dismissedSessionId = previous?.dismissedSessionId?.takeIf { it == update.sessionId },
        handledAlertId = update.alert?.id ?: previous?.handledAlertId,
    )
    val alert = update.alert?.takeIf {
        (liveDelivery || previous != null) && !entry.dismissed && it.id != previous?.handledAlertId &&
            update.lifecycle != WearLifecycle.REMOVED && update.journey?.isStale(now) == false &&
            now - it.createdAtEpochMillis in 0 until WearProtocol.STALE_AFTER_MILLIS
    }
    return WatchChange(entry.withoutFinishedJourney(), alert, notificationEntry = entry)
}

fun PassengerPhase.isWearAlertPhase(): Boolean = this in setOf(
    PassengerPhase.BOARDING_SOON, PassengerPhase.ON_BOARD, PassengerPhase.APPROACHING_DESTINATION,
    PassengerPhase.ARRIVED, PassengerPhase.CANCELLED,
)

fun isUserDismissal(notificationExpiry: Long, now: Long): Boolean = notificationExpiry == 0L || now < notificationExpiry

/** Match the phone's progress granularity and heartbeat only journeys that are still active. */
fun shouldPublishWearUpdate(previous: WearUpdate?, update: WearUpdate, nextPollAt: Long): Boolean {
    fun comparable(journey: WearJourney?): WearJourney? = journey?.copy(
        lastSuccessfulFetchEpochMillis = 0, progress = journey.progress / 10,
    )
    val changed = previous == null || previous.schemaVersion != update.schemaVersion ||
        previous.ticketId != update.ticketId || previous.sessionId != update.sessionId ||
        previous.lifecycle != update.lifecycle || previous.alert != update.alert ||
        comparable(previous.journey) != comparable(update.journey)
    if (changed) return true
    if (update.lifecycle != WearLifecycle.ACTIVE) return false
    // Only coalesce a newer reading if another poll is due within the refresh budget.
    // A resync or delayed delivery of the previous result cannot reset its fetch time.
    val publishedFetch = previous.journey?.lastSuccessfulFetchEpochMillis ?: return false
    val currentFetch = update.journey?.lastSuccessfulFetchEpochMillis ?: return false
    return currentFetch > publishedFetch && nextPollAt > publishedFetch + MAX_TRACKING_INTERVAL_MILLIS
}
