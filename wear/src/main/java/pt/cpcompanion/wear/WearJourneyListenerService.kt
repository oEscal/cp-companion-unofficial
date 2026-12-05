package pt.cpcompanion.wear

import android.util.Log
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import pt.cpcompanion.wear.shared.WearProtocol

class WearJourneyListenerService : WearableListenerService() {
    private val repository get() = (application as WearApplication).repository

    override fun onDataChanged(events: DataEventBuffer) {
        // Keep this service's callback alive until durable receipt and notification posting finish.
        val items = events.filter { it.type == DataEvent.TYPE_CHANGED }.map { it.dataItem.freeze() }
        runBlocking(Dispatchers.IO) {
            items.forEach {
                try { repository.receive(it, liveDelivery = true) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { Log.w("WearSync", "Could not persist incoming journey") }
            }
        }
    }

    override fun onCapabilityChanged(info: CapabilityInfo) {
        if (info.name == WearProtocol.PHONE_CAPABILITY && info.nodes.isNotEmpty()) {
            runBlocking(Dispatchers.IO) { repository.synchronize() }
        }
    }
}
