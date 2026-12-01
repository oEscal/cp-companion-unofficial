package pt.cpcompanion.pdf

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.Writer

/** Reads only the selected local document; never opens PDF links or executes embedded actions. */
class PdfTicketReader(context: Context) {
    private val appContext = context.applicationContext

    fun read(uri: Uri): List<PdfTicketDraft> {
        if (uri.scheme !in setOf("content", "file")) throw IOException("Unsupported document URI")
        PDFBoxResourceLoader.init(appContext)
        val bytes = appContext.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > MAX_BYTES) throw PdfTicketLimitException()
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: throw IOException("Document could not be opened")
        val loaded = try {
            PDDocument.load(bytes)
        } catch (_: InvalidPasswordException) {
            throw PdfTicketProtectedException()
        } catch (error: NoClassDefFoundError) {
            // Public-key protected PDFs require optional crypto providers that are not bundled.
            if (error.message.orEmpty().contains("org/bouncycastle") || error.message.orEmpty().contains("org.bouncycastle")) {
                throw PdfTicketProtectedException()
            }
            throw error
        }
        loaded.use { document ->
            if (document.isEncrypted || !document.currentAccessPermission.canExtractContent()) {
                throw PdfTicketProtectedException()
            }
            if (document.numberOfPages !in 1..MAX_PAGES) throw PdfTicketLimitException()
            val text = StringBuilder()
            val writer = object : Writer() {
                override fun write(cbuf: CharArray, off: Int, len: Int) {
                    if (text.length + len > MAX_TEXT_CHARS) throw PdfTicketLimitException()
                    text.append(cbuf, off, len)
                }

                override fun flush() = Unit
                override fun close() = Unit
            }
            PDFTextStripper().apply { sortByPosition = true }.writeText(document, writer)
            return PdfTicketParser().parse(text.toString())
        }
    }

    private companion object {
        const val MAX_BYTES = 10 * 1024 * 1024
        const val MAX_PAGES = 20
        const val MAX_TEXT_CHARS = 200_000
    }
}

class PdfTicketLimitException : IOException("Ticket PDF exceeds import limits")
class PdfTicketProtectedException : IOException("Ticket PDF is protected")
