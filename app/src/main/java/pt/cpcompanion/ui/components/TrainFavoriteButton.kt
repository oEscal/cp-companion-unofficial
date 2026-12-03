package pt.cpcompanion.ui.components

import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import pt.cpcompanion.R

@Composable
internal fun TrainFavoriteButton(trainNumber: String, favorite: Boolean, onToggle: () -> Unit) {
    val description = stringResource(
        if (favorite) R.string.unfavorite_train_description else R.string.favorite_train_description,
        trainNumber,
    )
    IconToggleButton(
        checked = favorite,
        onCheckedChange = { onToggle() },
        modifier = Modifier.semantics { contentDescription = description },
        colors = IconButtonDefaults.iconToggleButtonColors(
            contentColor = LocalContentColor.current,
            checkedContentColor = LocalContentColor.current,
        ),
    ) { Text(if (favorite) "★" else "☆", fontSize = 28.sp) }
}
