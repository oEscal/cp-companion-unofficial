package pt.cpcompanion.ui.feature.tickets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import pt.cpcompanion.R
import pt.cpcompanion.model.TicketDirection
import pt.cpcompanion.pdf.PdfTicketDraft
import pt.cpcompanion.pdf.PdfTicketField
import pt.cpcompanion.ui.ServiceDateField

@Composable
internal fun PdfTicketReviewDialog(
    drafts: List<PdfTicketDraft>,
    index: Int,
    onReviewChanged: (List<PdfTicketDraft>, Int) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (List<PdfTicketDraft>) -> Unit,
) {
    val draft = drafts[index]
    val invalid = draft.invalidFields
    val scroll = rememberLazyListState()
    LaunchedEffect(index) { scroll.scrollToItem(0) }

    fun update(value: PdfTicketDraft) {
        onReviewChanged(drafts.toMutableList().apply { set(index, value) }, index)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.review_pdf_journey, index + 1, drafts.size)) },
        text = {
            LazyColumn(
                state = scroll,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("pdf-review-fields"),
            ) {
                item { Text(stringResource(R.string.review_pdf_journey_body)) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = draft.direction == TicketDirection.OUTBOUND,
                            onClick = { update(draft.copy(direction = TicketDirection.OUTBOUND)) },
                            label = { Text(stringResource(R.string.pdf_outbound)) },
                        )
                        FilterChip(
                            selected = draft.direction == TicketDirection.RETURN,
                            onClick = { update(draft.copy(direction = TicketDirection.RETURN)) },
                            label = { Text(stringResource(R.string.pdf_return)) },
                        )
                    }
                }
                item {
                    ReviewField(draft.trainNumber, { update(draft.copy(trainNumber = it.trim())) }, R.string.train_number_label, "pdf-train",
                        error = R.string.pdf_invalid_train.takeIf { PdfTicketField.TRAIN in invalid }, keyboardType = KeyboardType.Number)
                }
                item { ServiceDateField(draft.serviceDate, { update(draft.copy(serviceDate = it)) }, stringResource(R.string.service_date)) }
                if (PdfTicketField.DATE in invalid) item { Text(stringResource(R.string.pdf_invalid_date), color = MaterialTheme.colorScheme.error) }
                item { ReviewField(draft.originName, { update(draft.copy(originName = it)) }, R.string.origin_station, "pdf-origin",
                    error = R.string.pdf_required_field.takeIf { PdfTicketField.ORIGIN in invalid }) }
                item { ReviewField(draft.destinationName, { update(draft.copy(destinationName = it)) }, R.string.destination_station, "pdf-destination",
                    error = (if (draft.destinationName.isBlank()) R.string.pdf_required_field else R.string.pdf_different_stations).takeIf { PdfTicketField.DESTINATION in invalid }) }
                item { ReviewField(draft.departureTime, { update(draft.copy(departureTime = it.trim())) }, R.string.pdf_departure_time, "pdf-departure",
                    error = R.string.pdf_invalid_time.takeIf { PdfTicketField.DEPARTURE in invalid }, keyboardType = KeyboardType.Ascii) }
                item { ReviewField(draft.arrivalTime, { update(draft.copy(arrivalTime = it.trim())) }, R.string.pdf_arrival_time, "pdf-arrival",
                    error = R.string.pdf_invalid_time.takeIf { PdfTicketField.ARRIVAL in invalid }, keyboardType = KeyboardType.Ascii) }
                item { ReviewField(draft.serviceLabel, { update(draft.copy(serviceLabel = it)) }, R.string.pdf_service, "pdf-service") }
                item { ReviewField(draft.carriage, { update(draft.copy(carriage = it)) }, R.string.carriage, "pdf-carriage") }
                item { ReviewField(draft.seat, { update(draft.copy(seat = it)) }, R.string.seat, "pdf-seat") }
                item { ReviewField(draft.reference, { update(draft.copy(reference = it)) }, R.string.pdf_reference, "pdf-reference",
                    error = R.string.pdf_required_field.takeIf { PdfTicketField.REFERENCE in invalid }) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (index < drafts.lastIndex) onReviewChanged(drafts, index + 1) else onConfirm(drafts)
                },
                enabled = draft.isValid && (index < drafts.lastIndex || drafts.all { it.isValid }),
                modifier = Modifier.testTag("pdf-review-confirm"),
            ) {
                Text(stringResource(if (index < drafts.lastIndex) R.string.pdf_next_journey else R.string.pdf_confirm_save))
            }
        },
        dismissButton = {
            Row {
                if (index > 0) {
                    TextButton(onClick = { onReviewChanged(drafts, index - 1) }, modifier = Modifier.testTag("pdf-review-back")) {
                        Text(stringResource(R.string.back))
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("pdf-review-cancel")) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}

@Composable
private fun ReviewField(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    tag: String,
    error: Int? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { { Text(stringResource(it), Modifier.testTag("$tag-error")) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}
