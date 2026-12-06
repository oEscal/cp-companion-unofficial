package pt.cpcompanion.model

import kotlinx.serialization.Serializable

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
