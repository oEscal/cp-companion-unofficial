package pt.cpcompanion.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** A reusable passenger segment, independent of a service date or a saved ticket. */
@Serializable
data class FavoriteTrip(
    val trainNumber: String,
    val origin: StationRef,
    val destination: StationRef,
    val serviceCode: String? = null,
    val serviceName: String? = null,
) {
    // Length prefixes keep the ordered identity unambiguous even if a component contains a delimiter.
    val key: String
        get() = listOf(trainNumber, origin.code, destination.code).joinToString("|") { "${it.length}:$it" }

    @Transient
    val searchText: String = normalizeSearchText(
        listOfNotNull(trainNumber, serviceCode, serviceName, origin.name, origin.code, destination.name, destination.code)
            .joinToString(" "),
    )

    fun segmentIn(trip: TrainTrip): IntRange? =
        if (trip.trainNumber == trainNumber) trip.segmentIndices(origin.code, destination.code) else null
}

/** Resolve endpoints against this service's calling points rather than assuming a stable route. */
fun TrainTrip.segmentIndices(originCode: String?, destinationCode: String?): IntRange? {
    if (originCode.isNullOrBlank() || destinationCode.isNullOrBlank()) return null
    val originIndex = stops.indexOfFirst { it.station.code == originCode }
    val destinationIndex = stops.indexOfFirst { it.station.code == destinationCode }
    return if (originIndex >= 0 && destinationIndex > originIndex) originIndex..destinationIndex else null
}
