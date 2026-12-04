package pt.cpcompanion.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch
import pt.cpcompanion.wear.shared.WearProtocol
import pt.cpcompanion.wear.shared.isUserDismissal

class DismissJourneyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(WearNotifications.EXTRA_TICKET_ID)?.takeIf(WearProtocol::validTicketId) ?: return
        val session = intent.getStringExtra(WearNotifications.EXTRA_SESSION_ID) ?: return
        // Android may send the delete intent for setTimeoutAfter as well as a user swipe.
        // Expiration must never suppress future live updates for this session.
        if (!isUserDismissal(intent.getLongExtra(WearNotifications.EXTRA_EXPIRY, 0), System.currentTimeMillis())) return
        val pending = goAsync()
        val repository = (context.applicationContext as WearApplication).repository
        repository.scope.launch {
            try { repository.dismiss(id, session) } finally { pending.finish() }
        }
    }
}
