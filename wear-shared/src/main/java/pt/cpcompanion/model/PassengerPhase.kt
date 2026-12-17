package pt.cpcompanion.model

import kotlinx.serialization.Serializable

/** Maximum interval for normal phone tracking and foreground watch sync. */
const val MAX_TRACKING_INTERVAL_MILLIS = 30_000L

@Serializable
enum class PassengerPhase {
    PRE_TRIP,
    APPROACHING_ORIGIN,
    BOARDING_SOON,
    ON_BOARD,
    APPROACHING_DESTINATION,
    ARRIVED,
    CANCELLED,
    DATA_UNAVAILABLE,
    STOPPED,
}
