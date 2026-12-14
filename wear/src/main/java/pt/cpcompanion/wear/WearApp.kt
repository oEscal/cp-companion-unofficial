package pt.cpcompanion.wear

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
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
    synchronizing: Boolean,
    onSelect: (String?) -> Unit,
    onEnableNotifications: () -> Unit,
    onPromotionSettings: () -> Unit,
    onSync: () -> Unit,
    onShowNotification: (String) -> Unit,
    alertVibrationEnabled: Boolean = true,
    onAlertSettings: () -> Unit = {},
    tripOpenRequest: Long = 0,
    promotionSupported: Boolean = Build.VERSION.SDK_INT >= 37,
) {
    var showNotices by rememberSaveable { mutableStateOf(false) }
    BackHandler(selectedTicketId != null && !showNotices) { onSelect(null) }
    BackHandler(showNotices) { showNotices = false }
    val context = LocalContext.current
    val activity = LocalActivity.current
    var notices by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(showNotices) {
        notices = if (showNotices) withContext(Dispatchers.IO) {
            context.assets.open("third-party-notices.txt").bufferedReader().use { it.readText().chunked(1500) }
        } else emptyList()
    }
    val entry = entries[selectedTicketId]
    val journey = entry?.update?.journey
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val countdownVisible = !showNotices && journey != null && entry.update.lifecycle == WearLifecycle.ACTIVE
    var now by remember(selectedTicketId) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycle, countdownVisible) {
        if (!countdownVisible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1_000)
            }
        }
    }
    val state = rememberTransformingLazyColumnState()
    LaunchedEffect(selectedTicketId, showNotices, journey?.hasSeatHeader(now), journey?.isOnBoard, tripOpenRequest) {
        state.scrollToItem(0)
    }
    MaterialTheme {
        WearSwipeDismiss(screenKey = if (showNotices) "notices" else selectedTicketId, onDismissed = {
            when {
                showNotices -> showNotices = false
                selectedTicketId != null -> onSelect(null)
                else -> activity?.finish()
            }
        }) {
            AppScaffold {
                ScreenScaffold(scrollState = state) { scaffoldPadding ->
                    // Key the gesture state to the screen so an interrupted pull never carries over.
                    androidx.compose.runtime.key(selectedTicketId, showNotices) {
                        PullToRefresh(refreshing = synchronizing && !showNotices, enabled = !showNotices,
                            onRefresh = onSync) {
                            TransformingLazyColumn(
                                state = state,
                                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp,
                                    top = scaffoldPadding.calculateTopPadding() + 8.dp,
                                    bottom = scaffoldPadding.calculateBottomPadding() + 24.dp),
                                verticalArrangement = Arrangement.Top,
                            ) {
                                if (showNotices) {
                                    item { Label(stringResource(R.string.notices)) }
                                    // Paragraph-sized rows keep the long notice document scrollable on a watch.
                                    notices.forEach { paragraph -> item { Text(paragraph, fontSize = 12.sp) } }
                                } else {
                                    if (selectedTicketId == null && !notificationsEnabled) {
                                        item { Info(stringResource(R.string.notifications_disabled)) }
                                        item { WatchButton(stringResource(R.string.enable_notifications), onEnableNotifications) }
                                    } else if (selectedTicketId == null && !alertVibrationEnabled) {
                                        item { Info(stringResource(R.string.alert_vibration_disabled)) }
                                        item { WatchButton(stringResource(R.string.alert_channel), onAlertSettings) }
                                    } else if (selectedTicketId == null && promotionSupported && !promotionEnabled) {
                                        item { Info(stringResource(R.string.promotion_disabled)) }
                                        item { WatchButton(stringResource(R.string.live_update_settings), onPromotionSettings) }
                                    }
                                    if (!loaded) item { Info(stringResource(R.string.loading)) }
                                    else if (selectedTicketId != null) {
                                        if (journey == null || entry.update.lifecycle != WearLifecycle.ACTIVE) {
                                            item { Info(stringResource(R.string.trip_unavailable)) }
                                        } else {
                                            item { Section { TripHeader(journey, now) } }
                                            if (journey.hasSeatHeader(now)) {
                                                item { BoardingValues(journey) }
                                            }
                                            item { Section { JourneyBadges(journey) } }
                                            item { Section { JourneyStatus(journey, entry.update.lifecycle == WearLifecycle.ACTIVE && journey.isStale(now)) } }
                                            item { Section { JourneyRoute(journey) } }
                                            item { JourneyProgress(journey) }
                                            item { Section { JourneyTimes(journey) } }
                                            if (!journey.hasSeatHeader(now)) item { BoardingValues(journey, large = false) }
                                            journey.messages.distinct().forEach { message -> item { Section { Info(message) } } }
                                            if (entry.dismissed && entry.update.lifecycle == WearLifecycle.ACTIVE) {
                                                item { WatchButton(stringResource(R.string.show_notification)) { onShowNotification(selectedTicketId) } }
                                            }
                                            item { Section { Info(journey.serviceDate) } }
                                            itemsIndexed(journey.stops, key = { index, stop -> "$index:${stop.code}" }) { index, _ ->
                                                StationRow(journey, index)
                                            }
                                        }
                                    } else {
                                        item { Section { Label(stringResource(R.string.app_name)) } }
                                        val journeys = entries.values.filter { it.update.journey != null && it.update.lifecycle == WearLifecycle.ACTIVE }
                                            .sortedByDescending { it.update.revision }
                                        if (journeys.isEmpty()) {
                                            item { Label(stringResource(R.string.no_journeys)) }
                                            item { Info(stringResource(R.string.phone_tracking_hint)) }
                                        }
                                        journeys.forEach { saved ->
                                            item {
                                                val trip = requireNotNull(saved.update.journey)
                                                Section {
                                                    Button(onClick = { onSelect(saved.update.ticketId) }, modifier = Modifier.fillMaxWidth(),
                                                        colors = ButtonDefaults.filledTonalButtonColors()) {
                                                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                            TrainHeading(trip)
                                                            Text("${trip.originName} → ${trip.destinationName}", fontSize = 13.sp, textAlign = TextAlign.Center)
                                                            JourneyProgress(trip)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (selectedTicketId == null) item {
                                        Button(onClick = { showNotices = true }, modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.childButtonColors()) {
                                            Text(stringResource(R.string.notices), fontSize = 12.sp, textAlign = TextAlign.Center)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoardingValues(journey: WearJourney, large: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).background(TrackGreen.copy(alpha = .14f), RoundedCornerShape(16.dp)).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SeatValue(stringResource(R.string.carriage), journey.carriage, "boarding-carriage", large)
        }
        Column(Modifier.weight(1f).background(TrackBlue.copy(alpha = .14f), RoundedCornerShape(16.dp)).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SeatValue(stringResource(R.string.seat), journey.seat, "boarding-seat", large)
        }
    }
}

@Composable
private fun SeatValue(label: String, value: String?, tag: String, large: Boolean) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    val shown = value?.takeIf(String::isNotBlank)
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = if (large) 56.dp else 24.dp),
        contentAlignment = Alignment.Center) {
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
private fun Section(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) { content() }

@Composable
private fun Label(value: String) = Text(value, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)

@Composable
private fun Info(value: String) = Text(value, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)

@Composable
private fun WatchButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(label, textAlign = TextAlign.Center) }
}
