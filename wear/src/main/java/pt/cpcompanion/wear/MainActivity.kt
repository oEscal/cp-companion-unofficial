package pt.cpcompanion.wear

import android.Manifest
import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import pt.cpcompanion.model.MAX_TRACKING_INTERVAL_MILLIS
import pt.cpcompanion.wear.shared.WearProtocol

class MainActivity : ComponentActivity() {
    private val selectedTicket = MutableStateFlow<String?>(null)
    private val tripOpenRequest = MutableStateFlow(0L)
    private val notificationsEnabled = MutableStateFlow(false)
    private val promotionEnabled = MutableStateFlow(true)
    private val alertVibrationEnabled = MutableStateFlow(true)
    private val repository get() = (application as WearApplication).repository
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsEnabled.value = granted
        lifecycleScope.launch { repository.refresh(); repository.synchronize() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedTicket.value = savedInstanceState?.getString(WearNotifications.EXTRA_TICKET_ID) ?: ticketFromIntent(intent)
        setContent {
            val entries by repository.entries.collectAsStateWithLifecycle()
            val loaded by repository.loaded.collectAsStateWithLifecycle()
            val selected by selectedTicket.collectAsStateWithLifecycle()
            val openRequest by tripOpenRequest.collectAsStateWithLifecycle()
            val enabled by notificationsEnabled.collectAsStateWithLifecycle()
            val promoted by promotionEnabled.collectAsStateWithLifecycle()
            val vibrating by alertVibrationEnabled.collectAsStateWithLifecycle()
            val synchronizing by repository.synchronizing.collectAsStateWithLifecycle()
            WearApp(
                entries = entries, loaded = loaded, selectedTicketId = selected,
                notificationsEnabled = enabled, promotionEnabled = promoted,
                synchronizing = synchronizing,
                tripOpenRequest = openRequest,
                onSelect = { selectedTicket.value = it },
                onEnableNotifications = ::enableNotifications,
                onPromotionSettings = {
                    val action = if (Build.VERSION.SDK_INT >= 37) Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS
                    else Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    openSettings(Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                },
                onSync = { lifecycleScope.launch { repository.synchronize() } },
                onShowNotification = { id -> lifecycleScope.launch { repository.showAgain(id) } },
                alertVibrationEnabled = vibrating,
                onAlertSettings = {
                    openSettings(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, WearNotifications.ALERT_CHANNEL))
                },
            )
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val nextSync = SystemClock.elapsedRealtime() + MAX_TRACKING_INTERVAL_MILLIS
                    repository.synchronize()
                    delay(nextSync - SystemClock.elapsedRealtime())
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("permission_requested", false)
        ) {
            getPreferences(MODE_PRIVATE).edit { putBoolean("permission_requested", true) }
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        val notifications = WearNotifications(this)
        notificationsEnabled.value = notifications.canPostTracking()
        alertVibrationEnabled.value = notifications.alertsCanVibrate()
        promotionEnabled.value = notifications.promotionEnabled()
        lifecycleScope.launch { repository.refresh() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ticketFromIntent(intent)?.let {
            selectedTicket.value = it
            tripOpenRequest.value += 1
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(WearNotifications.EXTRA_TICKET_ID, selectedTicket.value)
        super.onSaveInstanceState(outState)
    }

    private fun enableNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun openSettings(intent: Intent) {
        try { startActivity(intent) }
        catch (_: ActivityNotFoundException) {
            runCatching { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
        }
    }
}

internal fun ticketFromIntent(intent: Intent): String? = (
    intent.getStringExtra(WearNotifications.EXTRA_TICKET_ID) ?: intent.data?.takeIf {
        it.scheme == "cpcompanion" && it.host == "trip" && it.pathSegments.size == 1
    }?.lastPathSegment
    )?.takeIf(WearProtocol::validTicketId)
