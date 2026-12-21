package com.ghostgramlabs.pettibox.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ghostgramlabs.pettibox.R
import kotlin.math.roundToInt

/**
 * A spotlight tour: the screen dims, one element at a time is cut out of the dimming, and a card
 * beside it says what it's for. Targets mark themselves with [spotlightTarget]; [SpotlightTour]
 * scrolls each one into view and draws over the screen it sits in.
 */
@Stable
class SpotlightState {
    /** Unclipped bounds in root coordinates, so targets scrolled out of view still have a place. */
    internal val targets = mutableStateMapOf<String, Rect>()
}

fun Modifier.spotlightTarget(state: SpotlightState, key: String): Modifier =
    onGloballyPositioned { c ->
        state.targets[key] = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat()))
    }

data class SpotlightStep(val key: String, val title: String, val body: String)

/**
 * Draw inside a Box that covers the same area as the scrolling content. Touches on the dimmed area
 * are swallowed; Back, Skip and Done end the tour through [onFinish].
 */
@Composable
fun SpotlightTour(
    state: SpotlightState,
    steps: List<SpotlightStep>,
    scrollState: ScrollState?,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (steps.isEmpty()) return
    var index by remember { mutableStateOf(0) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var areaSize by remember { mutableStateOf(Size.Zero) }
    var cardHeight by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val step = steps[index]
    val last = index == steps.lastIndex

    BackHandler(onBack = onFinish)

    // Bring the target to the upper part of the screen so the card fits under it.
    LaunchedEffect(index, areaSize) {
        if (scrollState == null || areaSize == Size.Zero) return@LaunchedEffect
        val target = state.targets[step.key] ?: return@LaunchedEffect
        val top = target.top - origin.y
        val wantTop = with(density) { 96.dp.toPx() }
        val fits = top >= wantTop / 2 && target.bottom - origin.y + with(density) { 180.dp.toPx() } <= areaSize.height
        if (!fits) scrollState.animateScrollBy(top - wantTop)
    }

    val pad = with(density) { 6.dp.toPx() }
    val target = state.targets[step.key]?.let {
        Rect(it.left - origin.x - pad, it.top - origin.y - pad, it.right - origin.x + pad, it.bottom - origin.y + pad)
    } ?: Rect(Offset(areaSize.width / 2, areaSize.height / 3), Size.Zero)
    val anim = tween<Float>(350)
    val l by animateFloatAsState(target.left, anim, label = "l")
    val t by animateFloatAsState(target.top, anim, label = "t")
    val r by animateFloatAsState(target.right, anim, label = "r")
    val b by animateFloatAsState(target.bottom, anim, label = "b")

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { c ->
                origin = c.positionInRoot()
                areaSize = Size(c.size.width.toFloat(), c.size.height.toFloat())
            }
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                // Swallow touches on the dimmed area so the screen below can't be used. This sits on
                // the Canvas, a sibling under the card, not on the parent: a parent that consumes
                // every event also consumes the finger's small moves during a tap, which makes the
                // card's buttons cancel their clicks on a real phone and leaves the tour stuck.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            if (event.changes.all { !it.pressed }) break
                        }
                    }
                }
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            drawRect(Color.Black.copy(alpha = 0.66f))
            drawRoundRect(
                color = Color.Black,
                topLeft = Offset(l, t),
                size = Size((r - l).coerceAtLeast(0f), (b - t).coerceAtLeast(0f)),
                cornerRadius = CornerRadius(18.dp.toPx()),
                blendMode = BlendMode.Clear
            )
        }

        val gap = with(density) { 14.dp.toPx() }
        val below = b + gap + cardHeight <= areaSize.height
        val cardY = if (below) b + gap else (t - gap - cardHeight).coerceAtLeast(gap)
        Column(
            Modifier
                .offset { IntOffset(0, cardY.roundToInt()) }
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .onSizeChanged { cardHeight = it.height }
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(18.dp)
        ) {
            Text(
                stringResource(R.string.tour_step_count, index + 1, steps.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                step.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(
                step.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!last) {
                    TextButton(onClick = onFinish) { Text(stringResource(R.string.tour_skip)) }
                    Spacer(Modifier.weight(1f))
                }
                if (index > 0) {
                    TextButton(onClick = { index-- }) { Text(stringResource(R.string.tour_back)) }
                }
                Button(onClick = { if (last) onFinish() else index++ }) {
                    Text(stringResource(if (last) R.string.tour_done else R.string.tour_next))
                }
            }
        }
    }
}
