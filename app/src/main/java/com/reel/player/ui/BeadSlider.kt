package com.reel.player.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The app's one slider style: thin line, round white bead with a soft accent halo, and a value bubble above the
 * bead while dragging (or while selected with the remote). Left / Right move it by one [step] on a TV.
 */
@Composable
fun BeadSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, step: Float = 0f,
               bubble: String? = null, desc: String = "", modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    val change by rememberUpdatedState(onChange)
    var dragging by remember { mutableStateOf(false) }
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
    fun snap(v: Float): Float {
        var x = v.coerceIn(range.start, range.endInclusive)
        if (step > 0f) x = (range.start + ((x - range.start) / step).roundToInt() * step).coerceIn(range.start, range.endInclusive)
        return x
    }
    val frac = ((value - range.start) / span).coerceIn(0f, 1f)
    val active = dragging || focused
    val halo by animateDpAsState(if (active) 9.dp else 4.dp, tween(Motion.press), label = "halo")
    val pop by animateFloatAsState(if (active) 1f else 0f, tween(Motion.press), label = "bubble")
    BoxWithConstraints(
        modifier.fillMaxWidth().height(if (bubble != null) 56.dp else 40.dp)
            .semantics {
                contentDescription = desc
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { v -> change(snap(v)); true }
            }
            .onPreviewKeyEvent { ev ->
                val dir = when (ev.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
                if (dir == 0) return@onPreviewKeyEvent false
                if (ev.type == KeyEventType.KeyDown) change(snap(value + dir * (if (step > 0f) step else span / 20f)))
                true
            }
            .focusable(interactionSource = src)
    ) {
        val w = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val thumb = 18.dp
        fun at(x: Float) = snap(range.start + (x / w).coerceIn(0f, 1f) * span)
        Box(Modifier.matchParentSize()
            .pointerInput(range, step) { detectTapGestures(onPress = { o -> dragging = true; change(at(o.x)); tryAwaitRelease(); dragging = false }) }
            .pointerInput(range, step) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragging = true; change(at(o.x)) },
                    onDragEnd = { dragging = false }, onDragCancel = { dragging = false },
                ) { ch, _ -> ch.consume(); change(at(ch.position.x)) }
            })
        val y = if (bubble != null) 8.dp else 0.dp
        // track and fill
        Box(Modifier.align(Alignment.CenterStart).offset(y = y).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(t.row)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).clip(RoundedCornerShape(2.dp)).background(t.accent))
        }
        // bead with a soft accent halo; a white ring shows it is selected with the remote
        val x = maxWidth * frac - thumb / 2
        Box(Modifier.align(Alignment.CenterStart).offset(x = x - halo, y = y).size(thumb + halo * 2).clip(CircleShape).background(t.accent.copy(alpha = .32f)))
        Box(Modifier.align(Alignment.CenterStart).offset(x = x, y = y).size(thumb).shadow(3.dp, CircleShape).clip(CircleShape).background(Color.White)
            .then(if (focused) Modifier.border(2.dp, t.accent, CircleShape) else Modifier))
        if (bubble != null && pop > 0f) {
            Box(Modifier.align(Alignment.CenterStart).offset(x = x + thumb / 2, y = y - 30.dp).graphicsLayer {
                    alpha = pop; scaleX = .7f + .3f * pop; scaleY = .7f + .3f * pop; translationX = -size.width / 2; transformOrigin = TransformOrigin(.5f, 1f) }
                .clip(RoundedCornerShape(Radius.sm)).background(t.accent).padding(horizontal = 9.dp, vertical = 4.dp)) {
                T(bubble, Type.caption, t.onAccent, maxLines = 1)
            }
        }
    }
}
