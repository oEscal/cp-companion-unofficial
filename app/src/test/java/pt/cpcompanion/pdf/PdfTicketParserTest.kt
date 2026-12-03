package pt.cpcompanion.pdf

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.model.TicketDirection
import pt.cpcompanion.model.TicketSource

class PdfTicketParserTest {
    private val parser = PdfTicketParser()

    @Test
    fun roundTripWithUnreservedRegionalAndReservedReturn() {
        val drafts = parser.parse(ticket("""
            Ida: 07:50 Coimbra-B >> 08:44 Aveiro Data: 2026-10-15
            Detalhe da Viagem
            07:50 Coimbra-B >> 08:44 Aveiro Regional nº 4605 Classe Única
            Volta: 18:27 Aveiro >> 18:54 Coimbra-B Data: 2026-10-15
            Detalhe da Viagem
            18:27 Aveiro >> 18:54 Coimbra-B Intercidades nº 620 2ª Classe Carruagem: 22 Lugar: 14
        """))
        assertEquals(2, drafts.size)
        val outbound = drafts[0].toTicket()
        val returning = drafts[1].toTicket()
        assertEquals("4605", outbound.trainNumber)
        assertEquals("Regional", outbound.serviceLabel)
        assertEquals(TicketDirection.OUTBOUND, outbound.direction)
        assertNull(outbound.carriage)
        assertNull(outbound.seat)
        assertEquals("620", returning.trainNumber)
        assertEquals("Intercidades", returning.serviceLabel)
        assertEquals("22", returning.carriage)
        assertEquals("14", returning.seat)
        assertEquals(TicketDirection.RETURN, returning.direction)
        assertEquals("2026-10-15", returning.serviceDate)
        assertEquals("3708-90000001", returning.reference)
        assertEquals(TicketSource.PDF, returning.source)
        assertEquals(drafts[0].importAliases, drafts[0].copy(trainNumber = "4606", seat = "12").toTicket().importAliases)
        assertEquals(Instant.parse("2026-10-15T17:27:00Z").toEpochMilli(), returning.scheduledDepartureEpochMillis)
    }

    @Test
    fun singleJourneyDoesNotInventReturnOrUseInvoiceDate() {
        val draft = parser.parse(ticket("""
            Ida: 15:25 Aveiro >> 15:54 Coimbra-B Data: 2026-11-15
            Detalhe da Viagem
            15:25 Aveiro >> 15:54 Coimbra-B Intercidades nº 722 2ª Classe Carruagem: 21 Lugar: 25
        """)).single()
        assertEquals("722", draft.trainNumber)
        assertEquals("2026-11-15", draft.serviceDate)
        assertEquals("Aveiro", draft.originName)
        assertEquals("Coimbra-B", draft.destinationName)
        assertEquals("15:25", draft.departureTime)
        assertEquals("15:54", draft.arrivalTime)
        assertEquals("21", draft.carriage)
        assertEquals("25", draft.seat)
    }

    @Test
    fun roundTripKeepsSeparateSeatsAndDatesWithWrappedFields() {
        val drafts = parser.parse(ticket("""
            Ida: 08:33 Coimbra-B >> 09:02 Aveiro Data: 2026-11-19
            Detalhe da Viagem
            08:33 Coimbra-B >> 09:02 Aveiro
            Intercidades nº 521 2ª Classe
            Carruagem: 24 Lugar: 108
            Volta: 18:27 Aveiro >> 18:54 Coimbra-B Data: 2026-11-20
            Detalhe da Viagem
            18:27 Aveiro >> 18:54 Coimbra-B Intercidades nº 620 2ª Classe Carruagem: 24 Lugar: 33
        """).replace(' ', '\u00a0'))
        assertEquals(listOf("521", "620"), drafts.map { it.trainNumber })
        assertEquals(listOf("108", "33"), drafts.map { it.seat })
        assertEquals(listOf("2026-11-19", "2026-11-20"), drafts.map { it.serviceDate })
        assertEquals(2, drafts.map { it.id }.distinct().size)
        assertEquals(drafts, parser.parse(ticket("""
            Ida: 08:33 Coimbra-B >> 09:02 Aveiro Data: 2026-11-19
            Detalhe da Viagem
            08:33 Coimbra-B >> 09:02 Aveiro
            Intercidades nº 521 2ª Classe
            Carruagem: 24 Lugar: 108
            Volta: 18:27 Aveiro >> 18:54 Coimbra-B Data: 2026-11-20
            Detalhe da Viagem
            18:27 Aveiro >> 18:54 Coimbra-B Intercidades nº 620 2ª Classe Carruagem: 24 Lugar: 33
        """)))
    }

    @Test
    fun returnOnlyAndDayMonthYearDate() {
        val drafts = parser.parse(ticket("""
            Regresso: 9:05 Porto Campanhã >> 10:00 Aveiro Data: 19/11/2026
            Detalhe da Viagem
            9:05 Porto Campanhã >> 10:00 Aveiro Alfa Pendular n.º 120 1ª Classe Carruagem: 1 Lugar: 5
        """))
        assertEquals(TicketDirection.RETURN, drafts.single().direction)
        assertEquals("09:05", drafts.single().departureTime)
        assertEquals("Porto Campanhã", drafts.single().originName)
        assertEquals("Alfa Pendular", drafts.single().serviceLabel)
    }

    @Test
    fun connectingTrainsAndMidnightCrossing() {
        val drafts = parser.parse(ticket("""
            Ida: 23:30 Lisboa Oriente >> 01:45 Aveiro Data: 2026-11-19
            Detalhe da Viagem
            23:30 Lisboa Oriente >> 00:45 Coimbra-B Intercidades nº 599 2ª Classe Carruagem: 21 Lugar: 10
            01:00 Coimbra-B >> 01:45 Aveiro Regional nº 4999 Classe Única
        """))
        assertEquals(2, drafts.size)
        assertEquals("2026-11-20", drafts[1].serviceDate)
        assertEquals("", drafts[1].seat)
        val arrival = Instant.ofEpochMilli(drafts[0].toTicket().scheduledArrivalEpochMillis!!)
        assertEquals(LocalDate.of(2026, 11, 20), arrival.atZone(ZoneId.of("Europe/Lisbon")).toLocalDate())
    }

    @Test
    fun sameTrainInSeparateSegmentsDoesNotShareAnAmbiguousSmsAlias() {
        val drafts = parser.parse(ticket("""
            Ida: 10:00 Lisboa Oriente >> 12:00 Aveiro Data: 2026-11-19
            Detalhe da Viagem
            10:00 Lisboa Oriente >> 11:00 Coimbra-B Intercidades nº 599 Carruagem: 21 Lugar: 10
            11:05 Coimbra-B >> 12:00 Aveiro Intercidades nº 599 Carruagem: 21 Lugar: 11
        """))
        assertEquals(2, drafts.size)
        assertEquals(2, drafts.map { it.id }.distinct().size)
        assertTrue(drafts.all { it.importAliases.isEmpty() })
    }

    @Test
    fun malformedOrUnknownJourneyRejectsEntireImport() {
        val valid = """
            Ida: 15:25 Aveiro >> 15:54 Coimbra-B Data: 2026-11-15
            Detalhe da Viagem
            15:25 Aveiro >> 15:54 Coimbra-B Intercidades nº 722 2ª Classe
        """
        assertTrue(parser.parse("No CP ticket here").isEmpty())
        assertTrue(parser.parse(ticket(valid.replace("2026-11-15", "2026-02-30"))).isEmpty())
        assertTrue(parser.parse(ticket(valid.replace("15:25", "25:25"))).isEmpty())
        assertTrue(parser.parse(ticket(valid + "\nVolta: 18:00 Coimbra-B >> 18:30 Aveiro Data: 2026-11-15\nDetalhe da Viagem\n18:00 Coimbra-B >> 18:30 Aveiro Unknown nº 123")).isEmpty())
        assertTrue(parser.parse(ticket(valid + "\n16:00 Coimbra-B >> 17:00 Porto Campanhã Unknown nº 123")).isEmpty())
    }

    @Test
    fun editedDraftRequiresValidFieldsAndKeepsItsImportIdentity() {
        val draft = parser.parse(ticket("""
            Ida: 15:25 Aveiro >> 15:54 Coimbra-B Data: 2026-11-15
            Detalhe da Viagem
            15:25 Aveiro >> 15:54 Coimbra-B Intercidades nº 722 2ª Classe Carruagem: 21 Lugar: 25
        """)).single()
        assertFalse(draft.copy(departureTime = "25:01").isValid)
        assertFalse(draft.copy(arrivalTime = "bad").isValid)
        assertFalse(draft.copy(trainNumber = "abc").isValid)
        assertFalse(draft.copy(reference = " ").isValid)
        assertFalse(draft.copy(destinationName = " Aveiro ").isValid)
        val edited = draft.copy(seat = "26", carriage = "", originName = " Coimbra-B ", destinationName = "Aveiro")
        assertEquals(draft.id, edited.toTicket().id)
        assertEquals("26", edited.toTicket().seat)
        assertNull(edited.toTicket().carriage)
        assertEquals("Coimbra-B", edited.toTicket().originName)
    }

    private fun ticket(journeys: String): String = """
        CP - Comboios de Portugal, E.P.E.
        Bilhete nº 3708-90000001 2026-10-14 17:37:56
        ${journeys.trimIndent()}
        Nome: Passageiro Exemplo
        Total: 0,00 Eur.
        Factura nº: FS FS.3708/90000001 2026-10-14 17:37:56
        Página 1 de 1 2026-12-01 16:24:23
    """.trimIndent()
}
