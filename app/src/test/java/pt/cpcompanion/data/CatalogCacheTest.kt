package pt.cpcompanion.data

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogCacheTest {
    private val catalog = (1..500).joinToString(",", "[", "]") {
        """{"code":"94-$it","name":"São Bento $it","timeZoneId":"Europe/Lisbon"}"""
    }

    @Test
    fun legacyAndCompressedCatalogsPreserveAllFields() {
        assertEquals(catalog, readCatalog(catalog.byteInputStream()))
        val compressed = compressCatalog(catalog).toByteArray()
        assertTrue(compressed.size < catalog.toByteArray().size)
        assertEquals(catalog, readCatalog(compressed.inputStream()))
    }

    @Test(expected = IOException::class)
    fun truncatedCatalogIsRejectedForRecovery() {
        val bytes = compressCatalog(catalog).toByteArray()
        readCatalog(bytes.inputStream(0, bytes.size - 4))
    }
}
