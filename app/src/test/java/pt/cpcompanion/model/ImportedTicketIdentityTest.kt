package pt.cpcompanion.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportedTicketIdentityTest {
    @Test
    fun existingSmsIdsRemainCompatible() {
        assertEquals("2b720cd0-1b29-378b-9bb8-34fd3730b279", smsJourneyImportId("3708-90000001", "OUTBOUND", "2026-11-15", "722"))
    }

    private val pdf = Ticket(
        id = "pdf", reference = "3708-90000001", trainNumber = "722", serviceDate = "2026-11-15",
        originStationCode = "94-AVE", destinationStationCode = "94-COI",
        originName = "Aveiro", destinationName = "Coimbra-B", direction = TicketDirection.OUTBOUND,
        source = TicketSource.PDF,
    )

    @Test
    fun matchesTheSamePassengerSegmentAcrossImportSources() {
        assertTrue(pdf.isSameImportedJourney(pdf.copy(id = "sms", source = TicketSource.SMS_INBOX)))
        assertTrue(pdf.copy(originStationCode = "", destinationStationCode = "").isSameImportedJourney(
            pdf.copy(id = "sms", trainNumber = "00722", destinationName = " Coimbra B ", source = TicketSource.SHARED_SMS),
        ))
    }

    @Test
    fun differentBookingsDirectionsTrainsDatesAndPassengerSegmentsStaySeparate() {
        listOf(
            pdf.copy(reference = "3708-90000002"), pdf.copy(direction = TicketDirection.RETURN),
            pdf.copy(trainNumber = "620"), pdf.copy(serviceDate = "2026-11-16"),
            pdf.copy(destinationStationCode = "94-OTHER"), pdf.copy(originStationCode = "94-OTHER"),
        ).forEach { assertFalse(pdf.isSameImportedJourney(it)) }
    }

    @Test
    fun uncertainIdentitiesAreNotMerged() {
        assertFalse(pdf.isSameImportedJourney(pdf.copy(source = TicketSource.MANUAL)))
        assertFalse(pdf.copy(reference = null).isSameImportedJourney(pdf))
        assertFalse(pdf.copy(direction = null).isSameImportedJourney(pdf))
        assertFalse(pdf.copy(originName = null, originStationCode = "").isSameImportedJourney(pdf))
    }
}
