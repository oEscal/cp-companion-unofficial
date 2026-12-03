package pt.cpcompanion.domain

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class TrainTypeTest {
    @Test
    fun abbreviationsAndFullNamesIdentifyTheSameServiceType() {
        val services = listOf(
            Triple("AP", "Alfa Pendular", TrainType.ALFA_PENDULAR),
            Triple("IC", "Intercidades", TrainType.INTERCIDADES),
            Triple("IR", "Inter-Regional", TrainType.INTER_REGIONAL),
            Triple("R", "Regional", TrainType.REGIONAL),
            Triple("U", "Comboios Urbanos do Porto", TrainType.URBAN),
            Triple("IN", "Celta", TrainType.INTERNATIONAL),
        )
        services.forEach { (code, name, expected) ->
            assertEquals(expected, TrainType.resolve(code, null))
            assertEquals(expected, TrainType.resolve(null, name))
        }
    }

    @Test
    fun providerNamesWorkEvenWhenCodesAreNumeric() {
        assertEquals(TrainType.INTERCIDADES, TrainType.resolve("2", "Intercidades"))
        assertEquals(TrainType.INTER_REGIONAL, TrainType.resolve("4", "Inter Regional"))
    }

    @Test
    fun unknownNamesFallBackToRecognizedCodes() {
        assertEquals(TrainType.REGIONAL, TrainType.resolve("R", "Unrecognized service"))
        assertEquals(TrainType.URBAN, TrainType.resolve(null, "Comboio Urbano"))
    }

    @Test
    fun missingOrUnknownServicesRemainInTheOtherCategory() {
        assertEquals(TrainType.OTHER, TrainType.resolve(null, null))
        assertEquals(TrainType.OTHER, TrainType.resolve("1234", "Special service"))
    }

    @Test
    fun serviceClassificationDoesNotDependOnDeviceLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(TrainType.INTERCIDADES, TrainType.resolve("IC", "INTERCIDADES"))
            assertEquals(TrainType.INTER_REGIONAL, TrainType.resolve("IR", "INTER-REGIONAL"))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
