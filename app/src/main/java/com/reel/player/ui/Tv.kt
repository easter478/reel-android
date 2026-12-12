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
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
/**
 * The default selection look on a TV for anything not drawn as a [Spot]: a soft rounded light fill (no square fill,
 * no growing, so nothing gets cut off at the edges).
 */
class FocusGlow(private val ring: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = GlowNode(interactionSource, ring.copy(.16f), null, 0.dp, solid = false)
    override fun equals(other: Any?) = other is FocusGlow && other.ring == ring
    override fun hashCode() = ring.hashCode()
}

/**
 * Spotlight selection (TV): the selected item gets a solid white rounded fill. Pair it with [Spot] so the item's text
 * and icons turn dark while it is selected. [radius] null = round for small square items, a pill for short ones,
 * 16 dp corners otherwise; [inset] keeps the fill off the edges of rows sitting inside a group.
 */
class SpotGlow(private val radius: androidx.compose.ui.unit.Dp? = null, private val inset: androidx.compose.ui.unit.Dp = 0.dp, private val dark: Boolean = true) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        GlowNode(interactionSource, if (dark) SpotFill else SpotFillLight, radius, inset, solid = true, pressedFill = if (dark) Color(0xFFDADADF) else Color(0xFF34343C))
    override fun equals(other: Any?) = other is SpotGlow && other.radius == radius && other.inset == inset && other.dark == dark
    override fun hashCode() = 31 * (31 * radius.hashCode() + inset.hashCode()) + dark.hashCode()
}

/** Dark theme: a white spotlight. Light theme: a near-black one, so it still stands out on light cards. */
val SpotFill = Color(0xFFF5F5F7)
val SpotFillLight = Color(0xFF1C1C22)

private class GlowNode(private val source: InteractionSource, private val fill: Color, private val radius: androidx.compose.ui.unit.Dp?,
                       private val inset: androidx.compose.ui.unit.Dp, private val solid: Boolean, private val pressedFill: Color = Color(0xFFDADADF)) : Modifier.Node(), DrawModifierNode {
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
        if (!focused && !pressed) { drawContent(); return }
        val i = inset.toPx()
        val w = size.width - 2 * i; val h = size.height - 2 * i
        val r = radius?.toPx() ?: when {
            size.minDimension < 96.dp.toPx() && size.width / size.height in .8f..1.25f -> minOf(w, h) / 2
            h <= 60.dp.toPx() -> h / 2
            else -> 16.dp.toPx()
        }
        val c = when {
            focused && solid -> if (pressed) pressedFill else fill
            focused -> if (pressed) fill.copy(.28f) else fill
            else -> Color.White.copy(.12f)
        }
        // the fill goes under the item's content, so its (now dark) text and icons sit on it
        drawRoundRect(c, topLeft = Offset(i, i), size = Size(w, h), cornerRadius = CornerRadius(r, r))
        drawContent()
    }
}

/** Colours for the content of a selected [Spot] item: dark on the white spotlight, or (light theme) white on the dark one. */
fun spotTokens(base: Tokens): Tokens {
    if (!base.dark) {
        val w = Color(0xFFF5F5F7)
        return base.copy(dark = true, text = w, muted = w.copy(.72f), faint = w.copy(.46f), onAccent = Color.White, accentText = Color(0xFFFB7185),
            accentSoft = Color(0xFFFB7185).copy(.22f), glassTint = w.copy(.06f), chromeTint = w.copy(.06f), row = w.copy(.10f),
            segmentOn = w.copy(.16f), hairline = w.copy(.12f), textShadow = Color.Transparent)
    }
    val ink = Color(0xFF0E0E12)
    return base.copy(dark = false, text = ink, muted = ink.copy(.68f), faint = ink.copy(.42f), onAccent = ink, accentText = Color(0xFFBE123C),
        accentSoft = Color(0xFFE11D48).copy(.14f), glassTint = ink.copy(.04f), chromeTint = ink.copy(.04f), row = ink.copy(.07f),
        segmentOn = ink.copy(.10f), hairline = ink.copy(.10f), textShadow = Color.Transparent)
}

/**
 * TV spotlight: while [source] (the item's clickable) is selected, everything inside reads dark-on-white colours from
 * [LocalTokens]. Use with `indication = spot()` on that clickable. Off a TV it changes nothing.
 */
@androidx.compose.runtime.Composable
fun Spot(source: InteractionSource, content: @androidx.compose.runtime.Composable () -> Unit) {
    val base = LocalTokens.current
    val focused = if (Tv.on) source.collectIsFocusedAsState().value else false
    val themeDark = LocalThemeDark.current ?: base.dark
    val t = if (focused) androidx.compose.runtime.remember(base) { spotTokens(base) } else base
    androidx.compose.runtime.CompositionLocalProvider(LocalTokens provides t, LocalSpotOn provides focused, LocalThemeDark provides themeDark, content = content)
}

/** The app theme's dark flag, kept from outside the nearest [Spot] (whose own colours flip while selected). */
val LocalThemeDark = androidx.compose.runtime.staticCompositionLocalOf<Boolean?> { null }

/** True inside a [Spot] item that is selected right now. */
val LocalSpotOn = androidx.compose.runtime.staticCompositionLocalOf { false }

/** The indication for a [Spot] item's clickable: the white spotlight on a TV, the normal one elsewhere. */
@androidx.compose.runtime.Composable
fun spot(radius: androidx.compose.ui.unit.Dp? = null, inset: androidx.compose.ui.unit.Dp = 0.dp): androidx.compose.foundation.Indication =
    if (Tv.on) {
        val dark = LocalThemeDark.current ?: LocalTokens.current.dark
        androidx.compose.runtime.remember(radius, inset, dark) { SpotGlow(radius, inset, dark) }
    } else androidx.compose.foundation.LocalIndication.current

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

/**
 * OK on the remote: a short press runs [onClick], holding it runs [onLong] once. Remotes signal a hold in
 * different ways (key repeats, a long-press flag, or just a long gap before the key comes up), so all three count.
 */
fun Modifier.okHold(onClick: () -> Unit, onLong: () -> Unit): Modifier = this.then(Modifier.onPreviewKeyEvent { ev ->
    val ok = ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter
    if (!ok) return@onPreviewKeyEvent false
    val n = ev.nativeKeyEvent
    when (ev.type) {
        KeyEventType.KeyDown -> {
            if (n.repeatCount == 0) { OkPress.long = false; OkPress.down = true }
            else if (OkPress.down && !OkPress.long) { OkPress.long = true; onLong() }
        }
        KeyEventType.KeyUp -> {
            if (OkPress.down && !OkPress.long) { if (n.eventTime - n.downTime >= 550) onLong() else onClick() }
            OkPress.down = false; OkPress.long = false
        }
    }
    true
})

private object OkPress { var down = false; var long = false }
