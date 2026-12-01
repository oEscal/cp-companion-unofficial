package pt.cpcompanion.pdf

import android.content.ContentValues
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeNotNull
import org.junit.Test

class PdfTicketReaderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val reader = PdfTicketReader(context)

    @Test
    fun extractsTextFromActualPdfBytesWithSeparateRouteAndServiceColumns() = withPdf { file ->
        writePdf(file)
        val drafts = reader.read(Uri.fromFile(file))
        assertEquals(listOf("4605", "620"), drafts.map { it.trainNumber })
        assertEquals(listOf("", "14"), drafts.map { it.seat })
        assertEquals(listOf("", "22"), drafts.map { it.carriage })
        assertEquals(listOf("Coimbra-B", "Aveiro"), drafts.map { it.originName })
        assertEquals(listOf("07:50", "18:27"), drafts.map { it.departureTime })
    }

    @Test
    fun readsSelectedContentUriWithoutStoragePermission() = withPdf { file ->
        writePdf(file)
        val resolver = context.contentResolver
        val uri = resolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            },
        )!!
        try {
            resolver.openOutputStream(uri)!!.use { output -> file.inputStream().use { it.copyTo(output) } }
            assertEquals(listOf("4605", "620"), reader.read(uri).map { it.trainNumber })
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    @Test
    fun rejectsPasswordProtectedPdf() = withPdf { file ->
        writePdf(file)
        // Initialise PDFBox resources through the same reader used by the app.
        reader.read(Uri.fromFile(file))
        val protected = File(file.parentFile, "${file.name}-protected.pdf")
        try {
            PDDocument.load(file).use { document ->
                document.protect(StandardProtectionPolicy("owner", "password", AccessPermission()))
                document.save(protected)
            }
            assertThrows(PdfTicketProtectedException::class.java) { reader.read(Uri.fromFile(protected)) }
        } finally {
            protected.delete()
        }
    }

    @Test
    fun rejectsOversizedAndOverlongDocuments() = withPdf { file ->
        RandomAccessFile(file, "rw").use { it.setLength(10L * 1024 * 1024 + 1) }
        assertThrows(PdfTicketLimitException::class.java) { reader.read(Uri.fromFile(file)) }
        writePdf(file, pages = 21)
        assertThrows(PdfTicketLimitException::class.java) { reader.read(Uri.fromFile(file)) }
    }

    @Test
    fun handlesEmptyAndCorruptPdfsAndRejectsRemoteUris() = withPdf { file ->
        writePdf(file, text = false)
        assertTrue(reader.read(Uri.fromFile(file)).isEmpty())
        file.writeText("This is not a PDF")
        assertThrows(IOException::class.java) { reader.read(Uri.fromFile(file)) }
        assertThrows(IOException::class.java) { reader.read(Uri.parse("https://example.com/ticket.pdf")) }
    }

    /** Optional local samples are supplied at runtime, never bundled or committed. */
    @Test
    fun suppliedPdfSamplesMatchExpectedJourneys() {
        val specification = InstrumentationRegistry.getArguments().getString("pdfSamples")
        assumeNotNull(specification)
        Json.parseToJsonElement(specification!!).jsonArray.forEach { sample ->
            val fields = sample.jsonObject
            val drafts = reader.read(Uri.fromFile(File(fields.getValue("path").jsonPrimitive.content)))
            fun expected(key: String) = fields.getValue(key).jsonArray.map { it.jsonPrimitive.content }
            assertEquals(expected("trains"), drafts.map { it.trainNumber })
            assertEquals(expected("seats"), drafts.map { it.seat })
            assertEquals(expected("carriages"), drafts.map { it.carriage })
            assertEquals(expected("dates"), drafts.map { it.serviceDate })
            assertEquals(expected("departures"), drafts.map { it.departureTime })
            assertEquals(expected("arrivals"), drafts.map { it.arrivalTime })
        }
    }

    private fun withPdf(block: (File) -> Unit) {
        val file = File.createTempFile("ticket-reader-", ".pdf", context.cacheDir)
        try {
            block(file)
        } finally {
            file.delete()
        }
    }

    private fun writePdf(file: File, pages: Int = 1, text: Boolean = true) {
        val document = PdfDocument()
        try {
            repeat(pages) { index ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
                if (text) {
                    val paint = Paint().apply { textSize = 10f }
                    val canvas = page.canvas
                    fun line(value: String, y: Float, x: Float = 30f) = canvas.drawText(value, x, y, paint)
                    line("Bilhete nº 3708-90000001", 50f)
                    line("Ida: 07:50 Coimbra-B >> 08:44 Aveiro", 100f)
                    line("Data: 2026-10-15", 100f, 450f)
                    line("Detalhe da Viagem", 120f)
                    line("07:50 Coimbra-B >> 08:44 Aveiro", 140f)
                    line("Regional nº 4605 Classe Única", 140f, 300f)
                    line("Volta: 18:27 Aveiro >> 18:54 Coimbra-B", 180f)
                    line("Data: 2026-10-15", 180f, 450f)
                    line("Detalhe da Viagem", 200f)
                    line("18:27 Aveiro >> 18:54 Coimbra-B", 220f)
                    line("Intercidades nº 620 Carruagem: 22 Lugar: 14", 220f, 300f)
                    line("Nome: Passageiro Exemplo", 260f)
                }
                document.finishPage(page)
            }
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
    }
}
