package pt.cpcompanion.pdf

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.cpcompanion.TrainTrackerApplication
import pt.cpcompanion.model.TicketSource
import pt.cpcompanion.ui.MainViewModel
import pt.cpcompanion.ui.AppScreen

class PdfTicketImportTest {
    @Test
    fun confirmationGatesPersistenceAndReimportAppliesEditsWithoutDuplicates() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TrainTrackerApplication>()
        val stores = app.container.stores
        stores.awaitReady()
        val reference = "3708-${Random.nextInt(90000000, 99999999)}"
        val file = File.createTempFile("review-import-", ".pdf", app.cacheDir)
        val models = ViewModelStore()
        lateinit var model: MainViewModel
        val importedIds = mutableSetOf<String>()
        try {
            writeTicket(file, reference)
            onMain {
                model = MainViewModel(app, app.container, SavedStateHandle())
                models.put("pdf-import-test", model)
            }
            suspend fun readDraft(): PdfTicketDraft {
                onMain { model.importTicketPdf(Uri.fromFile(file)) }
                return withTimeout(10_000) {
                    model.state.first { !it.pdfImporting && it.pendingPdfTickets.isNotEmpty() }
                        .pendingPdfTickets.single()
                }.also { importedIds += it.id }
            }

            val first = readDraft()
            assertNull(stores.ticket(first.id))
            onMain { model.dismissPdfReview(); model.confirmPdfTickets(listOf(first)) }
            assertNull(stores.ticket(first.id))

            val second = readDraft()
            onMain { model.confirmPdfTickets(listOf(second.copy(trainNumber = "invalid"))) }
            assertNull(stores.ticket(second.id))
            assertTrue(model.state.value.pendingPdfTickets.isNotEmpty())
            onMain { model.confirmPdfTickets(listOf(second.copy(seat = "26"))) }
            assertEquals("26", stores.ticket(second.id)!!.seat)
            assertEquals(TicketSource.PDF, stores.ticket(second.id)!!.source)
            assertFalse(stores.ticket(second.id)!!.automaticTrackingEnabled)

            val third = readDraft()
            onMain { model.confirmPdfTickets(listOf(third.copy(carriage = "", seat = "", serviceLabel = ""))) }
            val saved = stores.ticket(first.id)!!
            assertNull(saved.carriage)
            assertNull(saved.seat)
            assertNull(saved.serviceLabel)
            assertEquals(1, stores.tickets.value.count { it.reference == reference })
            assertTrue(model.state.value.pendingPdfTickets.isEmpty())
        } finally {
            onMain { models.clear() }
            importedIds.forEach(stores::deleteTicket)
            file.delete()
        }
    }

    @Test
    fun encryptedSavedStateRestoresEditsProgressAndConfirmationRequirement() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TrainTrackerApplication>()
        val stores = app.container.stores
        stores.awaitReady()
        val reference = "3708-${Random.nextInt(90000000, 99999999)}"
        val file = File.createTempFile("review-recovery-", ".pdf", app.cacheDir)
        val models = ViewModelStore()
        val handle = SavedStateHandle()
        lateinit var model: MainViewModel
        val ids = mutableListOf<String>()
        try {
            writeTicket(file, reference, returnTrip = true)
            onMain {
                model = MainViewModel(app, app.container, handle)
                models.put("initial", model)
                model.importTicketPdf(Uri.fromFile(file))
            }
            val initial = withTimeout(10_000) {
                model.state.first { !it.pdfImporting && it.pendingPdfTickets.size == 2 }.pendingPdfTickets
            }
            ids += initial.map { it.id }
            val edited = listOf(initial[0].copy(seat = "26"), initial[1].copy(departureTime = ""))
            onMain { model.updatePdfReview(edited, 1) }
            val encrypted = handle.get<String>(MainViewModel.KEY_PDF_REVIEW)!!
            assertFalse(encrypted.contains(reference))
            assertFalse(encrypted.contains("Aveiro"))
            val restoredHandle = SavedStateHandle(mapOf(MainViewModel.KEY_PDF_REVIEW to encrypted))
            onMain {
                models.clear()
                model = MainViewModel(app, app.container, restoredHandle)
                models.put("restored", model)
            }
            assertEquals(AppScreen.Tickets, model.state.value.screen)
            assertEquals(edited, model.state.value.pendingPdfTickets)
            assertEquals(1, model.state.value.pdfReviewIndex)
            ids.forEach { assertNull(stores.ticket(it)) }
            onMain { model.confirmPdfTickets(edited) }
            ids.forEach { assertNull(stores.ticket(it)) }
            onMain { model.dismissPdfReview() }
            assertNull(restoredHandle.get<String>(MainViewModel.KEY_PDF_REVIEW))
            assertTrue(model.state.value.pendingPdfTickets.isEmpty())
        } finally {
            onMain { models.clear() }
            ids.forEach(stores::deleteTicket)
            file.delete()
        }
    }

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync { block() }

    private fun writeTicket(file: File, reference: String, returnTrip: Boolean = false) {
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            val paint = Paint().apply { textSize = 10f }
            val lines = mutableListOf(
                "Bilhete nº $reference",
                "Ida: 15:25 Aveiro >> 15:54 Coimbra-B Data: 2020-01-02",
                "Detalhe da Viagem",
                "15:25 Aveiro >> 15:54 Coimbra-B Intercidades nº 722 Carruagem: 21 Lugar: 25",
            )
            if (returnTrip) lines += listOf(
                "Volta: 18:27 Coimbra-B >> 18:54 Aveiro Data: 2020-01-02",
                "Detalhe da Viagem",
                "18:27 Coimbra-B >> 18:54 Aveiro Intercidades nº 620 Carruagem: 24 Lugar: 33",
            )
            lines += "Nome: Passageiro Exemplo"
            lines.forEachIndexed { index, text -> page.canvas.drawText(text, 30f, 50f + index * 20f, paint) }
            document.finishPage(page)
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
    }
}
