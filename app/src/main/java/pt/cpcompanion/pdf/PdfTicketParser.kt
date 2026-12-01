package pt.cpcompanion.pdf

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import pt.cpcompanion.model.TicketDirection
import pt.cpcompanion.model.smsJourneyImportId

/** Parses CP's text-based PDFs. Only labelled journey fields are treated as data. */
class PdfTicketParser {
    fun parse(text: String): List<PdfTicketDraft> {
        val normalized = text.replace('\u00a0', ' ').replace('\u202f', ' ')
            .replace('–', '-').replace('—', '-').replace('\r', '\n')
        val references = REFERENCE.findAll(normalized).toList()
        if (references.isEmpty()) return emptyList()
        val result = mutableListOf<PdfTicketDraft>()
        references.forEachIndexed { index, referenceMatch ->
            val reference = referenceMatch.groupValues[1]
            val ticketText = normalized.substring(
                referenceMatch.range.last + 1,
                references.getOrNull(index + 1)?.range?.first ?: normalized.length,
            )
            val sections = DIRECTION.findAll(ticketText).toList()
            if (sections.isEmpty()) return emptyList()
            sections.forEachIndexed { sectionIndex, section ->
                val block = ticketText.substring(
                    section.range.last + 1,
                    sections.getOrNull(sectionIndex + 1)?.range?.first ?: ticketText.length,
                )
                var date = DATE.find(block)?.groupValues?.get(1)?.let(::parseDate)
                    ?: return emptyList()
                val direction = if (section.groupValues[1].equals("Ida", ignoreCase = true)) {
                    TicketDirection.OUTBOUND
                } else {
                    TicketDirection.RETURN
                }
                // The summary repeats the route but does not identify the train. Read details only.
                val detailsStart = DETAILS.find(block)?.range?.last?.plus(1) ?: 0
                val details = block.substring(detailsStart).substringBeforePassenger()
                val legs = LEG.findAll(details).toList()
                if (legs.isEmpty()) return emptyList()
                // Never quietly drop an unrecognised connecting train.
                if (ROUTE.findAll(details).count() != legs.size) return emptyList()
                var previousDeparture: LocalTime? = null
                legs.forEachIndexed { legIndex, leg ->
                    val departure = parseTime(leg.groupValues[1]) ?: return emptyList()
                    val arrival = parseTime(leg.groupValues[3]) ?: return emptyList()
                    if (previousDeparture?.let { departure.isBefore(it) } == true) date = date.plusDays(1)
                    previousDeparture = departure
                    val origin = leg.groupValues[2].trim().replace(Regex("\\s+"), " ")
                    val destination = leg.groupValues[4].trim().replace(Regex("\\s+"), " ")
                    val service = leg.groupValues[5].trim().replace(Regex("\\s+"), " ")
                    val train = leg.groupValues[6]
                    val extras = details.substring(
                        leg.range.last + 1,
                        legs.getOrNull(legIndex + 1)?.range?.first ?: details.length,
                    )
                    val draft = PdfTicketDraft(
                        id = PdfTicketDraft.stableId(reference, direction.name, date.toString(), train, origin, destination, departure.toString()),
                        reference = reference,
                        direction = direction,
                        trainNumber = train,
                        serviceLabel = service,
                        serviceDate = date.toString(),
                        originName = origin,
                        destinationName = destination,
                        departureTime = departure.format(TIME_FORMAT),
                        arrivalTime = arrival.format(TIME_FORMAT),
                        carriage = CARRIAGE.find(extras)?.groupValues?.get(1).orEmpty(),
                        seat = SEAT.find(extras)?.groupValues?.get(1).orEmpty(),
                        importAliases = if (legs.count { it.groupValues[6] == train } == 1) {
                            setOf(smsJourneyImportId(reference, direction.name, date.toString(), train))
                        } else emptySet(),
                    )
                    if (!draft.isValid) return emptyList()
                    result += draft
                }
            }
        }
        return result.distinctBy(PdfTicketDraft::id)
    }

    private fun String.substringBeforePassenger(): String =
        PASSENGER.find(this)?.let { substring(0, it.range.first) } ?: this

    private fun parseDate(value: String): LocalDate? = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("d-M-uuuu").withResolverStyle(ResolverStyle.STRICT),
    ).firstNotNullOfOrNull { format ->
        runCatching { LocalDate.parse(value.replace('/', '-').replace('.', '-'), format) }.getOrNull()
    }

    private fun parseTime(value: String): LocalTime? =
        runCatching { LocalTime.parse(value.padStart(5, '0')) }.getOrNull()

    private companion object {
        val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")
        val REFERENCE = Regex("""(?im)^\s*Bilhete\s+n[º°o.]*\s*:?\s*(\d{3,8}[-/]\d{4,14})\b""")
        val DIRECTION = Regex("""(?im)^[ \t]*(Ida|Volta|Regresso)\s*:""")
        val DATE = Regex("""(?i)\bData\s*:\s*(\d{4}[-/.]\d{1,2}[-/.]\d{1,2}|\d{1,2}[-/.]\d{1,2}[-/.]\d{4})\b""")
        val DETAILS = Regex("""(?i)Detalhe\s+da\s+Viagem""")
        val PASSENGER = Regex("""(?im)^\s*(?:Nome|Total|Factura|Fatura)\s*:""")
        val ROUTE = Regex("""\b\d{1,2}:\d{2}\s+[^>\r\n]+?\s*>>""")
        val LEG = Regex(
            """(?i)(\d{1,2}:\d{2})\s+([^>\r\n]+?)\s*>>\s*(\d{1,2}:\d{2})\s+([^>\r\n]+?)\s+(Alfa\s+Pendular|Intercidades|Inter[ -]?Regional|Regional|(?:Comboios?\s+)?Urbanos?|Internacional|Celta)\s+n[º°o.]*\s*(\d{1,6})\b""",
        )
        val CARRIAGE = Regex("""(?i)\bCarruagem\s*:\s*([\p{L}\d-]+)""")
        val SEAT = Regex("""(?i)\bLugar\s*:\s*([\p{L}\d-]+)""")
    }
}
