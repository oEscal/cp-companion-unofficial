package pt.cpcompanion.pdf

import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.Serializable
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TicketDirection
import pt.cpcompanion.model.TicketSource

/** Editable, unsaved journey details. PDF text and passenger identity are never retained. */
@Serializable
data class PdfTicketDraft(
    val id: String,
    val reference: String,
    val direction: TicketDirection,
    val trainNumber: String,
    val serviceLabel: String,
    val serviceDate: String,
    val originName: String,
    val destinationName: String,
    val departureTime: String,
    val arrivalTime: String,
    val carriage: String = "",
    val seat: String = "",
    /** Original source identities remain stable while the user corrects editable fields. */
    val importAliases: Set<String> = emptySet(),
) {
    val invalidFields: Set<PdfTicketField>
        get() = buildSet {
            if (reference.isBlank()) add(PdfTicketField.REFERENCE)
            if (!trainNumber.matches(Regex("\\d{1,6}"))) add(PdfTicketField.TRAIN)
            if (runCatching { LocalDate.parse(serviceDate) }.isFailure) add(PdfTicketField.DATE)
            if (originName.isBlank()) add(PdfTicketField.ORIGIN)
            if (destinationName.isBlank()) add(PdfTicketField.DESTINATION)
            if (originName.isNotBlank() && stationIdentity(originName) == stationIdentity(destinationName)) {
                add(PdfTicketField.DESTINATION)
            }
            if (!validTime(departureTime)) add(PdfTicketField.DEPARTURE)
            if (!validTime(arrivalTime)) add(PdfTicketField.ARRIVAL)
        }

    val isValid: Boolean
        get() = invalidFields.isEmpty()

    fun toTicket(): Ticket {
        require(isValid)
        val date = LocalDate.parse(serviceDate)
        val departure = date.atTime(LocalTime.parse(departureTime)).atZone(CP_TIME_ZONE)
        var arrival = date.atTime(LocalTime.parse(arrivalTime)).atZone(CP_TIME_ZONE)
        if (arrival.isBefore(departure)) arrival = arrival.plusDays(1)
        return Ticket(
            id = id,
            reference = reference.trim(),
            direction = direction,
            source = TicketSource.PDF,
            importAliases = importAliases,
            trainNumber = trainNumber,
            serviceLabel = serviceLabel.trim().ifBlank { null },
            serviceDate = serviceDate,
            originStationCode = "",
            destinationStationCode = "",
            originName = originName.trim(),
            destinationName = destinationName.trim(),
            scheduledDepartureEpochMillis = departure.toInstant().toEpochMilli(),
            scheduledArrivalEpochMillis = arrival.toInstant().toEpochMilli(),
            carriage = carriage.trim().ifBlank { null },
            seat = seat.trim().ifBlank { null },
        )
    }

    companion object {
        private val CP_TIME_ZONE = ZoneId.of("Europe/Lisbon")

        internal fun stableId(vararg parts: String): String = UUID.nameUUIDFromBytes(
            (listOf("cp-pdf") + parts).joinToString(":").toByteArray(StandardCharsets.UTF_8),
        ).toString()

        private fun validTime(value: String): Boolean =
            value.matches(Regex("\\d{2}:\\d{2}")) && runCatching { LocalTime.parse(value) }.isSuccess

        private fun stationIdentity(value: String): String = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }
}

enum class PdfTicketField { REFERENCE, TRAIN, DATE, ORIGIN, DESTINATION, DEPARTURE, ARRIVAL }

@Serializable
data class PdfTicketReviewState(val drafts: List<PdfTicketDraft>, val index: Int = 0)
