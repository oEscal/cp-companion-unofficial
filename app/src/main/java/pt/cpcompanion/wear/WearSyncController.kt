package pt.cpcompanion.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import pt.cpcompanion.data.AppStores
import pt.cpcompanion.data.SecureStorage
import pt.cpcompanion.model.MAX_TRACKING_INTERVAL_MILLIS
import pt.cpcompanion.model.PassengerPhase
import pt.cpcompanion.model.TrackingSnapshot
import pt.cpcompanion.model.TrainTrip
import pt.cpcompanion.tracking.TrackingPolicy
import pt.cpcompanion.wear.shared.WearLifecycle
import pt.cpcompanion.wear.shared.WearProtocol
import pt.cpcompanion.wear.shared.WearUpdate
import pt.cpcompanion.wear.shared.nextWearUpdate
import pt.cpcompanion.wear.shared.shouldPublishWearUpdate

/** App-scoped sender: no CP requests, no work on the tracking service's foreground-start path. */
class WearSyncController(context: Context, private val stores: () -> AppStores) {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val mutex = Mutex()
    private val cache by lazy { SecureStorage(this.context) }
    private var loaded = false
    private val updates = linkedMapOf<String, WearUpdate>()
    private val lastPublished = mutableMapOf<String, WearUpdate>()
    private var lastCapabilityCheck = 0L
    private var companionInstalled = false

    fun start() {
        scope.launch {
            safely {
                stores().awaitReady()
                mutex.withLock {
                    load()
                    reconcile()
                    stores().trackingSnapshots.value.values.forEach { snapshot ->
                        updateLocked(snapshot, null, allowAlert = false)
                    }
                    publishAll()
                }
                stores().tickets.collect {
                    mutex.withLock { reconcile(); publishAll() }
                }
            }
        }
    }

    fun update(snapshot: TrackingSnapshot, trip: TrainTrip? = null) = enqueue {
        updateLocked(snapshot, trip, allowAlert = true)
    }

    fun end(ticketId: String) = enqueue {
        val old = updates[ticketId] ?: return@enqueue
        if (old.lifecycle != WearLifecycle.ACTIVE) return@enqueue
        val ended = old.copy(
            revision = revision(old), lifecycle = WearLifecycle.ENDED,
            journey = old.journey?.copy(phase = PassengerPhase.STOPPED), alert = null,
        )
        persist(ended)
    }

    fun resynchronize() = enqueue {
        lastCapabilityCheck = 0L
        lastPublished.clear()
        reconcile()
    }

    private fun enqueue(action: suspend () -> Unit) {
        scope.launch {
            safely {
                stores().awaitReady()
                mutex.withLock { load(); action(); publishAll() }
            }
        }
    }

    private fun load() {
        if (loaded) return
        cache.get(INDEX_KEY)?.let { encoded ->
            runCatching { WearProtocol.json.decodeFromString<List<String>>(encoded) }.getOrNull()
                ?.filter(WearProtocol::validTicketId)?.forEach { id ->
                    cache.get(CACHE_PREFIX + id)?.let { value ->
                        WearProtocol.decode(value.toByteArray(Charsets.UTF_8), id)?.let { updates[id] = it }
                    }
                }
        }
        loaded = true
    }

    private fun updateLocked(snapshot: TrackingSnapshot, trip: TrainTrip?, allowAlert: Boolean) {
        if (!WearProtocol.validTicketId(snapshot.ticketId) || stores().ticket(snapshot.ticketId) == null) return
        val old = updates[snapshot.ticketId]
        val journey = snapshot.toWearJourney(trip, old?.journey)
        val now = System.currentTimeMillis()
        val update = nextWearUpdate(old, snapshot.ticketId, journey, allowAlert, now, UUID.randomUUID().toString())
        persist(update)
    }

    private fun reconcile() {
        val tickets = stores().tickets.value.map { it.id }.toSet()
        updates.toMap().forEach { (id, old) ->
            if (id !in tickets && old.lifecycle != WearLifecycle.REMOVED) {
                // Persist a tombstone; a disconnected watch must learn about deletion on reconnect.
                persist(old.copy(revision = revision(old), lifecycle = WearLifecycle.REMOVED, journey = null, alert = null))
            } else if (old.lifecycle == WearLifecycle.ACTIVE && id !in stores().activeTicketIds.value) {
                persist(old.copy(
                    revision = revision(old), lifecycle = WearLifecycle.ENDED,
                    journey = old.journey?.copy(phase = PassengerPhase.STOPPED), alert = null,
                ))
            }
        }
    }

    private fun persist(update: WearUpdate) {
        // One bounded encrypted value per ticket avoids the recovery store's envelope size limit.
        val saved = update.forWearDelivery()
        val values = mutableMapOf(CACHE_PREFIX + saved.ticketId to WearProtocol.json.encodeToString(saved))
        // IDs stay indexed even for deletions so offline watches can catch up.
        if (saved.ticketId !in updates) {
            values[INDEX_KEY] = WearProtocol.json.encodeToString(updates.keys.toList() + saved.ticketId)
        }
        cache.putDurable(values)
        updates[saved.ticketId] = saved
    }

    private fun revision(old: WearUpdate?): Long = maxOf(System.currentTimeMillis(), (old?.revision ?: 0L) + 1)

    private fun publishAll() {
        if (updates.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - lastCapabilityCheck >= MAX_TRACKING_INTERVAL_MILLIS) {
            companionInstalled = try {
                Tasks.await(Wearable.getCapabilityClient(context).getCapability(
                    WearProtocol.WATCH_CAPABILITY, CapabilityClient.FILTER_ALL,
                ), 5, TimeUnit.SECONDS).nodes.isNotEmpty()
            } catch (_: Exception) { false }
            lastCapabilityCheck = now
        }
        updates.values.forEach { update ->
            // Do not upload journey/seat data when no counterpart app is installed.
            // Tombstones contain only opaque IDs and must retract previously synchronized data.
            if (!companionInstalled && update.lifecycle != WearLifecycle.REMOVED) return@forEach
            val sent = lastPublished[update.ticketId]
            if (sent === update) return@forEach
            val interval = stores().tracking(update.ticketId)?.let { TrackingPolicy.pollInterval(it, now) }
                ?: MAX_TRACKING_INTERVAL_MILLIS
            if (!shouldPublishWearUpdate(sent, update, nextPollAt = now + interval)) return@forEach
            val bytes = WearProtocol.encode(update)
            if (bytes.size > WearProtocol.MAX_PAYLOAD_BYTES) {
                Log.w(TAG, "Journey exceeds Wear payload limit")
                return@forEach
            }
            try {
                val request = PutDataMapRequest.create(WearProtocol.path(update.ticketId)).apply {
                    if (bytes.size < 90_000) dataMap.putByteArray(WearProtocol.PAYLOAD_KEY, bytes)
                    else dataMap.putAsset(WearProtocol.ASSET_KEY, Asset.createFromBytes(bytes))
                }.asPutDataRequest()
                // Even a freshness-only heartbeat must not be batched past the two-minute TTL.
                request.setUrgent()
                Tasks.await(Wearable.getDataClient(context).putDataItem(request), 5, TimeUnit.SECONDS)
                lastPublished[update.ticketId] = update
            } catch (_: Exception) {
                // Google Play services may be absent, updating, or temporarily unavailable.
                // Keep the durable state and retry on the next tracking update/resync.
            }
        }
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try { block() } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Log.w(TAG, "Wear synchronization unavailable", error) }
    }

    private companion object {
        const val INDEX_KEY = "wear_journey_index_v1"
        const val CACHE_PREFIX = "wear_journey_v1_"
        const val TAG = "WearSync"
    }
}
