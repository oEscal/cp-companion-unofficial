package pt.cpcompanion.domain

import java.text.Normalizer
import java.util.Locale

enum class TrainType {
    ALFA_PENDULAR, INTERCIDADES, INTER_REGIONAL, REGIONAL, URBAN, INTERNATIONAL, OTHER;

    companion object {
        private val combiningMarks = Regex("\\p{M}+")
        private val nonAlphanumeric = Regex("[^a-z0-9]")

        fun resolve(code: String?, name: String?): TrainType = listOfNotNull(name, code).firstNotNullOfOrNull { value ->
            // CP feeds and imported tickets use both abbreviations and full service names.
            val normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replace(combiningMarks, "")
                .lowercase(Locale.ROOT).replace(nonAlphanumeric, "")
            when {
                normalized == "ap" || normalized == "alfa" || normalized.startsWith("alfapendular") -> ALFA_PENDULAR
                normalized == "ic" || normalized.startsWith("intercidades") || normalized == "intercity" -> INTERCIDADES
                normalized == "ir" || normalized.startsWith("interregional") -> INTER_REGIONAL
                normalized == "r" || normalized.startsWith("regional") -> REGIONAL
                normalized == "u" || normalized.startsWith("urb") || normalized.startsWith("comboiosurban") ||
                    normalized.startsWith("comboiourban") -> URBAN
                normalized == "in" || normalized == "int" || normalized.startsWith("celta") ||
                    normalized.startsWith("internacional") || normalized.startsWith("international") -> INTERNATIONAL
                else -> null
            }
        } ?: OTHER
    }
}
