package pt.cpcompanion.wear.shared

import pt.cpcompanion.model.PassengerPhase

/** The phone chip and watch use the same passenger boarding window, including station dwell. */
object BoardingDisplay {
    const val DEPARTURE_MARGIN_MILLIS = 3 * 60_000L

    fun showsSeat(phase: PassengerPhase, departureEpochMillis: Long?, nowEpochMillis: Long): Boolean =
        phase == PassengerPhase.BOARDING_SOON ||
            (phase == PassengerPhase.ON_BOARD && departureEpochMillis != null &&
                nowEpochMillis in (departureEpochMillis - DEPARTURE_MARGIN_MILLIS)..
                    (departureEpochMillis + DEPARTURE_MARGIN_MILLIS))
}
