package pt.cpcompanion.wear

import android.content.Context
import androidx.core.net.toUri
import android.util.Log
import androidx.wear.phone.interactions.notifications.BridgingConfig
import androidx.wear.phone.interactions.notifications.BridgingManager
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import pt.cpcompanion.wear.shared.WatchEntry
import pt.cpcompanion.wear.shared.WearLifecycle
import pt.cpcompanion.wear.shared.WearProtocol
import pt.cpcompanion.wear.shared.WearUpdate
import pt.cpcompanion.wear.shared.reduceWatchUpdate
import pt.cpcompanion.wear.shared.withoutFinishedJourney

class WearRepository internal constructor(context: Context, private val cache: EncryptedWearCache) {
    constructor(context: Context) : this(context, EncryptedWearCache(context.applicationContext))

    private val context = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val syncMutex = Mutex()
    private val _synchronizing = MutableStateFlow(false)
    val synchronizing = _synchronizing.asStateFlow()
    private val notifications = WearNotifications(this.context)
    private val _entries = MutableStateFlow<Map<String, WatchEntry>>(emptyMap())
    val entries = _entries.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded = _loaded.asStateFlow()
    private var bridgeSuppressed: Boolean? = null
    private val agingDeadlines = mutableMapOf<String, Long>()
    private val ready = scope.async {
        mutex.withLock {
            cache.read()?.let { encoded ->
                runCatching { WearProtocol.json.decodeFromString<List<WatchEntry>>(encoded) }.getOrNull()
                    ?.filter { it.update.schemaVersion == WearProtocol.VERSION }
                    ?.let { cached ->
                        val entries = cached.map(WatchEntry::withoutFinishedJourney)
                            .associateBy { entry -> entry.update.ticketId }
                        // Migrate old caches too; hiding finished cards alone would retain their details.
                        if (cached.any { it != entries[it.update.ticketId] }) persist(entries)
                        _entries.value = entries
                    }
            }
            notifications.createChannels()
            _entries.value.values.forEach { notifications.show(it, null) }
            configureBridging()
            scheduleAging()
            _loaded.value = true
        }
    }

    suspend fun receive(item: DataItem, liveDelivery: Boolean) = withContext(Dispatchers.IO) {
        val id = WearProtocol.ticketId(item.uri.path) ?: return@withContext
        val bytes = runCatching {
            val map = DataMapItem.fromDataItem(item).dataMap
            map.getByteArray(WearProtocol.PAYLOAD_KEY) ?: map.getAsset(WearProtocol.ASSET_KEY)?.let { asset ->
                val response = Tasks.await(Wearable.getDataClient(context).getFdForAsset(asset), 5, TimeUnit.SECONDS)
                try { response.inputStream.use { it.readWearPayload() } }
                finally { response.release() }
            }
        }.getOrNull() ?: return@withContext
        val update = WearProtocol.decode(bytes, id) ?: return@withContext
        accept(update, liveDelivery)
    }

    suspend fun accept(update: WearUpdate, liveDelivery: Boolean) {
        ready.await()
        mutex.withLock {
            val change = reduceWatchUpdate(_entries.value[update.ticketId], update, System.currentTimeMillis(), liveDelivery)
                ?: return@withLock
            val entries = _entries.value + (update.ticketId to change.entry)
            persist(entries)
            _entries.value = entries
            notifications.show(change.notificationEntry, change.alert)
            configureBridging()
            scheduleAging()
        }
    }

    suspend fun dismiss(ticketId: String, sessionId: String) {
        ready.await()
        mutex.withLock {
            val entry = _entries.value[ticketId]?.takeIf { it.update.sessionId == sessionId } ?: return@withLock
            val entries = _entries.value + (ticketId to entry.copy(dismissedSessionId = sessionId))
            persist(entries)
            _entries.value = entries
            notifications.cancel(ticketId)
            scheduleAging()
        }
    }

    suspend fun showAgain(ticketId: String) = withContext(Dispatchers.IO) {
        ready.await()
        mutex.withLock {
            val entry = _entries.value[ticketId] ?: return@withLock
            val restored = entry.copy(dismissedSessionId = null)
            val entries = _entries.value + (ticketId to restored)
            persist(entries)
            _entries.value = entries
            notifications.show(restored, null)
            scheduleAging()
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        ready.await()
        mutex.withLock {
            // Ended and removed entries were already handled on delivery or at startup.
            _entries.value.values.forEach {
                if (it.update.lifecycle == WearLifecycle.ACTIVE) notifications.show(it, null)
            }
            configureBridging()
        }
    }

    /** Try once to recover a missed delivery using the existing expiry job. No CP request. */
    suspend fun refreshAfterTimeout() {
        ready.await()
        val now = System.currentTimeMillis()
        val missedUpdate = entries.value.values.any { entry ->
            val journey = entry.update.journey
            !entry.dismissed && entry.update.lifecycle == WearLifecycle.ACTIVE &&
                journey != null && !journey.dataStale && journey.isStale(now)
        }
        if (missedUpdate) synchronize() else refresh()
    }

    suspend fun synchronize() = withContext(Dispatchers.IO) {
        // Foreground refresh, pull-to-refresh and reconnect can arrive together.
        if (!syncMutex.tryLock()) return@withContext
        _synchronizing.value = true
        try {
            ready.await()
            runCatching {
                val buffer = Tasks.await(Wearable.getDataClient(context).getDataItems(
                    "wear://*${WearProtocol.JOURNEY_PREFIX}".toUri(), DataClient.FILTER_PREFIX,
                ), 5, TimeUnit.SECONDS)
                val items = try { buffer.map { it.freeze() } } finally { buffer.release() }
                items.forEach { receive(it, liveDelivery = false) }
                val phone = Tasks.await(Wearable.getCapabilityClient(context).getCapability(
                    WearProtocol.PHONE_CAPABILITY, CapabilityClient.FILTER_REACHABLE,
                ), 5, TimeUnit.SECONDS)
                phone.nodes.forEach {
                    Tasks.await(Wearable.getMessageClient(context).sendMessage(it.id, WearProtocol.REQUEST_SYNC, byteArrayOf()), 5, TimeUnit.SECONDS)
                }
            }.onFailure {
                if (it is CancellationException) throw it
                Log.w("WearSync", "Phone synchronization unavailable")
            }
            refresh()
        } finally {
            _synchronizing.value = false
            syncMutex.unlock()
        }
    }

    private fun persist(entries: Map<String, WatchEntry>) = cache.write(
        WearProtocol.json.encodeToString(ListSerializer(WatchEntry.serializer()), entries.values.toList()),
    )

    private fun configureBridging() {
        val enabled = notifications.canPostTracking()
        if (bridgeSuppressed == enabled) return
        try {
            val config = BridgingConfig.Builder(context, true).apply {
                if (enabled) addExcludedTag(WearProtocol.JOURNEY_BRIDGE_TAG)
            }.build()
            BridgingManager.fromContext(context).setConfig(config)
            bridgeSuppressed = enabled
        } catch (_: RuntimeException) {
            // Some emulator/OEM images omit the bridging service. Native notifications still work.
        }
    }

    private fun scheduleAging() {
        val now = System.currentTimeMillis()
        _entries.value.forEach { (id, entry) ->
            val deadline = entry.update.journey?.ongoingUntil(now)
            if (entry.update.lifecycle != WearLifecycle.ACTIVE || entry.dismissed || deadline == null) {
                if (agingDeadlines.remove(id) != null) WorkManager.getInstance(context).cancelUniqueWork("wear-age-$id")
            } else if (agingDeadlines[id] != deadline) {
                WorkManager.getInstance(context).enqueueUniqueWork("wear-age-$id", ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<WearRefreshWorker>()
                        .setInitialDelay(deadline - now, TimeUnit.MILLISECONDS).build())
                agingDeadlines[id] = deadline
            }
        }
    }
}
