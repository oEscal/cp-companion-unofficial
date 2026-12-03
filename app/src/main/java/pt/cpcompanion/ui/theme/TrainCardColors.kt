package pt.cpcompanion.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import pt.cpcompanion.R
import pt.cpcompanion.domain.TrainType

internal data class TrainCardPalette(val container: Color, val content: Color)

@Composable
internal fun TrainCardPalette.actionButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = content,
    contentColor = container,
)

@Composable
internal fun trainCardPalette(code: String? = null, name: String? = null): TrainCardPalette {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val (container, content) = when (TrainType.resolve(code, name)) {
        TrainType.ALFA_PENDULAR -> if (dark) 0xFF253D61 to 0xFFD7E3FF else 0xFFD7E3FF to 0xFF001B3F
        TrainType.INTERCIDADES -> if (dark) 0xFF4F378B to 0xFFEADDFF else 0xFFEADDFF to 0xFF21005D
        TrainType.INTER_REGIONAL -> if (dark) 0xFF00504B to 0xFFB5F1EC else 0xFFB5F1EC to 0xFF00201E
        TrainType.REGIONAL -> if (dark) 0xFF254E2C to 0xFFC5EFC8 else 0xFFC5EFC8 to 0xFF092013
        TrainType.URBAN -> if (dark) 0xFF6B3B12 to 0xFFFFDEC4 else 0xFFFFDEC4 to 0xFF2F1400
        TrainType.INTERNATIONAL -> if (dark) 0xFF703349 to 0xFFFFD8E5 else 0xFFFFD8E5 to 0xFF3B071D
        TrainType.OTHER -> return TrainCardPalette(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    return TrainCardPalette(Color(container), Color(content))
}

internal fun TrainType.labelResource(): Int = when (this) {
    TrainType.ALFA_PENDULAR -> R.string.type_alfa_pendular
    TrainType.INTERCIDADES -> R.string.type_intercidades
    TrainType.INTER_REGIONAL -> R.string.type_inter_regional
    TrainType.REGIONAL -> R.string.type_regional
    TrainType.URBAN -> R.string.type_urban
    TrainType.INTERNATIONAL -> R.string.type_international
    TrainType.OTHER -> R.string.type_other
}
