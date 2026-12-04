package pt.cpcompanion.wear

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import pt.cpcompanion.wear.shared.WatchEntry
import pt.cpcompanion.wear.shared.WearJourney
import pt.cpcompanion.wear.shared.WearLifecycle

@Composable
internal fun WearApp(
    entries: Map<String, WatchEntry>,
    loaded: Boolean,
    selectedTicketId: String?,
    notificationsEnabled: Boolean,
    promotionEnabled: Boolean,
    onSelect: (String?) -> Unit,
    onEnableNotifications: () -> Unit,
    onPromotionSettings: () -> Unit,
    onSync: () -> Unit,
    onShowNotification: (String) -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    var showNotices by rememberSaveable { mutableStateOf(false) }
    BackHandler(showNotices) { showNotices = false }
    val context = LocalContext.current
    var notices by remember { mutableStateOf("") }
    LaunchedEffect(showNotices) {
        if (showNotices) notices = withContext(Dispatchers.IO) {
            context.assets.open("third-party-notices.txt").bufferedReader().use { it.readText() }
        }
    }
    val entry = entries[selectedTicketId]
    val journey = entry?.update?.journey
    val state = rememberTransformingLazyColumnState()
    LaunchedEffect(selectedTicketId, showNotices, journey?.showsSeat(now)) { state.scrollToItem(0) }
    MaterialTheme {
        AppScaffold {
            ScreenScaffold(scrollState = state) { scaffoldPadding ->
                TransformingLazyColumn(
                    state = state,
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp,
                        top = scaffoldPadding.calculateTopPadding() + 8.dp,
                        bottom = scaffoldPadding.calculateBottomPadding() + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showNotices) {
                        item { WatchButton(stringResource(R.string.back)) { showNotices = false } }
                        item { Label(stringResource(R.string.notices)) }
                        // Paragraph-sized rows keep the long notice document scrollable on a watch.
                        notices.chunked(1500).forEach { paragraph -> item { Text(paragraph, fontSize = 12.sp) } }
                    } else {
                        if (selectedTicketId == null && !notificationsEnabled) {
                            item { Info(stringResource(R.string.notifications_disabled)) }
                            item { WatchButton(stringResource(R.string.enable_notifications), onEnableNotifications) }
                        } else if (selectedTicketId == null && !promotionEnabled) {
                            item { Info(stringResource(R.string.promotion_disabled)) }
                            item { WatchButton(stringResource(R.string.live_update_settings), onPromotionSettings) }
                        }
                        if (!loaded) item { Info(stringResource(R.string.loading)) }
                        else if (selectedTicketId != null) {
                            if (journey == null || entry.update.lifecycle == WearLifecycle.REMOVED) {
                                item { Info(stringResource(R.string.trip_unavailable)) }
                                item { WatchButton(stringResource(R.string.back)) { onSelect(null) } }
                            } else {
                                item { Label(listOfNotNull(journey.serviceLabel, stringResource(R.string.train_number, journey.trainNumber)).joinToString(" · ")) }
                                if (journey.showsSeat(now)) {
                                    item { BoardingValues(journey) }
                                    journey.platform?.takeIf(String::isNotBlank)?.let {
                                        item { Label(stringResource(R.string.platform_value, it)) }
                                    }
                                }
                                item { Info("${journey.originName} → ${journey.destinationName}\n${journey.serviceDate}") }
                                item { Info(stringResource(phaseLabel(journey.phase))) }
                                journey.platform?.takeIf { it.isNotBlank() && !journey.showsSeat(now) }?.let {
                                    item { Label(stringResource(R.string.platform_value, it)) }
                                }
                                if (journey.isStale(now)) item { Info(stringResource(R.string.stale_data)) }
                                item { Info(stringResource(R.string.updated_ago, ((now - journey.lastSuccessfulFetchEpochMillis).coerceAtLeast(0) / 60_000).toInt())) }
                                item { Times(journey) }
                                journey.delayMinutes?.let { item { Info(stringResource(R.string.delay_minutes, it)) } }
                                journey.nextStopName?.let { item { Info(stringResource(R.string.next_stop_value, it)) } }
                                if (!journey.showsSeat(now)) item { BoardingValues(journey, large = false) }
                                journey.messages.distinct().forEach { message -> item { Info(message) } }
                                if (entry.dismissed && entry.update.lifecycle == WearLifecycle.ACTIVE) {
                                    item { WatchButton(stringResource(R.string.show_notification)) { onShowNotification(selectedTicketId) } }
                                }
                                item { Label(stringResource(R.string.calling_points)) }
                                itemsIndexed(journey.stops, key = { index, stop -> "$index:${stop.code}" }) { index, stop ->
                                    val inSegment = index in (journey.passengerOriginIndex ?: 0)..
                                        (journey.passengerDestinationIndex ?: journey.stops.lastIndex)
                                    Column(Modifier.fillMaxWidth()
                                        .background(if (inSegment) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.background, RoundedCornerShape(16.dp))
                                        .padding(12.dp)) {
                                        Text(stop.name, fontWeight = if (inSegment) FontWeight.Bold else FontWeight.Normal)
                                        when (index) {
                                            journey.passengerOriginIndex -> Text(stringResource(R.string.board_here), color = MaterialTheme.colorScheme.primary)
                                            journey.passengerDestinationIndex -> Text(stringResource(R.string.leave_here), color = MaterialTheme.colorScheme.primary)
                                        }
                                        if (stop.name == journey.nextStopName) Text(stringResource(R.string.next_stop_value, stop.name))
                                        if (index <= (journey.currentStopIndex ?: -1)) Text(stringResource(R.string.passed_stop))
                                        val scheduled = listOfNotNull(stop.scheduledArrival, stop.scheduledDeparture).distinct().joinToString(" / ") { stopTime(it) }
                                        val expected = listOfNotNull(stop.expectedArrival, stop.expectedDeparture).distinct().joinToString(" / ") { stopTime(it) }
                                        if (scheduled.isNotBlank()) Text("${stringResource(R.string.scheduled)} $scheduled")
                                        if (expected.isNotBlank()) Text("${stringResource(R.string.expected)} $expected")
                                        stop.platform?.let { Text(stringResource(R.string.platform_value, it)) }
                                        if (stop.suppressed) Text(stringResource(R.string.suppressed_stop))
                                    }
                                }
                                item { WatchButton(stringResource(R.string.back)) { onSelect(null) } }
                            }
                        } else {
                            item { Label(stringResource(R.string.app_name)) }
                            val journeys = entries.values.filter { it.update.journey != null && it.update.lifecycle != WearLifecycle.REMOVED }
                                .sortedWith(compareBy<WatchEntry> { it.update.lifecycle != WearLifecycle.ACTIVE }.thenByDescending { it.update.revision })
                            if (journeys.isEmpty()) {
                                item { Label(stringResource(R.string.no_journeys)) }
                                item { Info(stringResource(R.string.phone_tracking_hint)) }
                            }
                            journeys.forEach { saved ->
                                item {
                                    val trip = requireNotNull(saved.update.journey)
                                    WatchButton("${stringResource(R.string.train_number, trip.trainNumber)}\n${trip.originName} → ${trip.destinationName}") {
                                        onSelect(saved.update.ticketId)
                                    }
                                }
                            }
                        }
                        item { WatchButton(stringResource(R.string.sync_phone), onSync) }
                        item { WatchButton(stringResource(R.string.notices)) { showNotices = true } }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoardingValues(journey: WearJourney, large: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            SeatValue(stringResource(R.string.carriage), journey.carriage, "boarding-carriage", large)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            SeatValue(stringResource(R.string.seat), journey.seat, "boarding-seat", large)
        }
    }
}

@Composable
private fun SeatValue(label: String, value: String?, tag: String, large: Boolean) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    val shown = value?.takeIf(String::isNotBlank)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val size = if (large && shown != null) (maxWidth.value / (shown.length * 0.7f * scale)).coerceIn(20f, 44f) else 16f
        Text(
            text = shown ?: stringResource(R.string.not_provided),
            modifier = Modifier.fillMaxWidth().testTag(tag), fontSize = size.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Times(journey: WearJourney) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Label(stringResource(R.string.departure))
        Info("${stringResource(R.string.scheduled)} ${time(journey.scheduledOriginEpochMillis, journey.eventTimeZoneId)}\n" +
            "${stringResource(R.string.expected)} ${time(journey.expectedOriginEpochMillis, journey.eventTimeZoneId)}")
        Label(stringResource(R.string.arrival))
        Info("${stringResource(R.string.scheduled)} ${time(journey.scheduledDestinationEpochMillis, journey.eventTimeZoneId)}\n" +
            "${stringResource(R.string.expected)} ${time(journey.expectedDestinationEpochMillis, journey.eventTimeZoneId)}")
    }
}

@Composable
private fun Label(value: String) = Text(value, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)

@Composable
private fun Info(value: String) = Text(value, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)

@Composable
private fun WatchButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(label, textAlign = TextAlign.Center) }
}

private fun time(epoch: Long?, zone: String): String = epoch?.let {
    runCatching { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of(zone)).format(Instant.ofEpochMilli(it)) }.getOrNull()
} ?: "—"

private fun stopTime(value: String): String = value.substringAfter('T').take(5)
