package pt.cpcompanion.ui.components

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import pt.cpcompanion.R

@Composable
internal fun BoardTimeRange(
    fromMinute: Int?,
    untilMinute: Int?,
    onFromChange: (Int?) -> Unit,
    onUntilChange: (Int?) -> Unit,
) {
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val is24Hour = DateFormat.is24HourFormat(context)
    val formatter = DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a")
    fun label(value: Int?): String? = value?.let { LocalTime.of(it / 60, it % 60).format(formatter) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { picker = "from" }, modifier = Modifier.weight(1f)) {
            Icon(painterResource(R.drawable.ic_clock), contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Column {
                Text(stringResource(R.string.time_from))
                Text(label(fromMinute) ?: stringResource(R.string.any_time))
            }
        }
        OutlinedButton(onClick = { picker = "until" }, modifier = Modifier.weight(1f)) {
            Icon(painterResource(R.drawable.ic_clock), contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Column {
                Text(stringResource(R.string.time_until))
                Text(label(untilMinute) ?: stringResource(R.string.any_time))
            }
        }
    }
    if (fromMinute != null || untilMinute != null) {
        TextButton(onClick = { onFromChange(null); onUntilChange(null) }) { Text(stringResource(R.string.clear_time_range)) }
        Text(stringResource(R.string.time_range_hint))
    }
    picker?.let { target ->
        val pickerTitle = stringResource(if (target == "from") R.string.time_from else R.string.time_until)
        DisposableEffect(target, context, pickerTitle, is24Hour) {
            val initial = (if (target == "from") fromMinute else untilMinute) ?: if (target == "from") 0 else 1439
            val dialog = TimePickerDialog(context, { _, hour, minute ->
                if (target == "from") onFromChange(hour * 60 + minute) else onUntilChange(hour * 60 + minute)
                picker = null
            }, initial / 60, initial % 60, is24Hour)
            dialog.setTitle(pickerTitle)
            dialog.setOnDismissListener { picker = null }
            dialog.show()
            onDispose {
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
    }
}
