package pt.cpcompanion.ui

import android.app.AlarmManager
import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.ArrayDeque
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import pt.cpcompanion.AppContainer
import pt.cpcompanion.R
import pt.cpcompanion.automation.TicketActivationLauncher
import pt.cpcompanion.automation.TicketActivationScheduler
import pt.cpcompanion.automation.TicketAutomationReconciler
import pt.cpcompanion.automation.TicketValidationCoordinator
import pt.cpcompanion.model.FavoriteTrip
import pt.cpcompanion.model.SmsImportSettings
import pt.cpcompanion.model.Station
import pt.cpcompanion.model.StationBoardEntry
import pt.cpcompanion.model.ThemeMode
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TicketActivationMethod
import pt.cpcompanion.model.TicketAutomationState
import pt.cpcompanion.model.TicketSource
import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.model.TrainServiceEntry
import pt.cpcompanion.model.TrainTrip
import pt.cpcompanion.model.shouldShowAutomationSwitch
import pt.cpcompanion.model.segmentIndices
import pt.cpcompanion.sms.SmsImportCoordinator
import pt.cpcompanion.sms.SmsImportResult
import pt.cpcompanion.tracking.TrainTrackingService
import pt.cpcompanion.worker.SmsInboxSyncScheduler
import pt.cpcompanion.worker.TicketReminderScheduler
import pt.cpcompanion.domain.StationTimeZoneResolver
import pt.cpcompanion.pdf.PdfTicketDraft
import pt.cpcompanion.pdf.PdfTicketLimitException
import pt.cpcompanion.pdf.PdfTicketReader
import pt.cpcompanion.pdf.PdfTicketProtectedException
import pt.cpcompanion.pdf.PdfTicketReviewState
import pt.cpcompanion.data.SecureStorage

private suspend fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    Result.failure(error)
}

sealed interface AppScreen {
    data object Home : AppScreen
    data object Search : AppScreen
    data object Tickets : AppScreen
    data object Settings : AppScreen
    data class StationScreen(val station: Station) : AppScreen
    data class TripScreen(
        val trainNumber: String,
        val date: String,
        val ticketId: String? = null,
        val favoriteTripKey: String? = null,
    ) : AppScreen
}

internal fun AppScreen.TripScreen.activeSnapshot(snapshots: Map<String, TrackingSnapshot>): TrackingSnapshot? {
    fun matches(snapshot: TrackingSnapshot) = snapshot.trainNumber == trainNumber && snapshot.serviceDate == date
    return snapshots[ticketId]?.takeIf(::matches) ?: snapshots.values.firstOrNull(::matches)
}

internal fun AppScreen.TripScreen.latestTrip(current: TrainTrip?, incoming: TrainTrip?): TrainTrip? {
    fun matches(trip: TrainTrip) = trip.trainNumber.trimStart('0') == trainNumber.trimStart('0') && trip.serviceDate == date
    val displayed = current?.takeIf(::matches)
    val candidate = incoming?.takeIf(::matches) ?: return displayed
    return if (displayed != null && displayed.fetchedAtEpochMillis > candidate.fetchedAtEpochMillis) displayed else candidate
}

data class MainUiState(
    val screen: AppScreen = AppScreen.Home,
    val stations: List<Station> = emptyList(),
    val trains: List<TrainServiceEntry> = emptyList(),
    val tickets: List<Ticket> = emptyList(),
    val stationBoard: List<StationBoardEntry> = emptyList(),
    val boardDepartures: Boolean = true,
    val stationBoardDate: String = LocalDate.now().toString(),
    val selectedTrip: TrainTrip? = null,
    val loading: Boolean = false,
    val catalogLoading: Boolean = false,
    val settingsLoading: Boolean = false,
    val boardLoading: Boolean = false,
    val tripLoading: Boolean = false,
    val message: String? = null,
    val smsImportSettings: SmsImportSettings = SmsImportSettings(),
    val favoriteStationCodes: Set<String> = emptySet(),
    val favoriteTrainNumbers: Set<String> = emptySet(),
    val favoriteTrips: List<FavoriteTrip> = emptyList(),
    val favoriteTripsLoaded: Boolean = false,
    val smsImporting: Boolean = false,
    val pdfImporting: Boolean = false,
    val pendingPdfTickets: List<PdfTicketDraft> = emptyList(),
    val pdfReviewIndex: Int = 0,
    val canGoBack: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val exactAlarmAllowed: Boolean = true,
    val requestCounters: Map<String, Long> = emptyMap(),
)

data class MainShellState(
    val screen: AppScreen = AppScreen.Home,
    val tickets: List<Ticket> = emptyList(),
    val message: String? = null,
    val smsImportSettings: SmsImportSettings = SmsImportSettings(),
    val canGoBack: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val exactAlarmAllowed: Boolean = true,
)

class MainViewModel(
    application: Application,
    private val container: AppContainer,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {
    private val pdfReviewStorage = SecureStorage(application)
    private val restoredPdfReview = savedStateHandle.get<String>(KEY_PDF_REVIEW)?.let { encrypted ->
        runCatching {
            Json.decodeFromString<PdfTicketReviewState>(pdfReviewStorage.decryptPayload(encrypted))
        }.getOrNull()
    }?.takeIf { it.drafts.isNotEmpty() && it.index in it.drafts.indices }
    private val backStack = ArrayDeque<AppScreen>().apply {
        savedStateHandle.get<ArrayList<String>>(KEY_BACK_STACK)
            ?.mapNotNull(::decodeScreen)
            ?.forEach(::addLast)
    }
    private val restoredScreen = if (restoredPdfReview != null) AppScreen.Tickets else savedStateHandle.get<String>(KEY_SCREEN)
        ?.let(::decodeScreen)
        ?: AppScreen.Home
    private val _state = MutableStateFlow(
        MainUiState(
            screen = restoredScreen,
            stationBoardDate = savedStateHandle.get<String>(KEY_STATION_BOARD_DATE) ?: LocalDate.now().toString(),
            canGoBack = hasBackDestination(restoredScreen),
            pendingPdfTickets = restoredPdfReview?.drafts.orEmpty(),
            pdfReviewIndex = restoredPdfReview?.index ?: 0,
        ),
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()
    val shellState: StateFlow<MainShellState> = state
        .map { current ->
            MainShellState(
                screen = current.screen,
                tickets = current.tickets,
                message = current.message,
                smsImportSettings = current.smsImportSettings,
                canGoBack = current.canGoBack,
                themeMode = current.themeMode,
                exactAlarmAllowed = current.exactAlarmAllowed,
            )
        }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            MainShellState(
                screen = restoredScreen,
                canGoBack = hasBackDestination(restoredScreen),
            ),
        )
    val tracking = container.stores.tracking
    val trackingSnapshots = container.stores.trackingSnapshots
    private var smsImportJob: Job? = null
    private var catalogLoadJob: Job? = null
    private var settingsLoadJob: Job? = null
    private var boardLoadJob: Job? = null
    private var tripLoadJob: Job? = null
    private var boardRequestKey: String? = null
    private var tripRequestKey: String? = null
    private var boardRequestSequence: Long = 0L
    private var tripRequestSequence: Long = 0L

    init {
        viewModelScope.launch {
            trackingSnapshots.collect { snapshots ->
                val current = _state.value
                val screen = current.screen as? AppScreen.TripScreen ?: return@collect
                val trip = screen.activeSnapshot(snapshots)?.liveTrip ?: return@collect
                _state.value = current.copy(selectedTrip = screen.latestTrip(current.selectedTrip, trip))
            }
        }
        viewModelScope.launch {
            container.stores.awaitReady()
            val stations = container.repository.cachedStations()
            val trains = container.repository.cachedTrains()
            _state.value = _state.value.copy(stations = stations, trains = trains)
            resolveSmsTicketStations(stations)
            if (stations.isEmpty() || trains.isEmpty() || container.repository.catalogCacheIsStale()) {
                refreshCatalogs()
            } else {
                runCatchingCancellable { container.api.warmUpConfiguration() }
            }
        }
        viewModelScope.launch {
            container.stores.persistenceError.collectLatest { error ->
                if (!error.isNullOrBlank()) _state.value = _state.value.copy(message = error)
            }
        }
        viewModelScope.launch {
            container.stores.tickets.collectLatest { tickets ->
                // Scheduling is deliberately not performed from this continuous collector.
                _state.value = _state.value.copy(tickets = tickets)
            }
        }
        viewModelScope.launch {
            container.stores.smsImportSettings.collectLatest {
                _state.value = _state.value.copy(smsImportSettings = it)
            }
        }
        viewModelScope.launch {
            container.stores.favoriteStationCodes.collectLatest {
                _state.value = _state.value.copy(favoriteStationCodes = it)
            }
        }
        viewModelScope.launch {
            container.stores.favoriteTrainNumbers.collectLatest {
                _state.value = _state.value.copy(favoriteTrainNumbers = it)
            }
        }
        viewModelScope.launch {
            container.stores.awaitReady()
            container.stores.favoriteTrips.collectLatest {
                _state.value = _state.value.copy(favoriteTrips = it, favoriteTripsLoaded = true)
            }
        }
        viewModelScope.launch {
            container.stores.themeMode.collectLatest { _state.value = _state.value.copy(themeMode = it) }
        }
        refreshAutomationCapabilities()
        when (val screen = restoredScreen) {
            is AppScreen.StationScreen -> loadStation(screen.station)
            is AppScreen.TripScreen -> loadTrip(screen.trainNumber, screen.date)
            else -> Unit
        }
    }

    fun navigate(screen: AppScreen) {
        val current = _state.value.screen
        if (screen == current) return
        if (current.isTopLevel() && screen.isTopLevel()) {
            backStack.clear()
        } else if (backStack.peekLast() != current) {
            backStack.addLast(current)
        }
        persistNavigationState(screen)
        showScreen(screen)
    }

    fun back() {
        val previous = backStack.pollLast()
            ?: if (_state.value.screen != AppScreen.Home) AppScreen.Home else return
        persistNavigationState(previous)
        showScreen(previous)
    }

    private fun showScreen(screen: AppScreen) {
        cancelLoadsNotNeeded(screen)
        persistNavigationState(screen)
        _state.value = _state.value.copy(
            screen = screen,
            message = null,
            canGoBack = hasBackDestination(screen),
        )
        when (screen) {
            is AppScreen.StationScreen -> loadStation(screen.station)
            is AppScreen.TripScreen -> loadTrip(screen.trainNumber, screen.date)
            else -> Unit
        }
    }

    private fun hasBackDestination(screen: AppScreen): Boolean =
        backStack.isNotEmpty() || screen != AppScreen.Home

    private fun persistNavigationState(screen: AppScreen) {
        savedStateHandle[KEY_SCREEN] = encodeScreen(screen)
        savedStateHandle[KEY_BACK_STACK] = ArrayList(backStack.map(::encodeScreen))
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }

    fun showMessage(message: String) {
        _state.value = _state.value.copy(message = message)
    }

    fun refreshAutomationCapabilities() {
        val exactAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getApplication<Application>().getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        } else true
        _state.value = _state.value.copy(exactAlarmAllowed = exactAllowed)
        TicketAutomationReconciler.enqueue(getApplication())
    }

    fun setThemeMode(mode: ThemeMode) {
        container.stores.saveThemeMode(mode)
    }

    fun refreshDiagnostics() {
        _state.value = _state.value.copy(requestCounters = container.api.debugRequestCounters())
    }

    fun refreshCatalogs() {
        if (catalogLoadJob?.isActive == true) return
        catalogLoadJob = viewModelScope.launch {
            _state.value = _state.value.copy(catalogLoading = true)
            updateCombinedLoading()
            try {
                val (stations, trains) = coroutineScope {
                    val stations = async { container.repository.refreshStations(forceRefresh = true) }
                    val trains = async { container.repository.refreshTrains(forceRefresh = true) }
                    stations.await() to trains.await()
                }
                _state.value = _state.value.copy(stations = stations, trains = trains, message = null)
                resolveSmsTicketStations(stations)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                showError(error)
            } finally {
                _state.value = _state.value.copy(catalogLoading = false)
                updateCombinedLoading()
            }
        }
    }

    fun ensureCatalogsLoaded() {
        if (_state.value.stations.isEmpty() || _state.value.trains.isEmpty()) refreshCatalogs()
    }

    fun toggleFavoriteStation(stationCode: String) {
        container.stores.toggleFavoriteStation(stationCode)
    }

    fun toggleFavoriteTrain(trainNumber: String) {
        viewModelScope.launch {
            container.stores.awaitReady()
            container.stores.toggleFavoriteTrain(trainNumber)
        }
    }

    fun saveFavoriteTrip(
        trip: TrainTrip,
        originCode: String,
        destinationCode: String,
        previousKey: String? = null,
    ): Boolean {
        val indices = trip.segmentIndices(originCode, destinationCode)
        if (indices == null || trip.trainNumber.isBlank()) {
            showMessage(string(R.string.choose_valid_passenger_segment))
            return false
        }
        val favorite = FavoriteTrip(
            trainNumber = trip.trainNumber,
            origin = trip.stops[indices.first].station,
            destination = trip.stops[indices.last].station,
            serviceCode = trip.serviceCode,
            serviceName = trip.serviceName,
        )
        val originalScreen = _state.value.screen
        viewModelScope.launch {
            container.stores.awaitReady()
            container.stores.saveFavoriteTrip(favorite, previousKey)
            val screen = _state.value.screen as? AppScreen.TripScreen
            if (screen != null && screen == originalScreen && screen.trainNumber == trip.trainNumber && screen.date == trip.serviceDate) {
                // The new shortcut can have different endpoints from the dated ticket that opened this page.
                updateFavoriteTripContext(screen.copy(ticketId = null, favoriteTripKey = favorite.key))
            }
            showMessage(string(R.string.favorite_trip_saved))
        }
        return true
    }

    fun removeFavoriteTrip(key: String) {
        viewModelScope.launch {
            container.stores.awaitReady()
            container.stores.removeFavoriteTrip(key)
            val screen = _state.value.screen as? AppScreen.TripScreen
            if (screen?.favoriteTripKey == key) updateFavoriteTripContext(screen.copy(favoriteTripKey = null))
        }
    }

    private fun updateFavoriteTripContext(screen: AppScreen.TripScreen) {
        // Changing a shortcut does not reload the timetable or add another back-stack entry.
        _state.value = _state.value.copy(screen = screen)
        persistNavigationState(screen)
    }

    fun setTripDate(value: String) {
        val date = runCatching { LocalDate.parse(value) }.getOrNull() ?: return
        val screen = _state.value.screen as? AppScreen.TripScreen ?: return
        if (screen.date == date.toString()) return
        // Change the displayed service rather than changing the saved ticket or adding a back-stack entry.
        showScreen(screen.copy(date = date.toString(), ticketId = null))
    }

    fun setBoardDepartures(departures: Boolean) {
        val screen = _state.value.screen as? AppScreen.StationScreen ?: return
        if (_state.value.boardDepartures == departures) return
        _state.value = _state.value.copy(boardDepartures = departures, stationBoard = emptyList())
        loadBoard(screen.station.code, departures)
    }

    fun setStationBoardDate(value: String) {
        val date = runCatching { LocalDate.parse(value) }.getOrNull() ?: return
        val normalized = date.toString()
        if (_state.value.stationBoardDate == normalized) return
        savedStateHandle[KEY_STATION_BOARD_DATE] = normalized
        _state.value = _state.value.copy(stationBoardDate = normalized, stationBoard = emptyList())
        val screen = _state.value.screen as? AppScreen.StationScreen ?: return
        loadBoard(screen.station.code, _state.value.boardDepartures)
    }

    fun openBoardTrip(entry: StationBoardEntry) {
        navigate(AppScreen.TripScreen(entry.trainNumber, entry.serviceDate))
    }

    fun openTicket(ticketId: String) {
        viewModelScope.launch {
            container.stores.awaitReady()
            val ticket = container.stores.ticket(ticketId)
            if (ticket == null) {
                _state.value = _state.value.copy(message = string(R.string.selected_ticket_unavailable))
                return@launch
            }
            navigate(AppScreen.TripScreen(ticket.trainNumber, ticket.serviceDate, ticket.id))
        }
    }

    fun refreshCurrentStationBoard() {
        if (boardLoadJob?.isActive == true) return
        val screen = _state.value.screen as? AppScreen.StationScreen ?: return
        val selectedDate = runCatching { LocalDate.parse(_state.value.stationBoardDate) }.getOrNull() ?: return
        if (selectedDate != ZonedDateTime.now(stationZone(screen.station.code)).toLocalDate()) return
        loadBoard(screen.station.code, _state.value.boardDepartures, showLoading = false, forceRefresh = true)
    }

    fun refreshCurrentScreen() {
        when (val screen = _state.value.screen) {
            AppScreen.Home -> {
                refreshAutomationCapabilities()
                _state.value = _state.value.copy(message = string(R.string.automation_state_reconciled))
            }
            AppScreen.Search -> refreshCatalogs()
            AppScreen.Tickets -> importSmsTickets(silent = false)
            AppScreen.Settings -> {
                if (settingsLoadJob?.isActive == true) return
                settingsLoadJob = viewModelScope.launch {
                    _state.value = _state.value.copy(settingsLoading = true)
                    updateCombinedLoading()
                    try {
                        container.api.warmUpConfiguration(forceRefresh = true)
                        refreshAutomationCapabilities()
                        refreshDiagnostics()
                        _state.value = _state.value.copy(message = string(R.string.cp_configuration_refreshed))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        showError(error)
                    } finally {
                        _state.value = _state.value.copy(settingsLoading = false)
                        updateCombinedLoading()
                    }
                }
            }
            is AppScreen.StationScreen -> loadBoard(screen.station.code, _state.value.boardDepartures, forceRefresh = true)
            is AppScreen.TripScreen -> loadTrip(screen.trainNumber, screen.date, forceRefresh = true)
        }
    }

    fun refreshCurrentTrip() {
        val screen = _state.value.screen as? AppScreen.TripScreen ?: return
        loadTrip(screen.trainNumber, screen.date, showLoading = true, forceRefresh = true)
    }

    fun refreshCurrentTripSilently() {
        val screen = _state.value.screen as? AppScreen.TripScreen ?: return
        if (tripLoadJob?.isActive == true || screen.activeSnapshot(trackingSnapshots.value) != null) return
        loadTrip(screen.trainNumber, screen.date, showLoading = false)
    }

    fun setSmsAutoScan(enabled: Boolean) {
        container.stores.updateSmsImportSettings { current ->
            current.copy(automaticSmsImportEnabled = enabled)
        }
        SmsInboxSyncScheduler.syncWithSettings(getApplication())
        _state.value = _state.value.copy(
            message = string(if (enabled) R.string.sms_auto_import_enabled else R.string.sms_auto_import_disabled),
        )
    }

    fun importSmsTickets(silent: Boolean = false) {
        if (smsImportJob?.isActive == true) return
        val now = System.currentTimeMillis()
        val settings = container.stores.smsImportSettings.value
        if (silent && settings.lastScanAtEpochMillis != null && now - settings.lastScanAtEpochMillis < 5 * 60_000L) return
        val stations = _state.value.stations
        smsImportJob = viewModelScope.launch {
            _state.value = _state.value.copy(smsImporting = true)
            runCatchingCancellable {
                SmsImportCoordinator.scanInbox(
                    context = getApplication(),
                    stations = stations,
                    requireAutomaticOptIn = false,
                )
            }.onSuccess { outcome ->
                outcome.result?.let { result ->
                    showSmsImportResult(result, outcome.changedCount, silent)
                }
            }.onFailure { error ->
                SmsImportCoordinator.recordFailedScan(getApplication())
                if (!silent) _state.value = _state.value.copy(message = error.message ?: string(R.string.sms_read_failed))
            }
            _state.value = _state.value.copy(smsImporting = false)
        }
    }

    fun importSmsText(text: String) {
        if (text.isBlank()) {
            _state.value = _state.value.copy(message = string(R.string.paste_or_share_ticket_first))
            return
        }
        val stations = _state.value.stations
        viewModelScope.launch {
            _state.value = _state.value.copy(smsImporting = true)
            runCatchingCancellable { withContext(Dispatchers.Default) { container.smsTicketImporter.importSharedText(text, stations) } }
                .onSuccess { result -> persistSmsImport(result, silent = false) }
                .onFailure { error ->
                    _state.value = _state.value.copy(message = error.message ?: string(R.string.shared_text_import_failed))
                }
            _state.value = _state.value.copy(smsImporting = false)
        }
    }

    fun importTicketPdf(uri: Uri) {
        if (_state.value.pdfImporting || _state.value.pendingPdfTickets.isNotEmpty()) {
            showMessage(string(R.string.pdf_finish_review_first))
            return
        }
        _state.value = _state.value.copy(pdfImporting = true)
        navigate(AppScreen.Tickets)
        viewModelScope.launch {
            try {
                container.stores.awaitReady()
                val drafts = withContext(Dispatchers.IO) { PdfTicketReader(getApplication()).read(uri) }
                setPdfReview(drafts, 0)
                _state.value = _state.value.copy(
                    message = if (drafts.isEmpty()) string(R.string.pdf_no_ticket_found) else null,
                )
                if (drafts.isNotEmpty()) navigate(AppScreen.Tickets)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: PdfTicketProtectedException) {
                showMessage(string(R.string.pdf_password_protected))
            } catch (_: PdfTicketLimitException) {
                showMessage(string(R.string.pdf_too_large))
            } catch (_: Exception) {
                showMessage(string(R.string.pdf_read_failed))
            } finally {
                _state.value = _state.value.copy(pdfImporting = false)
            }
        }
    }

    fun dismissPdfReview() {
        setPdfReview(emptyList(), 0)
    }

    fun updatePdfReview(drafts: List<PdfTicketDraft>, index: Int) {
        if (drafts.map { it.id } != _state.value.pendingPdfTickets.map { it.id } || index !in drafts.indices) return
        setPdfReview(drafts, index)
    }

    private fun setPdfReview(drafts: List<PdfTicketDraft>, index: Int) {
        if (drafts.isEmpty()) savedStateHandle.remove<String>(KEY_PDF_REVIEW)
        else savedStateHandle[KEY_PDF_REVIEW] = pdfReviewStorage.encryptPayload(
            Json.encodeToString(PdfTicketReviewState(drafts, index)),
        )
        _state.value = _state.value.copy(pendingPdfTickets = drafts, pdfReviewIndex = index)
    }

    fun confirmPdfTickets(reviewed: List<PdfTicketDraft>) {
        val pending = _state.value.pendingPdfTickets
        if (pending.isEmpty() || reviewed.map { it.id } != pending.map { it.id } || reviewed.any { !it.isValid }) return
        // Parsing only produces drafts. Persistence and scheduling start after the final confirmation.
        val tickets = reviewed.map {
            container.smsTicketImporter.resolveTicketStations(it.toTicket(), _state.value.stations)
        }
        tickets.forEach { ticket ->
            // A confirmed form may intentionally clear carriage/seat values. Re-imports retain
            // existing tracking preferences and avoid duplicate records or unnecessary scheduling.
            val result = container.stores.upsertImportedTicket(ticket, replaceOptionalFields = true)
            if (result.requiresValidation) viewModelScope.launch { enrichAndSchedule(result.ticket) }
        }
        dismissPdfReview()
        showMessage(plural(R.plurals.pdf_saved_journeys, tickets.size, tickets.size))
    }

    private suspend fun persistSmsImport(result: SmsImportResult, silent: Boolean) {
        var changedCount = 0
        result.tickets.forEach { ticket ->
            val upsert = container.stores.upsertImportedTicket(ticket)
            if (upsert.changed) changedCount += 1
            if (upsert.requiresValidation) {
                val outcome = TicketValidationCoordinator.validateAndSchedule(getApplication(), upsert.ticket)
                if (outcome.shouldRetry) TicketAutomationReconciler.enqueue(getApplication())
            }
        }
        showSmsImportResult(result, changedCount, silent)
    }

    private fun showSmsImportResult(result: SmsImportResult, changedCount: Int, silent: Boolean) {
        if (!silent || result.tickets.isNotEmpty()) {
            val issueText = result.issues.size.takeIf { it > 0 }?.let { count ->
                plural(R.plurals.sms_station_matching_issues, count, count)
            }
            val summary = when {
                result.tickets.isNotEmpty() && changedCount > 0 ->
                    plural(R.plurals.sms_imported_updated_count, changedCount, changedCount)
                result.tickets.isNotEmpty() -> string(R.string.sms_ticket_already_imported)
                result.candidateMessages == 0 -> plural(
                    R.plurals.sms_checked_no_recognizable_ticket,
                    result.messagesScanned,
                    result.messagesScanned,
                )
                else -> string(R.string.sms_found_no_ticket_created)
            }
            _state.value = _state.value.copy(
                message = listOfNotNull(summary, issueText).joinToString(" "),
            )
        }
    }

    fun saveTicket(ticket: Ticket): Ticket {
        val result = container.stores.upsertTicket(
            ticket.copy(
                automationState = TicketAutomationState.NEEDS_VALIDATION,
                automationMessage = string(R.string.validating_passenger_segment),
            ),
        )
        _state.value = _state.value.copy(message = string(R.string.ticket_saved_validating))
        viewModelScope.launch { enrichAndSchedule(result) }
        return result
    }

    fun deleteTicket(ticketId: String) {
        val isActive = ticketId in container.stores.activeTicketIds.value
        if (isActive) TrainTrackingService.stop(getApplication(), ticketId)
        TicketReminderScheduler.cancel(getApplication(), ticketId)
        container.stores.deleteTicket(ticketId)
        _state.value = _state.value.copy(message = string(R.string.ticket_deleted))
    }

    fun setTicketAutomaticTracking(ticketId: String, enabled: Boolean) {
        val current = container.stores.ticket(ticketId) ?: return
        if (enabled && !current.shouldShowAutomationSwitch()) {
            _state.value = _state.value.copy(message = string(R.string.past_departure_automation_unavailable))
            return
        }
        val ticket = container.stores.updateTicket(ticketId) {
            it.copy(
                automaticTrackingEnabled = enabled,
                automationState = if (enabled) TicketAutomationState.NEEDS_VALIDATION else TicketAutomationState.DISABLED,
                automationMessage = if (enabled) string(R.string.automatic_tracking_reenabled) else string(R.string.automation_disabled),
                completedAtEpochMillis = null,
                validationFailureCount = if (enabled) 0 else it.validationFailureCount,
                activationEpochMillis = if (enabled) it.activationEpochMillis else null,
                activationMethod = if (enabled) it.activationMethod else TicketActivationMethod.NONE,
                schedulingFingerprint = null,
            )
        } ?: return
        if (enabled) {
            TicketActivationScheduler.schedule(getApplication(), ticket, force = true)
        } else {
            TicketActivationScheduler.cancel(getApplication(), ticketId)
            if (ticketId in container.stores.activeTicketIds.value) {
                TrainTrackingService.stop(getApplication(), ticketId)
            }
        }
    }

    fun createTicketForTrip(
        trip: TrainTrip,
        originCode: String,
        destinationCode: String,
        carriage: String,
        seat: String,
    ): Ticket? {
        val indices = trip.segmentIndices(originCode, destinationCode)
        if (indices == null) {
            _state.value = _state.value.copy(message = string(R.string.choose_valid_passenger_segment))
            return null
        }
        val origin = trip.stops[indices.first]
        val destination = trip.stops[indices.last]
        val ticket = Ticket(
            id = UUID.randomUUID().toString(),
            trainNumber = trip.trainNumber,
            serviceLabel = trip.serviceName,
            serviceDate = trip.serviceDate,
            originStationCode = originCode,
            destinationStationCode = destinationCode,
            originName = origin.station.name,
            destinationName = destination.station.name,
            carriage = carriage.trim().ifBlank { null },
            seat = seat.trim().ifBlank { null },
        )
        val snapshot = runCatching { container.resolver.resolve(ticket, trip) }.getOrNull()
        val enriched = ticket.copy(
            scheduledDepartureEpochMillis = snapshot?.scheduledOriginEpochMillis,
            scheduledArrivalEpochMillis = snapshot?.scheduledDestinationEpochMillis,
            automationState = if (snapshot == null) TicketAutomationState.NEEDS_VALIDATION else TicketAutomationState.SCHEDULED,
        )
        val saved = container.stores.upsertTicket(enriched)
        TicketReminderScheduler.schedule(getApplication(), saved)
        _state.value = _state.value.copy(message = string(R.string.ticket_saved_automatic))
        return saved
    }

    fun startTracking(ticket: Ticket) {
        viewModelScope.launch {
            val source = container.stores.ticket(ticket.id) ?: run {
                showMessage(string(R.string.selected_ticket_unavailable))
                return@launch
            }
            val resolved = runCatchingCancellable {
                if (source.originStationCode.isNotBlank() && source.destinationStationCode.isNotBlank()) source
                else withContext(Dispatchers.IO) {
                    var stations = _state.value.stations.ifEmpty { container.repository.cachedStations() }
                    var matched = container.smsTicketImporter.resolveTicketStations(source, stations)
                    if (matched.originStationCode.isBlank() || matched.destinationStationCode.isBlank()) {
                        stations = container.repository.refreshStations(forceRefresh = false)
                        matched = container.smsTicketImporter.resolveTicketStations(source, stations)
                    }
                    matched
                }
            }.getOrElse { error ->
                showError(error)
                return@launch
            }
            if (resolved.originStationCode.isBlank() || resolved.destinationStationCode.isBlank()) {
                _state.value = _state.value.copy(message = string(R.string.ticket_stations_not_matched))
                return@launch
            }
            val saved = container.stores.replaceTicketIfUnchanged(source, resolved.copy(automaticTrackingEnabled = true))
                ?: run {
                    showMessage(string(R.string.ticket_changed_during_lookup))
                    return@launch
                }
            when (TicketActivationLauncher.activate(getApplication(), saved.id, "manual Track now")) {
                TicketActivationLauncher.Result.STARTED -> _state.value = _state.value.copy(message = string(R.string.tracking_started_early))
                TicketActivationLauncher.Result.ALREADY_RUNNING -> _state.value = _state.value.copy(message = string(R.string.ticket_already_tracked))
                TicketActivationLauncher.Result.BLOCKED_PERMISSION ->
                    _state.value = _state.value.copy(message = string(R.string.enable_notifications_for_tracking))
                TicketActivationLauncher.Result.CONFLICT ->
                    _state.value = _state.value.copy(message = string(R.string.journey_queued))
                TicketActivationLauncher.Result.FAILED ->
                    _state.value = _state.value.copy(message = string(R.string.android_blocked_tracking))
            }
        }
    }

    suspend fun loadTripForTicketForm(trainNumber: String, serviceDate: String): TrainTrip? =
        withContext(Dispatchers.IO) {
            val date = runCatching { LocalDate.parse(serviceDate) }.getOrNull() ?: return@withContext null
            runCatchingCancellable { container.repository.trip(trainNumber, date) }.getOrNull()
        }

    fun stopTracking(ticketId: String? = container.stores.activeTicketId.value) {
        TrainTrackingService.stop(getApplication(), ticketId)
        _state.value = _state.value.copy(message = string(R.string.tracking_stopped_disabled))
    }

    private fun loadStation(station: Station) {
        _state.value = _state.value.copy(stationBoard = emptyList())
        loadBoard(station.code, _state.value.boardDepartures)
    }

    private fun loadBoard(
        stationCode: String,
        departures: Boolean,
        showLoading: Boolean = true,
        forceRefresh: Boolean = false,
    ) {
        boardLoadJob?.cancel()
        val selectedDate = runCatching { LocalDate.parse(_state.value.stationBoardDate) }
            .getOrElse { LocalDate.now(stationZone(stationCode)) }
        val requestStart = LocalTime.MIDNIGHT
        val logicalKey = "$stationCode|$departures|$selectedDate"
        val key = "$logicalKey|${++boardRequestSequence}"
        boardRequestKey = key
        _state.value = _state.value.copy(boardLoading = true)
        updateCombinedLoading()
        boardLoadJob = viewModelScope.launch {
            try {
                val board = container.repository.stationBoard(
                    stationCode,
                    selectedDate,
                    departures,
                    requestStart,
                    forceRefresh,
                )
                val activeStation = (_state.value.screen as? AppScreen.StationScreen)?.station?.code
                if (boardRequestKey == key && activeStation == stationCode && _state.value.boardDepartures == departures) {
                    _state.value = _state.value.copy(stationBoard = board, message = null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (boardRequestKey == key && showLoading) showError(error)
            } finally {
                if (boardRequestKey == key) {
                    _state.value = _state.value.copy(boardLoading = false)
                    updateCombinedLoading()
                }
            }
        }
    }

    private fun loadTrip(
        trainNumber: String,
        date: String,
        showLoading: Boolean = true,
        forceRefresh: Boolean = false,
    ) {
        tripLoadJob?.cancel()
        val logicalKey = "$trainNumber|$date"
        val key = "$logicalKey|${++tripRequestSequence}"
        tripRequestKey = key
        val target = _state.value.screen as? AppScreen.TripScreen ?: return
        val live = target.activeSnapshot(trackingSnapshots.value)?.liveTrip
        _state.value = _state.value.copy(selectedTrip = target.latestTrip(_state.value.selectedTrip, live), tripLoading = true)
        updateCombinedLoading()
        tripLoadJob = viewModelScope.launch {
            try {
                val trip = container.repository.trip(trainNumber, LocalDate.parse(date), forceRefresh)
                val screen = _state.value.screen as? AppScreen.TripScreen
                if (tripRequestKey == key && screen?.trainNumber == trainNumber && screen.date == date) {
                    _state.value = _state.value.copy(selectedTrip = screen.latestTrip(_state.value.selectedTrip, trip), message = null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (tripRequestKey == key && showLoading) showError(error)
            } finally {
                if (tripRequestKey == key) {
                    _state.value = _state.value.copy(tripLoading = false)
                    updateCombinedLoading()
                }
            }
        }
    }

    private fun cancelLoadsNotNeeded(screen: AppScreen) {
        var next = _state.value
        if (screen !is AppScreen.StationScreen) {
            boardRequestKey = null
            boardLoadJob?.cancel()
            next = next.copy(boardLoading = false)
        }
        if (screen !is AppScreen.TripScreen) {
            tripRequestKey = null
            tripLoadJob?.cancel()
            next = next.copy(tripLoading = false)
        }
        _state.value = next
        updateCombinedLoading()
    }

    private fun resolveSmsTicketStations(stations: List<Station>) {
        if (stations.isEmpty()) return
        container.stores.tickets.value
            .asSequence()
            .filter { it.source != TicketSource.MANUAL }
            .filter { it.originStationCode.isBlank() || it.destinationStationCode.isBlank() }
            .forEach { source ->
                val resolved = container.smsTicketImporter.resolveTicketStations(source, stations)
                if (resolved.originStationCode.isBlank() || resolved.destinationStationCode.isBlank()) return@forEach
                val saved = container.stores.replaceTicketIfUnchanged(source, resolved) ?: return@forEach
                viewModelScope.launch {
                    val outcome = TicketValidationCoordinator.validateAndSchedule(getApplication(), saved)
                    if (outcome.shouldRetry) TicketAutomationReconciler.enqueue(getApplication())
                }
            }
    }

    private suspend fun enrichAndSchedule(ticket: Ticket) {
        val outcome = TicketValidationCoordinator.validateAndSchedule(getApplication(), ticket)
        if (outcome.shouldRetry) TicketAutomationReconciler.enqueue(getApplication())
        _state.value = _state.value.copy(message = outcome.message)
    }

    private fun showError(error: Throwable) {
        _state.value = _state.value.copy(message = error.message ?: string(R.string.unexpected_error))
    }

    private fun string(resourceId: Int, vararg formatArgs: Any): String =
        getApplication<Application>().getString(resourceId, *formatArgs)

    private fun plural(resourceId: Int, quantity: Int, vararg formatArgs: Any): String =
        getApplication<Application>().resources.getQuantityString(resourceId, quantity, *formatArgs)

    private fun updateCombinedLoading() {
        val state = _state.value
        _state.value = state.copy(
            loading = state.catalogLoading || state.settingsLoading ||
                state.boardLoading || state.tripLoading || state.smsImporting,
        )
    }

    private fun stationZone(stationCode: String): ZoneId {
        val station = _state.value.stations.firstOrNull { it.code == stationCode }
        return if (station != null) StationTimeZoneResolver.resolve(station)
        else StationTimeZoneResolver.resolve(stationCode)
    }


    private fun AppScreen.isTopLevel(): Boolean = this in setOf(
        AppScreen.Home,
        AppScreen.Search,
        AppScreen.Tickets,
        AppScreen.Settings,
    )

    companion object {
        private const val KEY_SCREEN = "navigation_screen"
        private const val KEY_BACK_STACK = "navigation_back_stack"
        private const val KEY_STATION_BOARD_DATE = "station_board_date"
        internal const val KEY_PDF_REVIEW = "pdf_ticket_review"

        fun factory(application: Application, container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
                    MainViewModel(application, container, extras.createSavedStateHandle()) as T
            }

        internal fun encodeScreen(screen: AppScreen): String = when (screen) {
            AppScreen.Home -> "home"
            AppScreen.Search -> "search"
            AppScreen.Tickets -> "tickets"
            AppScreen.Settings -> "settings"
            is AppScreen.StationScreen -> listOf(
                "station",
                Uri.encode(screen.station.code),
                Uri.encode(screen.station.name),
                Uri.encode(screen.station.timeZoneId.orEmpty()),
            ).joinToString("|")
            is AppScreen.TripScreen -> listOf(
                "trip",
                Uri.encode(screen.trainNumber),
                Uri.encode(screen.date),
                Uri.encode(screen.ticketId.orEmpty()),
                Uri.encode(screen.favoriteTripKey.orEmpty()),
            ).joinToString("|")
        }

        internal fun decodeScreen(value: String): AppScreen? {
            val parts = value.split('|')
            return when (parts.firstOrNull()) {
                "home" -> AppScreen.Home
                "search" -> AppScreen.Search
                "tickets" -> AppScreen.Tickets
                "settings" -> AppScreen.Settings
                "station" -> parts.getOrNull(1)?.let { code ->
                    AppScreen.StationScreen(
                        Station(
                            code = Uri.decode(code),
                            name = Uri.decode(parts.getOrNull(2).orEmpty()).ifBlank { Uri.decode(code) },
                            timeZoneId = Uri.decode(parts.getOrNull(3).orEmpty()).ifBlank { null },
                        ),
                    )
                }
                "trip" -> parts.getOrNull(1)?.let { train ->
                    AppScreen.TripScreen(
                        trainNumber = Uri.decode(train),
                        date = Uri.decode(parts.getOrNull(2).orEmpty()),
                        ticketId = Uri.decode(parts.getOrNull(3).orEmpty()).ifBlank { null },
                        favoriteTripKey = Uri.decode(parts.getOrNull(4).orEmpty()).ifBlank { null },
                    )
                }
                else -> null
            }
        }
    }
}
