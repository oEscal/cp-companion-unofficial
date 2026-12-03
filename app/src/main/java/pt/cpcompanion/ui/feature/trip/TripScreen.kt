@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package pt.cpcompanion.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDatePickerState
import androidx.core.app.NotificationManagerCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import pt.cpcompanion.R
import pt.cpcompanion.domain.StationTimeZoneResolver
import pt.cpcompanion.model.FavoriteTrip
import pt.cpcompanion.domain.isFutureService
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.Station
import pt.cpcompanion.model.StationBoardEntry
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TicketDirection
import pt.cpcompanion.model.ThemeMode
import pt.cpcompanion.model.TicketActivationMethod
import pt.cpcompanion.model.TicketAutomationState
import pt.cpcompanion.model.TicketSource
import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.model.TrainServiceEntry
import pt.cpcompanion.model.TrainTrip
import pt.cpcompanion.model.isPastPassengerSegment
import pt.cpcompanion.model.segmentIndices
import pt.cpcompanion.ui.feature.tickets.TicketsScreen
import pt.cpcompanion.ui.components.ScrollToTopLazyColumn
import pt.cpcompanion.ui.components.TrainFavoriteButton
import pt.cpcompanion.ui.theme.trainCardPalette
import pt.cpcompanion.ui.theme.actionButtonColors
import pt.cpcompanion.ui.theme.CpExpressiveTheme

internal enum class TripStopVisualState {
    PASSED,
    CURRENT,
    UPCOMING,
    CANCELLED,
}

@Composable
internal fun TripScreen(
    state: MainUiState,
    viewModel: MainViewModel,
    startTracking: (Ticket) -> Unit,
) {
    val screen = state.screen as? AppScreen.TripScreen ?: return
    val favoriteTrip = state.favoriteTrips.firstOrNull {
        it.key == screen.favoriteTripKey && it.trainNumber == screen.trainNumber
    }
    val waitingForFavorite = screen.favoriteTripKey != null && !state.favoriteTripsLoaded
    val trip = state.selectedTrip?.takeUnless { waitingForFavorite }
    if (trip == null) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ServiceDateField(screen.date, viewModel::setTripDate, stringResource(R.string.train_service_date))
            favoriteTrip?.let {
                FavoriteTripSummary(it, validForDate = null, onEdit = null, onRemove = { viewModel.removeFavoriteTrip(it.key) })
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (state.tripLoading || waitingForFavorite) LoadingIndicator() else Text(stringResource(R.string.trip_unavailable))
            }
        }
        return
    }
    val existingTicket = state.tickets.firstOrNull {
        it.id == screen.ticketId && it.serviceDate == trip.serviceDate && it.trainNumber == trip.trainNumber
    }
    val favoriteSegment = favoriteTrip?.segmentIn(trip)
    val canSaveSegment = trip.stops.size >= 2 && (favoriteTrip == null || favoriteSegment != null)
    val initialOriginCode = favoriteTrip?.origin?.code ?: existingTicket?.originStationCode ?: trip.stops.firstOrNull()?.station?.code
    val initialDestinationCode = favoriteTrip?.destination?.code ?: existingTicket?.destinationStationCode ?: trip.stops.lastOrNull()?.station?.code
    val highlightedOriginCode = if (favoriteTrip != null) {
        favoriteSegment?.let { favoriteTrip.origin.code }
    } else existingTicket?.originStationCode
    val highlightedDestinationCode = if (favoriteTrip != null) {
        favoriteSegment?.let { favoriteTrip.destination.code }
    } else existingTicket?.destinationStationCode
    var showTrackingDialog by remember(trip.trainNumber, trip.serviceDate, screen.favoriteTripKey) { mutableStateOf(false) }
    var showFavoriteDialog by remember(trip.trainNumber, trip.serviceDate, screen.favoriteTripKey) { mutableStateOf(false) }
    var editingFavorite by remember(trip.trainNumber, trip.serviceDate, screen.favoriteTripKey) { mutableStateOf(false) }
    val tracking by viewModel.tracking.collectAsStateWithLifecycle()
    val activeSnapshot = tracking?.takeIf {
        it.trainNumber == trip.trainNumber && it.serviceDate == trip.serviceDate
    }
    val futureService = trip.isFutureService()
    val completed = !futureService && (
        activeSnapshot?.phase == PassengerPhase.ARRIVED ||
            trip.status.orEmpty().contains("complete", ignoreCase = true) ||
            trip.status.orEmpty().contains("arrived", ignoreCase = true)
        )
    val currentStopIndex = when {
        futureService -> -1
        completed -> trip.stops.size
        else -> activeSnapshot?.currentStopIndex ?: remember(trip) { inferCurrentStopIndex(trip) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(lifecycleOwner, trip.trainNumber, trip.serviceDate, activeSnapshot?.ticketId) {
        if (activeSnapshot != null) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(30_000)
                viewModel.refreshCurrentTripSilently()
            }
        }
    }

    ScrollToTopLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ServiceDateField(screen.date, viewModel::setTripDate, stringResource(R.string.train_service_date)) }
        item {
            TripHero(
                trip = trip,
                ticket = existingTicket,
                favorite = trip.trainNumber in state.favoriteTrainNumbers,
                onToggleFavorite = { viewModel.toggleFavoriteTrain(trip.trainNumber) },
                canSaveSegment = canSaveSegment,
                createTracking = { showTrackingDialog = true },
                trackExisting = existingTicket?.takeIf { canSaveSegment }?.let { { startTracking(it) } },
                favoriteTrip = { editingFavorite = false; showFavoriteDialog = true },
            )
        }
        if (favoriteTrip != null) {
            item {
                FavoriteTripSummary(
                    favorite = favoriteTrip,
                    validForDate = favoriteSegment != null,
                    onEdit = if (trip.stops.size >= 2) ({ editingFavorite = true; showFavoriteDialog = true }) else null,
                    onRemove = { viewModel.removeFavoriteTrip(favoriteTrip.key) },
                )
            }
        }
        if (activeSnapshot != null) {
            item {
                ExpressiveInfoCard(
                    stringResource(R.string.shared_live_session),
                    stringResource(R.string.shared_live_session_body),
                )
            }
        }
        if (trip.dataStale) {
            item {
                ExpressiveInfoCard(
                    stringResource(R.string.rate_limited),
                    trip.cooldownUntilEpochMillis?.let {
                        stringResource(
                            R.string.rate_limited_resume_at,
                            timeLabel(it, trip.stops.firstOrNull()?.station?.code.orEmpty()),
                        )
                    } ?: stringResource(R.string.rate_limited_waiting),
                )
            }
        }
        if (trip.messages.isNotEmpty()) {
            item { ExpressiveInfoCard(stringResource(R.string.service_message), trip.messages.joinToString("\n")) }
        }
        item { SectionHeader(stringResource(R.string.calling_points), trip.stops.size) }
        itemsIndexed(trip.stops, key = { index, stop -> "$index-${stop.station.code}" }) { index, stop ->
            val visualState = when {
                stop.isSuppressed -> TripStopVisualState.CANCELLED
                index < currentStopIndex -> TripStopVisualState.PASSED
                index == currentStopIndex -> TripStopVisualState.CURRENT
                else -> TripStopVisualState.UPCOMING
            }
            val containerColor = when (visualState) {
                TripStopVisualState.CANCELLED -> MaterialTheme.colorScheme.errorContainer
                TripStopVisualState.PASSED -> MaterialTheme.colorScheme.surfaceContainerLow
                TripStopVisualState.CURRENT -> MaterialTheme.colorScheme.tertiaryContainer
                TripStopVisualState.UPCOMING -> MaterialTheme.colorScheme.surfaceContainerHigh
            }
            val contentColor = when (visualState) {
                TripStopVisualState.CANCELLED -> MaterialTheme.colorScheme.onErrorContainer
                TripStopVisualState.PASSED -> MaterialTheme.colorScheme.onSurfaceVariant
                TripStopVisualState.CURRENT -> MaterialTheme.colorScheme.onTertiaryContainer
                TripStopVisualState.UPCOMING -> MaterialTheme.colorScheme.onSurface
            }
            Card(
                shape = RoundedCornerShape(if (visualState == TripStopVisualState.CURRENT) 30.dp else 22.dp),
                colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(if (visualState == TripStopVisualState.CURRENT) R.drawable.ic_train else R.drawable.ic_station),
                        contentDescription = when (visualState) {
                            TripStopVisualState.CURRENT -> stringResource(R.string.current_stop_description)
                            TripStopVisualState.PASSED -> stringResource(R.string.passed_stop_description)
                            TripStopVisualState.CANCELLED -> stringResource(R.string.suppressed_stop_description)
                            TripStopVisualState.UPCOMING -> stringResource(R.string.upcoming_stop_description)
                        },
                        tint = contentColor,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stop.station.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            when (visualState) {
                                TripStopVisualState.CURRENT -> StatusPill(stringResource(R.string.current_stop), MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)
                                TripStopVisualState.PASSED -> StatusPill(stringResource(R.string.passed_stop), MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
                                TripStopVisualState.CANCELLED -> StatusPill(stringResource(R.string.stop_skipped), MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
                                TripStopVisualState.UPCOMING -> Unit
                            }
                        }
                        Text(stop.station.code, color = contentColor.copy(alpha = .68f))
                        Text(
                            listOfNotNull(
                                stop.scheduledArrival?.let { stringResource(R.string.arrival_short, it) },
                                stop.expectedArrival?.takeIf { it != stop.scheduledArrival }?.let {
                                    stringResource(R.string.eta_short, it)
                                },
                                stop.scheduledDeparture?.let { stringResource(R.string.departure_short, it) },
                                stop.expectedDeparture?.takeIf { it != stop.scheduledDeparture }?.let {
                                    stringResource(R.string.etd_short, it)
                                },
                                stop.platform?.let { stringResource(R.string.platform, it) },
                            ).joinToString(" · "),
                            color = contentColor.copy(alpha = .84f),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (highlightedOriginCode == stop.station.code) {
                                StatusPill(stringResource(R.string.your_origin), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                            }
                            if (highlightedDestinationCode == stop.station.code) {
                                StatusPill(stringResource(R.string.your_destination), MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary)
                            }
                        }
                    }
                    stop.delayMinutes?.takeIf { it > 0 }?.let { delay ->
                        StatusPill(
                            "+$delay min",
                            if (delay >= 10) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                            if (delay >= 10) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onTertiary,
                        )
                    }
                }
            }
        }
    }

    if (showTrackingDialog && canSaveSegment) {
        CreateTrackingTicketDialog(
            trip = trip,
            initialOriginCode = initialOriginCode,
            initialDestinationCode = initialDestinationCode,
            onDismiss = { showTrackingDialog = false },
            onCreate = { origin, destination, carriage, seat ->
                if (viewModel.createTicketForTrip(trip, origin, destination, carriage, seat) != null) {
                    showTrackingDialog = false
                }
            },
        )
    }
    if (showFavoriteDialog) {
        FavoriteTripDialog(
            trip = trip,
            initialOriginCode = initialOriginCode,
            initialDestinationCode = initialDestinationCode,
            editing = editingFavorite,
            onDismiss = { showFavoriteDialog = false },
            onSave = { origin, destination ->
                if (viewModel.saveFavoriteTrip(trip, origin, destination, favoriteTrip?.key?.takeIf { editingFavorite })) {
                    showFavoriteDialog = false
                }
            },
        )
    }
}

@Composable
internal fun TripHero(
    trip: TrainTrip,
    ticket: Ticket?,
    favorite: Boolean,
    onToggleFavorite: () -> Unit,
    canSaveSegment: Boolean,
    createTracking: () -> Unit,
    trackExisting: (() -> Unit)?,
    favoriteTrip: () -> Unit,
) {
    val palette = trainCardPalette(trip.serviceCode, trip.serviceName)
    val delay = trip.overallDelayMinutes
    val normalizedStatus = trip.status?.replace('_', ' ')?.lowercase()?.replaceFirstChar { it.uppercase() }
    val (statusContainer, statusContent) = when {
        normalizedStatus.orEmpty().contains("complete", ignoreCase = true) ||
            normalizedStatus.orEmpty().contains("arrived", ignoreCase = true) ->
            MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.onSecondary
        normalizedStatus.orEmpty().contains("transit", ignoreCase = true) ->
            MaterialTheme.colorScheme.tertiary to MaterialTheme.colorScheme.onTertiary
        normalizedStatus.orEmpty().contains("station", ignoreCase = true) ->
            MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = palette.container,
            contentColor = palette.content,
        ),
        shape = RoundedCornerShape(40.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.service_train_number, trip.serviceName ?: stringResource(R.string.train), trip.trainNumber),
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.weight(1f),
                )
                TrainFavoriteButton(trip.trainNumber, favorite, onToggleFavorite)
            }
            Text(
                stringResource(
                    R.string.route_between,
                    trip.stops.firstOrNull()?.station?.name ?: stringResource(R.string.unknown_origin),
                    trip.stops.lastOrNull()?.station?.name ?: stringResource(R.string.unknown_destination),
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    trip.isFutureService() -> StatusPill(stringResource(R.string.upcoming), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                    delay == null -> StatusPill(stringResource(R.string.delay_unknown), MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
                    delay > 0 -> StatusPill(
                        stringResource(R.string.minutes_late, delay),
                        if (delay >= 10) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        if (delay >= 10) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onTertiary,
                    )
                    else -> StatusPill(stringResource(R.string.on_time), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                }
                normalizedStatus?.let { StatusPill(it, statusContainer, statusContent) }
            }
            StatusPill(
                text = LocalDate.parse(trip.serviceDate).format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy")),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                icon = R.drawable.ic_calendar,
            )
            ticket?.let {
                Text(it.automationStatusLabel(), color = palette.content.copy(alpha = .8f))
                val seatText = listOfNotNull(
                    it.carriage?.let { c -> stringResource(R.string.carriage_value, c) },
                    it.seat?.let { seat -> stringResource(R.string.seat_value, seat) },
                ).joinToString(" · ")
                if (seatText.isNotBlank()) {
                    StatusPill(
                        seatText,
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                        icon = R.drawable.ic_seat,
                    )
                }
            }
            if (ticket == null) {
                Button(onClick = createTracking, enabled = canSaveSegment, colors = palette.actionButtonColors()) {
                    Text(stringResource(R.string.save_passenger_segment))
                }
            } else {
                Button(
                    onClick = trackExisting ?: {},
                    enabled = trackExisting != null,
                    colors = palette.actionButtonColors(),
                ) { Text(stringResource(R.string.track_now)) }
            }
            Button(
                onClick = favoriteTrip,
                enabled = trip.stops.size >= 2,
                colors = palette.actionButtonColors(),
            ) { Text(stringResource(R.string.favorite_trip_action)) }
        }
    }
}

@Composable
internal fun FavoriteTripSummary(
    favorite: FavoriteTrip,
    validForDate: Boolean?,
    onEdit: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.favorite_trip), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.route_between, favorite.origin.name, favorite.destination.name))
            if (validForDate == false) {
                Text(stringResource(R.string.favorite_trip_route_unavailable), color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onEdit ?: {}, enabled = onEdit != null) { Text(stringResource(R.string.edit_favorite_trip)) }
                TextButton(onClick = onRemove) { Text(stringResource(R.string.remove_favorite_trip)) }
            }
        }
    }
}

@Composable
internal fun FavoriteTripDialog(
    trip: TrainTrip,
    initialOriginCode: String? = trip.stops.firstOrNull()?.station?.code,
    initialDestinationCode: String? = trip.stops.lastOrNull()?.station?.code,
    editing: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    TripSegmentDialog(
        trip = trip,
        initialOriginCode = initialOriginCode,
        initialDestinationCode = initialDestinationCode,
        title = stringResource(if (editing) R.string.edit_favorite_trip else R.string.favorite_trip_action),
        body = stringResource(R.string.favorite_trip_body),
        includeTicketDetails = false,
        onDismiss = onDismiss,
        onSave = { origin, destination, _, _ -> onSave(origin, destination) },
    )
}

@Composable
internal fun CreateTrackingTicketDialog(
    trip: TrainTrip,
    initialOriginCode: String? = trip.stops.firstOrNull()?.station?.code,
    initialDestinationCode: String? = trip.stops.lastOrNull()?.station?.code,
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String) -> Unit,
) {
    TripSegmentDialog(
        trip = trip,
        initialOriginCode = initialOriginCode,
        initialDestinationCode = initialDestinationCode,
        title = stringResource(R.string.save_passenger_journey),
        body = stringResource(R.string.save_passenger_journey_body),
        includeTicketDetails = true,
        onDismiss = onDismiss,
        onSave = onCreate,
    )
}

@Composable
private fun TripSegmentDialog(
    trip: TrainTrip,
    initialOriginCode: String?,
    initialDestinationCode: String?,
    title: String,
    body: String,
    includeTicketDetails: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
) {
    var selectedOriginCode by rememberSaveable(trip.trainNumber, trip.serviceDate, initialOriginCode, initialDestinationCode) {
        mutableStateOf(initialOriginCode)
    }
    var selectedDestinationCode by rememberSaveable(trip.trainNumber, trip.serviceDate, initialOriginCode, initialDestinationCode) {
        mutableStateOf(initialDestinationCode)
    }
    var carriage by rememberSaveable { mutableStateOf("") }
    var seat by rememberSaveable { mutableStateOf("") }

    val originOptions = trip.stops.dropLast(1).distinctBy { it.station.code }.map { stop ->
        SearchableDropdownOption(
            key = stop.station.code,
            label = stop.station.name,
            searchText = "${stop.station.name} ${stop.station.code}",
        )
    }
    val originIndex = trip.stops.indexOfFirst { it.station.code == selectedOriginCode }
    val destinationOptions = if (originIndex >= 0) {
        trip.stops.drop(originIndex + 1).distinctBy { it.station.code }.map { stop ->
            SearchableDropdownOption(
                key = stop.station.code,
                label = stop.station.name,
                searchText = "${stop.station.name} ${stop.station.code}",
            )
        }
    } else {
        emptyList()
    }

    val validSegment = trip.segmentIndices(selectedOriginCode, selectedDestinationCode) != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(body)
                SearchableDropdownField(
                    label = stringResource(R.string.origin_station),
                    modifier = Modifier.testTag("trip-segment-origin"),
                    selectedKey = selectedOriginCode,
                    options = originOptions,
                    onSelected = { option ->
                        selectedOriginCode = option?.key
                        if (option != null && trip.segmentIndices(selectedOriginCode, selectedDestinationCode) == null) {
                            selectedDestinationCode = null
                        }
                    },
                )
                SearchableDropdownField(
                    label = stringResource(R.string.destination_station),
                    modifier = Modifier.testTag("trip-segment-destination"),
                    selectedKey = selectedDestinationCode,
                    options = destinationOptions,
                    onSelected = { option -> selectedDestinationCode = option?.key },
                    enabled = selectedOriginCode != null && destinationOptions.isNotEmpty(),
                    stateKey = selectedOriginCode,
                )
                if (!validSegment) {
                    Text(stringResource(R.string.choose_valid_passenger_segment), color = MaterialTheme.colorScheme.error)
                }
                if (includeTicketDetails) {
                    OutlinedTextField(carriage, { carriage = it }, label = { Text(stringResource(R.string.carriage_optional)) }, singleLine = true)
                    OutlinedTextField(seat, { seat = it }, label = { Text(stringResource(R.string.seat_optional)) }, singleLine = true)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val origin = selectedOriginCode ?: return@Button
                    val destination = selectedDestinationCode ?: return@Button
                    onSave(origin, destination, carriage, seat)
                },
                enabled = validSegment,
                modifier = Modifier.testTag(if (includeTicketDetails) "passenger-segment-save" else "favorite-trip-save"),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag(if (includeTicketDetails) "passenger-segment-cancel" else "favorite-trip-cancel"),
            ) { Text(stringResource(R.string.cancel)) }
        },
    )
}
