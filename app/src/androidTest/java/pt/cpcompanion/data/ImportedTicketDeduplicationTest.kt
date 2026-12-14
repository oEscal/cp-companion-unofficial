package pt.cpcompanion.data

import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.TrainTrackerApplication
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TicketAutomationState
import pt.cpcompanion.model.TicketDirection
import pt.cpcompanion.model.TicketSource

class ImportedTicketDeduplicationTest {
    @Test
    fun lateValidationCannotOverwriteAnEditReenableTrackingOrRestoreADeletedTicket() = runBlocking {
        val stores = ApplicationProvider.getApplicationContext<TrainTrackerApplication>().container.stores
        stores.awaitReady()
        val id = UUID.randomUUID().toString()
        try {
            val original = stores.upsertTicket(Ticket(
                id = id, trainNumber = "722", serviceDate = LocalDate.now().plusDays(2).toString(),
                originStationCode = "94-AVE", destinationStationCode = "94-COI",
            ))
            val validated = original.copy(automationState = TicketAutomationState.SCHEDULED)
            val edited = stores.updateTicket(id) { it.copy(seat = "26") }!!
            assertNull(stores.replaceTicketIfUnchanged(original, validated))
            assertEquals(edited, stores.ticket(id))
            val disabled = edited.copy(automaticTrackingEnabled = false, automationState = TicketAutomationState.DISABLED)
            assertEquals(disabled, stores.replaceTicketIfUnchanged(edited, disabled))
            assertNull(stores.replaceTicketIfUnchanged(edited, validated))
            assertEquals(disabled, stores.ticket(id))
            stores.deleteTicket(id)
            assertNull(stores.replaceTicketIfUnchanged(disabled, validated))
            assertNull(stores.ticket(id))
        } finally {
            stores.deleteTicket(id)
        }
    }

    @Test
    fun smsAndPdfImportsReuseTheRecordAndRememberBothIdsInEitherOrder() = runBlocking {
        val stores = ApplicationProvider.getApplicationContext<TrainTrackerApplication>().container.stores
        stores.awaitReady()
        for ((firstSource, secondSource) in listOf(TicketSource.SMS_INBOX to TicketSource.PDF, TicketSource.PDF to TicketSource.SMS_INBOX)) {
            val id = UUID.randomUUID().toString()
            val otherId = UUID.randomUUID().toString()
            val original = Ticket(
                id = id, trainNumber = "722", serviceDate = LocalDate.now().plusDays(2).toString(),
                originStationCode = "94-AVE", destinationStationCode = "94-COI",
                originName = "Aveiro", destinationName = "Coimbra-B", reference = id,
                direction = TicketDirection.OUTBOUND, source = firstSource,
                automaticTrackingEnabled = false, automationState = TicketAutomationState.DISABLED,
            )
            try {
                stores.upsertTicket(original)
                val alternate = original.copy(id = otherId, source = secondSource, automaticTrackingEnabled = true)
                val merged = stores.upsertImportedTicket(alternate)
                assertEquals(id, merged.ticket.id)
                assertTrue(otherId in merged.ticket.importAliases)
                assertFalse(merged.changed)
                assertFalse(merged.requiresValidation)
                assertFalse(merged.ticket.automaticTrackingEnabled)

                // Once associated, re-imports still update the same record after a user correction.
                stores.updateTicket(id) { it.copy(trainNumber = "723", seat = "26") }
                val repeated = stores.upsertImportedTicket(alternate.copy(carriage = "21"))
                assertEquals(id, repeated.ticket.id)
                assertEquals("26", repeated.ticket.seat)
                assertFalse(repeated.ticket.automaticTrackingEnabled)
                assertEquals(1, stores.tickets.value.count { it.reference == id })

                // The PDF still identifies its original booking if the first review changes a core field.
                val corrected = stores.upsertImportedTicket(
                    alternate.copy(id = "corrected-$otherId", trainNumber = "724", importAliases = setOf(id)),
                    replaceOptionalFields = true,
                )
                assertEquals(id, corrected.ticket.id)
                assertEquals("724", corrected.ticket.trainNumber)
                assertEquals(1, stores.tickets.value.count { it.reference == id })
            } finally {
                stores.deleteTicket(id)
                stores.deleteTicket(otherId)
            }
        }
    }
}
