package pt.cpcompanion.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.wear.shared.WearJourney

internal val TrackGreen = Color(0xFF8ADEB0)
internal val TrackBlue = Color(0xFF92C9FF)
internal val TrackAmber = Color(0xFFFFCE85)
internal val TrackRed = Color(0xFFFFB4AB)

@Composable
internal fun TrainHeading(journey: WearJourney, compact: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_train), null, Modifier.size(if (compact) 16.dp else 20.dp), tint = TrackGreen)
        Spacer(Modifier.width(6.dp))
        Text(journey.trainHeadingText(),
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            fontSize = if (compact) 13.sp else 16.sp)
    }
}

@Composable
internal fun TripHeader(journey: WearJourney, now: Long) {
    val target = journey.arrivalTarget()
    if (target == null && !journey.hasSeatHeader(now)) {
        TrainHeading(journey)
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { TrainHeading(journey, compact = true) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(when {
                journey.isStale(now) -> R.string.expected
                journey.isOnBoard -> R.string.destination_countdown
                else -> R.string.train_countdown
            }),
                fontSize = 11.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val seconds = target?.let { countdownSeconds(it, now) }
            val value = when {
                target == null -> "—"
                journey.isStale(now) -> time(target, journey.eventTimeZoneId) ?: "—"
                seconds == 0L -> stringResource(R.string.due_now)
                else -> countdownText(requireNotNull(seconds))
            }
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val scale = LocalDensity.current.fontScale
                val maxSize = if (seconds == 0L || journey.isStale(now)) 20f else 28f
                val size = (maxWidth.value / (value.length * .65f * scale)).coerceIn(14f, maxSize)
                Text(value, fontSize = size.sp,
                    fontWeight = FontWeight.Bold, color = if (journey.isStale(now)) TrackAmber else TrackGreen,
                    textAlign = TextAlign.Center, modifier = Modifier.testTag("arrival-countdown"))
            }
        }
    }
}

@Composable
internal fun JourneyStatus(journey: WearJourney, stale: Boolean) {
    val color = when {
        journey.phase == PassengerPhase.CANCELLED -> TrackRed
        stale || (journey.delayMinutes ?: 0) > 0 -> TrackAmber
        else -> TrackGreen
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(6.dp)) { drawCircle(color) }
        Spacer(Modifier.width(6.dp))
        Text(stringResource(phaseLabel(journey.phase)), color = color, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
    if (stale) Text(stringResource(if (journey.dataStale) R.string.stale_short else R.string.waiting_for_phone), Modifier.fillMaxWidth(),
        color = TrackAmber, fontSize = 12.sp, textAlign = TextAlign.Center)
}

@Composable
internal fun JourneyRoute(journey: WearJourney) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(18.dp))
        .padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(journey.originName, fontSize = 14.sp)
        Text("↓", color = TrackGreen, fontSize = 14.sp)
        Text(journey.destinationName, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun JourneyProgress(journey: WearJourney) {
    val progress = (journey.progress.toFloat() / journey.progressMax.coerceAtLeast(1)).coerceIn(0f, 1f)
    val track = MaterialTheme.colorScheme.outline
    // Progress is supplied for the active tracking leg, which can be the approach to boarding.
    val description = stringResource(R.string.journey_progress, (progress * 100).toInt())
    Canvas(Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 8.dp).semantics { contentDescription = description }) {
        val start = Offset(5.dp.toPx(), center.y)
        val end = Offset(size.width - 5.dp.toPx(), center.y)
        val train = Offset(start.x + (end.x - start.x) * progress, center.y)
        drawLine(track, start, end, 3.dp.toPx(), StrokeCap.Round)
        drawLine(TrackGreen, start, train, 3.dp.toPx(), StrokeCap.Round)
        drawCircle(track, 3.dp.toPx(), end)
        drawCircle(TrackGreen, 3.dp.toPx(), start)
        drawCircle(TrackBlue, 6.dp.toPx(), train)
        drawCircle(Color.Black, 2.dp.toPx(), train)
    }
}

@Composable
internal fun JourneyBadges(journey: WearJourney) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        journey.platform?.takeIf(String::isNotBlank)?.let {
            Badge(stringResource(R.string.platform_value, it), TrackBlue, Modifier.weight(1f, fill = false))
        }
        journey.delayMinutes?.takeIf { it > 0 }?.let {
            Badge(stringResource(R.string.delay_short, it), TrackAmber, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun Badge(text: String, color: Color, modifier: Modifier) {
    Text(text, modifier.background(color.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
        .padding(horizontal = 10.dp, vertical = 5.dp), color = color, fontSize = 12.sp,
        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
}

@Composable
internal fun JourneyTimes(journey: WearJourney) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.departure), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TimePair(time(journey.scheduledOriginEpochMillis, journey.eventTimeZoneId),
                time(journey.expectedOriginEpochMillis, journey.eventTimeZoneId), large = true)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.arrival), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TimePair(time(journey.scheduledDestinationEpochMillis, journey.eventTimeZoneId),
                time(journey.expectedDestinationEpochMillis, journey.eventTimeZoneId), large = true)
        }
    }
}

@Composable
private fun TimePair(scheduled: String?, expected: String?, large: Boolean = false) {
    val changed = expected != null && scheduled != null && expected != scheduled
    if (changed) {
        val originalDescription = stringResource(R.string.scheduled_time, scheduled)
        Text(scheduled, color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp, textDecoration = TextDecoration.LineThrough,
            modifier = Modifier.semantics { contentDescription = originalDescription })
    }
    val shown = expected ?: scheduled ?: "—"
    val description = stringResource(if (expected != null) R.string.expected_time else R.string.scheduled_time, shown)
    Text(shown, fontSize = if (large) 22.sp else 13.sp,
        color = if (changed) TrackAmber else MaterialTheme.colorScheme.onSurface,
        fontWeight = if (large) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier.semantics { contentDescription = description })
}

@Composable
internal fun StationRow(journey: WearJourney, index: Int) {
    val stop = journey.stops[index]
    val position = journey.stopPosition(index)
    val segment = index in (journey.passengerOriginIndex ?: 0)..
        (journey.passengerDestinationIndex ?: journey.stops.lastIndex)
    val color = when (position) {
        StopPosition.PASSED -> TrackGreen
        StopPosition.NEXT -> TrackBlue
        StopPosition.SUPPRESSED -> TrackRed
        StopPosition.AHEAD -> MaterialTheme.colorScheme.outline
    }
    val status = stringResource(when (position) {
        StopPosition.PASSED -> R.string.passed_stop
        StopPosition.NEXT -> R.string.next_stop
        StopPosition.SUPPRESSED -> R.string.suppressed_stop
        StopPosition.AHEAD -> R.string.upcoming_stop
    })
    val rail = MaterialTheme.colorScheme.outline
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("station-$index")
        .semantics(mergeDescendants = true) { stateDescription = status }) {
        Canvas(Modifier.width(28.dp).fillMaxHeight()) {
            val node = Offset(center.x, 23.dp.toPx())
            if (index > 0) drawLine(
                if (index <= (journey.currentStopIndex ?: -1)) TrackGreen else rail,
                Offset(center.x, 0f), node, 2.dp.toPx())
            if (index < journey.stops.lastIndex) drawLine(
                if (index < (journey.currentStopIndex ?: -1)) TrackGreen else rail,
                node, Offset(center.x, size.height), 2.dp.toPx())
            drawCircle(Color.Black, 10.dp.toPx(), node)
            when (position) {
                StopPosition.PASSED -> {
                    drawCircle(color, 8.dp.toPx(), node)
                    val tick = Path().apply {
                        moveTo(node.x - 4.dp.toPx(), node.y)
                        lineTo(node.x - 1.dp.toPx(), node.y + 3.dp.toPx())
                        lineTo(node.x + 4.dp.toPx(), node.y - 3.dp.toPx())
                    }
                    drawPath(tick, Color.Black, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                }
                StopPosition.NEXT -> {
                    drawCircle(color.copy(alpha = .2f), 12.dp.toPx(), node)
                    drawCircle(color, 7.dp.toPx(), node, style = Stroke(2.dp.toPx()))
                    drawCircle(color, 3.dp.toPx(), node)
                }
                StopPosition.SUPPRESSED -> {
                    drawLine(color, node - Offset(4.dp.toPx(), 4.dp.toPx()),
                        node + Offset(4.dp.toPx(), 4.dp.toPx()), 2.dp.toPx())
                    drawLine(color, node + Offset(-4.dp.toPx(), 4.dp.toPx()),
                        node + Offset(4.dp.toPx(), -4.dp.toPx()), 2.dp.toPx())
                }
                StopPosition.AHEAD -> drawCircle(color, if (segment) 6.dp.toPx() else 4.dp.toPx(),
                    node, style = Stroke(2.dp.toPx()))
            }
        }
        Column(Modifier.weight(1f).padding(bottom = 6.dp)
            .background(if (segment) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent, RoundedCornerShape(12.dp))
            .padding(10.dp)) {
            Text(stop.name, fontSize = 14.sp, fontWeight = if (segment) FontWeight.Bold else FontWeight.Normal,
                color = if (position == StopPosition.PASSED) TrackGreen else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (stop.suppressed) TextDecoration.LineThrough else null)
            when (index) {
                journey.passengerOriginIndex -> Text(stringResource(R.string.board_here), fontSize = 11.sp, color = TrackBlue)
                journey.passengerDestinationIndex -> Text(stringResource(R.string.leave_here), fontSize = 11.sp, color = TrackBlue)
                else -> if (position == StopPosition.NEXT) Text(stringResource(R.string.next_stop), fontSize = 11.sp, color = TrackBlue)
            }
            val scheduled = listOfNotNull(stop.scheduledArrival, stop.scheduledDeparture).map(::stopTime).distinct().joinToString(" / ").ifBlank { null }
            val expected = listOfNotNull(stop.expectedArrival, stop.expectedDeparture).map(::stopTime).distinct().joinToString(" / ").ifBlank { null }
            if (scheduled != null || expected != null) TimePair(scheduled, expected)
            stop.platform?.takeIf {
                it.isNotBlank() && (index == journey.passengerOriginIndex || index == journey.passengerDestinationIndex)
            }?.let {
                Text(stringResource(R.string.platform_value, it), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun time(epoch: Long?, zone: String): String? = epoch?.let {
    runCatching { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of(zone)).format(Instant.ofEpochMilli(it)) }.getOrNull()
}

private fun stopTime(value: String): String = value.substringAfter('T').take(5)
