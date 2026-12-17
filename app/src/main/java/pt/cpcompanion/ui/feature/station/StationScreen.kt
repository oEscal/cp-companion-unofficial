@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package pt.cpcompanion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import pt.cpcompanion.R
import pt.cpcompanion.domain.StationTimeZoneResolver
import pt.cpcompanion.domain.TrainType
import pt.cpcompanion.domain.expectedEventTime
import pt.cpcompanion.domain.isFinished
import pt.cpcompanion.domain.isVisibleOnBoard
import pt.cpcompanion.domain.matchesBoardFilters
import pt.cpcompanion.model.StationBoardEntry
import pt.cpcompanion.ui.components.ScrollToTopLazyColumn
import pt.cpcompanion.ui.components.BoardTimeRange
import pt.cpcompanion.ui.components.TrainFavoriteButton
import pt.cpcompanion.ui.theme.labelResource
import pt.cpcompanion.ui.theme.trainCardPalette

@Composable
internal fun StationScreen(state: MainUiState, viewModel: MainViewModel) {
    val screen = state.screen as? AppScreen.StationScreen
    val lifecycleOwner = LocalLifecycleOwner.current
    var query by rememberSaveable(screen?.station?.code) { mutableStateOf("") }
    var showPast by rememberSaveable(screen?.station?.code, state.stationBoardDate) { mutableStateOf(false) }
    var filtersExpanded by rememberSaveable(screen?.station?.code) { mutableStateOf(false) }
    var selectedTypeNames by rememberSaveable(screen?.station?.code) { mutableStateOf("") }
    var fromMinute by rememberSaveable(screen?.station?.code) { mutableStateOf<Int?>(null) }
    var untilMinute by rememberSaveable(screen?.station?.code) { mutableStateOf<Int?>(null) }
    val selectedTypes = remember(selectedTypeNames) {
        selectedTypeNames.split(',').filter(String::isNotBlank).map(TrainType::valueOf).toSet()
    }
    val boardTypes = remember(state.stationBoard) {
        state.stationBoard.mapTo(mutableSetOf()) { TrainType.resolve(it.serviceCode, it.serviceName) }
    }
    val availableTypes = remember(boardTypes, selectedTypes) { (boardTypes + selectedTypes).sortedBy(TrainType::ordinal) }
    val hasFilters = selectedTypes.isNotEmpty() || fromMinute != null || untilMinute != null
    val stationZone = screen?.station?.let { StationTimeZoneResolver.resolve(it) } ?: ZoneId.systemDefault()
    var now by remember(stationZone) { mutableStateOf(ZonedDateTime.now(stationZone)) }
    val selectedDate = runCatching { LocalDate.parse(state.stationBoardDate) }.getOrDefault(now.toLocalDate())
    val normalizedQuery = query.trim().lowercase().removeAccents()
    val filtered = remember(state.stationBoard, state.boardDepartures, selectedDate, showPast, now, selectedTypes, fromMinute, untilMinute) {
        state.stationBoard.filter { entry ->
            entry.isVisibleOnBoard(selectedDate, state.boardDepartures, showPast, now) &&
                entry.matchesBoardFilters(selectedTypes, fromMinute, untilMinute, state.boardDepartures, stationZone)
        }
    }
    val visibleEntries = if (normalizedQuery.isBlank()) filtered else {
        val labels = remember(filtered) { filtered.map { it.searchLabel() } }
        remember(filtered, normalizedQuery) {
            filtered.filterIndexed { index, _ -> normalizedQuery in labels[index] }
        }
    }

    LaunchedEffect(lifecycleOwner, screen?.station?.code, state.boardDepartures, state.stationBoardDate, stationZone) {
        if (screen == null) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = ZonedDateTime.now(stationZone)
                delay(30_000)
                viewModel.refreshCurrentStationBoard()
            }
        }
    }

    ScrollToTopLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ServiceDateField(
                value = state.stationBoardDate,
                onValueChange = viewModel::setStationBoardDate,
                label = stringResource(R.string.service_date),
            )
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.search_station_trips)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
            )
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.boardDepartures,
                    onClick = { viewModel.setBoardDepartures(true) },
                    label = { Text(stringResource(R.string.departures)) },
                )
                FilterChip(
                    selected = !state.boardDepartures,
                    onClick = { viewModel.setBoardDepartures(false) },
                    label = { Text(stringResource(R.string.arrivals)) },
                )
                if (selectedDate == now.toLocalDate()) {
                    FilterChip(
                        selected = showPast,
                        onClick = { showPast = !showPast },
                        label = { Text(stringResource(R.string.show_past_trains)) },
                    )
                }
                FilterChip(
                    selected = filtersExpanded || hasFilters,
                    onClick = { filtersExpanded = !filtersExpanded },
                    label = { Text(stringResource(R.string.train_filters)) },
                )
            }
        }
        if (filtersExpanded) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.train_type), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedTypes.isEmpty(),
                            onClick = { selectedTypeNames = "" },
                            label = { Text(stringResource(R.string.all_train_types)) },
                        )
                        availableTypes.forEach { type ->
                            FilterChip(
                                selected = type in selectedTypes,
                                onClick = {
                                    val updated = selectedTypes.toMutableSet().apply {
                                        if (!add(type)) remove(type)
                                    }
                                    selectedTypeNames = updated.joinToString(",") { it.name }
                                },
                                label = { Text(stringResource(type.labelResource())) },
                            )
                        }
                    }
                    BoardTimeRange(fromMinute, untilMinute, { fromMinute = it }, { untilMinute = it })
                }
            }
        }
        if (state.boardLoading && state.stationBoard.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingIndicator()
                }
            }
        }
        if (visibleEntries.isEmpty() && !state.boardLoading) {
            item {
                ExpressiveInfoCard(
                    title = if (normalizedQuery.isBlank() && !hasFilters) {
                        stringResource(R.string.no_services)
                    } else {
                        stringResource(R.string.no_matching_trips)
                    },
                    body = if (hasFilters) {
                        stringResource(R.string.no_matching_train_filters)
                    } else if (normalizedQuery.isNotBlank()) {
                        stringResource(R.string.no_matching_trips_body)
                    } else if (selectedDate == now.toLocalDate() && !showPast) {
                        stringResource(R.string.no_upcoming_services_body)
                    } else {
                        stringResource(R.string.no_services_for_date)
                    },
                )
            }
        }
        items(
            items = visibleEntries,
            key = { "${it.serviceDate}-${it.trainNumber}-${it.scheduledArrival}-${it.scheduledDeparture}" },
        ) { entry ->
            BoardEntryCard(
                entry = entry,
                departures = state.boardDepartures,
                now = now,
                favorite = entry.trainNumber in state.favoriteTrainNumbers,
                onToggleFavorite = { viewModel.toggleFavoriteTrain(entry.trainNumber) },
                onClick = { viewModel.openBoardTrip(entry) },
            )
        }
    }
}

@Composable
private fun BoardEntryCard(
    entry: StationBoardEntry,
    departures: Boolean,
    now: ZonedDateTime,
    favorite: Boolean,
    onToggleFavorite: () -> Unit,
    onClick: () -> Unit,
) {
    val scheduled = if (departures) entry.scheduledDeparture else entry.scheduledArrival
    val expected = entry.expectedEventTime(departures, now.zone)?.format(DateTimeFormatter.ofPattern("HH:mm"))
        ?: if (departures) entry.expectedDeparture else entry.expectedArrival
    val delay = entry.delayMinutes ?: 0
    val finished = entry.isFinished(departures, now)
    val palette = trainCardPalette(entry.serviceCode, entry.serviceName)
    val containerColor = palette.container
    val contentColor = palette.content

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(expected ?: scheduled ?: "—", style = MaterialTheme.typography.headlineMedium)
                if (expected != null && scheduled != null && expected != scheduled) {
                    Text(scheduled, color = contentColor.copy(alpha = .65f))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.service_train_number, entry.serviceName ?: stringResource(R.string.train), entry.trainNumber),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TrainFavoriteButton(entry.trainNumber, favorite, onToggleFavorite)
                }
                Text(
                    if (departures) {
                        entry.destination?.name ?: stringResource(R.string.unknown_destination)
                    } else {
                        entry.origin?.name ?: stringResource(R.string.unknown_origin)
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LifecyclePill(entry.isCancelled, finished)
                    entry.platform?.let {
                        StatusPill(
                            text = stringResource(R.string.platform, it),
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                if (!entry.isCancelled) {
                    when {
                        delay > 0 -> StatusPill(
                            text = stringResource(R.string.minutes_late, delay),
                            containerColor = if (delay >= 10) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            },
                            contentColor = if (delay >= 10) {
                                MaterialTheme.colorScheme.onError
                            } else {
                                MaterialTheme.colorScheme.onTertiary
                            },
                        )
                        else -> StatusPill(
                            text = stringResource(R.string.on_time),
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LifecyclePill(cancelled: Boolean, finished: Boolean) {
    when {
        cancelled -> StatusPill(
            text = stringResource(R.string.cancelled),
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        )
        finished -> StatusPill(
            text = stringResource(R.string.finished),
            containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary,
        )
        else -> StatusPill(
            text = stringResource(R.string.upcoming),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        )
    }
}

private fun StationBoardEntry.searchLabel(): String = listOfNotNull(
    trainNumber,
    serviceCode,
    serviceName,
    origin?.code,
    origin?.name,
    destination?.code,
    destination?.name,
    platform,
).joinToString(" ")
    .lowercase()
    .removeAccents()
