package pt.cpcompanion.wear

import java.text.Normalizer
import java.util.Locale
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WearJourney

internal fun WearJourney.trainHeadingText(): String {
    val label = serviceLabel?.trim()?.takeIf(String::isNotEmpty)
    val normalized = label?.let { Normalizer.normalize(it, Normalizer.Form.NFD) }
        ?.replace(Regex("\\p{M}+"), "")?.lowercase(Locale.ROOT)?.replace(Regex("[^a-z0-9]"), "")
    val shortLabel = when {
        normalized in setOf("ap", "alfa") || normalized?.startsWith("alfapendular") == true -> "AP"
        normalized == "ic" || normalized?.startsWith("intercidades") == true || normalized == "intercity" -> "IC"
        normalized == "ir" || normalized?.startsWith("interregional") == true -> "IR"
        normalized == "r" || normalized?.startsWith("regional") == true -> "R"
        normalized == "u" || normalized?.startsWith("urb") == true ||
            normalized?.startsWith("comboiosurban") == true || normalized?.startsWith("comboiourban") == true -> "U"
        normalized in setOf("in", "int") || normalized?.startsWith("celta") == true ||
            normalized?.startsWith("internacional") == true || normalized?.startsWith("international") == true -> "IN"
        else -> label
    }
    return listOfNotNull(shortLabel, trainNumber.trim().takeIf(String::isNotEmpty)).joinToString(" ")
}

internal val WearJourney.isOnBoard: Boolean
    get() = phase == PassengerPhase.ON_BOARD || phase == PassengerPhase.APPROACHING_DESTINATION

/** The chip keeps the phone's boarding window; the open trip keeps seats visible until arrival. */
internal fun WearJourney.hasSeatHeader(now: Long): Boolean = showsSeat(now) || isOnBoard

/** Before boarding this is train arrival at the origin, not departure after an intermediate dwell. */
internal fun WearJourney.arrivalTarget(): Long? = when (phase) {
    PassengerPhase.PRE_TRIP, PassengerPhase.APPROACHING_ORIGIN, PassengerPhase.BOARDING_SOON ->
        expectedEventEpochMillis ?: scheduledEventEpochMillis
    PassengerPhase.ON_BOARD, PassengerPhase.APPROACHING_DESTINATION ->
        expectedDestinationEpochMillis ?: scheduledDestinationEpochMillis ?:
            expectedEventEpochMillis ?: scheduledEventEpochMillis
    else -> null
}

internal fun WearJourney.seatChipText(): String = listOfNotNull(
    carriage?.trim()?.takeIf(String::isNotEmpty)?.let { "C$it" },
    seat?.trim()?.takeIf(String::isNotEmpty),
).joinToString("·")

internal fun countdownSeconds(target: Long, now: Long): Long =
    ((target - now).coerceAtLeast(0) + 999) / 1_000

internal fun countdownText(seconds: Long): String {
    val minutes = seconds / 60
    val tail = (seconds % 60).toString().padStart(2, '0')
    return if (minutes < 60) "$minutes:$tail"
    else "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$tail"
}
