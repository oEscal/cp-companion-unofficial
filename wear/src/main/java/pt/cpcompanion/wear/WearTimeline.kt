package pt.cpcompanion.wear

import pt.cpcompanion.wear.shared.WearJourney

internal enum class StopPosition { PASSED, NEXT, AHEAD, SUPPRESSED }

/** Use the phone's resolved progress, never a watch-side guess from scheduled times. */
internal fun WearJourney.stopPosition(index: Int): StopPosition {
    if (stops[index].suppressed) return StopPosition.SUPPRESSED
    val current = currentStopIndex ?: -1
    if (index <= current) return StopPosition.PASSED
    val next = if (currentStopIndex != null) {
        stops.indices.firstOrNull { it > current && !stops[it].suppressed }
    } else {
        stops.indices.firstOrNull { stops[it].name == nextStopName && !stops[it].suppressed }
    }
    return if (index == next) StopPosition.NEXT else StopPosition.AHEAD
}
