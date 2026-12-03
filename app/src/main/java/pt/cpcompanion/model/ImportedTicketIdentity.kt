package pt.cpcompanion.model

import java.nio.charset.StandardCharsets
import java.util.UUID

/** Preserve the existing SMS identity contract across all import formats. */
internal fun smsJourneyImportId(reference: String, direction: String, date: String, train: String): String =
    UUID.nameUUIDFromBytes(listOf("cp-sms", reference, direction, date, train).joinToString(":").toByteArray(StandardCharsets.UTF_8)).toString()

/** Match only identifiable passenger segments; uncertain or different bookings stay separate. */
internal fun Ticket.isSameImportedJourney(other: Ticket): Boolean {
    if (source == TicketSource.MANUAL || other.source == TicketSource.MANUAL) return false
    val ticketReference = reference?.trim()?.takeIf(String::isNotEmpty) ?: return false
    if (!ticketReference.equals(other.reference?.trim(), ignoreCase = true)) return false
    if (direction == null || direction != other.direction || serviceDate != other.serviceDate) return false
    if (trainNumber.trimStart('0') != other.trainNumber.trimStart('0')) return false
    return sameStation(originStationCode, originName, other.originStationCode, other.originName) &&
        sameStation(destinationStationCode, destinationName, other.destinationStationCode, other.destinationName)
}

private fun sameStation(code: String, name: String?, otherCode: String, otherName: String?): Boolean {
    if (code.isNotBlank() && otherCode.isNotBlank()) return code == otherCode
    val normalized = name?.let(::stationIdentity)?.takeIf(String::isNotBlank) ?: return false
    return normalized == otherName?.let(::stationIdentity)
}

private fun stationIdentity(value: String): String = normalizeSearchText(value)
    .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
