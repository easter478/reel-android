package com.reel.player.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.first
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Android TV / Fire TV: no touch screen, a remote with a D-pad. Everything clickable can be reached with the
 * D-pad (Compose moves focus by direction); on a TV the selected item gets a clear glow ([FocusGlow]).
 */
object Tv {
    var on = false; private set

    fun init(c: Context) {
        val ui = c.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        val pm = c.packageManager
        on = ui.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            pm.hasSystemFeature("amazon.hardware.fire_tv") ||
            !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }

    /** Picture-in-picture: most TVs don't have it. */
    fun hasPip(c: Context) = !on && c.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
}

/**
 * The indication used on TVs for every clickable: the selected item gets a light wash and a ring in the accent
 * colour, and grows a touch. The ring is drawn inside the item's own clip, so it follows round buttons and cards.
 */
class FocusGlow(private val ring: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = FocusGlowNode(interactionSource, ring)
    override fun equals(other: Any?) = other is FocusGlow && other.ring == ring
    override fun hashCode() = ring.hashCode()
}

private class FocusGlowNode(private val source: InteractionSource, private val ring: Color) : Modifier.Node(), DrawModifierNode {
    private var focused = false
    private var pressed = false

    override fun onAttach() {
        coroutineScope.launch {
            var focus = 0; var press = 0
            source.interactions.collect { i ->
                when (i) {
                    is FocusInteraction.Focus -> focus++
                    is FocusInteraction.Unfocus -> focus--
                    is PressInteraction.Press -> press++
                    is PressInteraction.Release, is PressInteraction.Cancel -> press--
                }
                val f = focus > 0; val p = press > 0
                if (f != focused || p != pressed) { focused = f; pressed = p; invalidateDraw() }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        if (!focused) { drawContent(); if (pressed) drawRect(Color.White.copy(.12f)); return }
        scale(if (pressed) 1.0f else 1.04f) { this@draw.drawContent() }
        drawRect(Color.White.copy(if (pressed) .22f else .12f))
        val w = 3.dp.toPx()
        // round things get a round ring, cards a rounded-rectangle ring; the item's clip trims the rest
        val small = size.minDimension < 96.dp.toPx() && size.width / size.height in .8f..1.25f
        val r = if (small) size.minDimension / 2 else 14.dp.toPx()
        drawRoundRect(ring, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
            cornerRadius = CornerRadius(r, r), style = Stroke(w))
    }
}

/**
 * TV remote: a text box only brings up the on-screen keyboard after OK is pressed on it, so moving the selection
 * past a box doesn't pop the keyboard. [startArmed] opens it at once (a search box you just asked for).
 * Hands [content] a modifier for the text field and whether the box is selected (to draw its ring).
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@androidx.compose.runtime.Composable
fun TvTextInput(startArmed: Boolean = false, content: @androidx.compose.runtime.Composable (field: androidx.compose.ui.Modifier, selected: Boolean) -> Unit) {
    if (!Tv.on) { content(androidx.compose.ui.Modifier, false); return }
    var armed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(startArmed) }
    var selected by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val fm = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.ui.platform.InterceptPlatformTextInput(interceptor = { request, next ->
        androidx.compose.runtime.snapshotFlow { armed }.first { it }
        next.startInputMethod(request)
    }) {
        content(androidx.compose.ui.Modifier
            .onFocusChanged { selected = it.isFocused; if (!it.isFocused) armed = false }
            .onPreviewKeyEvent { e ->
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { if (e.type == KeyEventType.KeyUp) armed = true; false }
                    // Up/Down always leave the box (a box being typed in would otherwise keep them for its cursor)
                    Key.DirectionUp, Key.DirectionDown -> {
                        armed = false
                        if (e.type == KeyEventType.KeyDown)
                            fm.moveFocus(if (e.key == Key.DirectionUp) androidx.compose.ui.focus.FocusDirection.Up else androidx.compose.ui.focus.FocusDirection.Down)
                        true
                    }
                    Key.DirectionLeft, Key.DirectionRight -> { armed = false; false }
                    else -> false
                }
            }, selected)
    }
}
