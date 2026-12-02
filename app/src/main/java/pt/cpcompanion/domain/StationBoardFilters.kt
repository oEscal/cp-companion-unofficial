package pt.cpcompanion.domain

import java.time.ZoneId
import pt.cpcompanion.model.StationBoardEntry

internal fun StationBoardEntry.matchesBoardFilters(
    types: Set<TrainType>,
    fromMinute: Int?,
    untilMinute: Int?,
    departures: Boolean,
    zone: ZoneId,
): Boolean {
    if (types.isNotEmpty() && TrainType.resolve(serviceCode, serviceName) !in types) return false
    if (fromMinute == null && untilMinute == null) return true
    val time = expectedEventTime(departures, zone)?.toLocalTime() ?: return false
    val minute = time.hour * 60 + time.minute
    return when {
        fromMinute != null && untilMinute != null && fromMinute > untilMinute ->
            minute >= fromMinute || minute <= untilMinute
        else -> (fromMinute == null || minute >= fromMinute) && (untilMinute == null || minute <= untilMinute)
    }
}
