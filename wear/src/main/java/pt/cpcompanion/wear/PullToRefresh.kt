package pt.cpcompanion.wear

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme

/** Only consumes downward overscroll left over at the top of the list. */
@Composable
internal fun PullToRefresh(
    refreshing: Boolean,
    enabled: Boolean = true,
    onRefresh: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    var distance by remember { mutableFloatStateOf(0f) }
    val isRefreshing by rememberUpdatedState(refreshing)
    val isEnabled by rememberUpdatedState(enabled)
    val refresh by rememberUpdatedState(onRefresh)
    val connection = remember(threshold) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!isEnabled || source != NestedScrollSource.UserInput || available.y >= 0 || distance == 0f) return Offset.Zero
                val consumed = available.y.coerceAtLeast(-distance)
                distance += consumed
                return Offset(0f, consumed)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!isEnabled || source != NestedScrollSource.UserInput || available.y <= 0 || isRefreshing) return Offset.Zero
                distance = (distance + available.y).coerceAtMost(threshold * 2)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val pulled = distance > 0
                if (distance >= threshold && !isRefreshing && isEnabled) refresh()
                distance = 0f
                return if (pulled && available.y > 0) Velocity(0f, available.y) else Velocity.Zero
            }
        }
    }
    val refreshLabel = stringResource(R.string.refresh)
    Box(Modifier.fillMaxSize().testTag("refresh-container").nestedScroll(connection).semantics {
        customActions = if (!enabled) emptyList() else listOf(CustomAccessibilityAction(refreshLabel) {
            if (isRefreshing) false else { refresh(); true }
        })
    }) {
        content()
        if (refreshing || distance > 0f) {
            val label = stringResource(if (refreshing) R.string.refreshing else R.string.refresh)
            val color = MaterialTheme.colorScheme.primary
            val rotation = if (refreshing) {
                val transition = rememberInfiniteTransition(label = "refresh")
                val angle by transition.animateFloat(0f, 360f,
                    infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "rotation")
                angle
            } else -90f
            Canvas(Modifier.align(Alignment.TopCenter).padding(top = 24.dp).size(28.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
                .padding(6.dp).semantics { contentDescription = label }) {
                drawArc(color, rotation, if (refreshing) 270f else 360f * (distance / threshold).coerceAtMost(1f),
                    useCenter = false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}
