package pt.cpcompanion.wear

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import pt.cpcompanion.TrainTrackerApplication
import pt.cpcompanion.wear.shared.WearProtocol

class WearPhoneListenerService : WearableListenerService() {
    private val sync get() = (application as TrainTrackerApplication).container.wearSync

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WearProtocol.REQUEST_SYNC && event.data.isEmpty()) sync.resynchronize()
    }

    override fun onCapabilityChanged(info: CapabilityInfo) {
        if (info.name == WearProtocol.WATCH_CAPABILITY && info.nodes.isNotEmpty()) sync.resynchronize()
    }
}
