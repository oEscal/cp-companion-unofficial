package pt.cpcompanion.wear

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SwipeToDismissBox

@Composable
internal fun WearSwipeDismiss(screenKey: String?, onDismissed: () -> Unit, content: @Composable () -> Unit) {
    if (Build.VERSION.SDK_INT >= 36) {
        // Wear OS 6+ handles swipe-back through the platform and the existing BackHandlers.
        content()
    } else key(screenKey) {
        SwipeToDismissBox(onDismissed = onDismissed, modifier = Modifier.fillMaxSize()) { isBackground ->
            if (isBackground) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            else content()
        }
    }
}
