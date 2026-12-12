package com.reel.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reel.player.data.Prefs
import com.reel.player.data.ThemeMode
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * Reel design tokens — single source of truth in code (see THEME.md).
 * Cinema minimalism: the video is the hero, chrome is quiet frosted glass, one rose accent.
 */
@Immutable
data class Tokens(
    val dark: Boolean,
    val text: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,        // fills (buttons, progress, selected)
    val onAccent: Color,
    val accentText: Color,    // accent used as text/icon on the theme background
    val accentSoft: Color,    // selected chip / row tint
    val glassTint: Color,     // cards, groups, fields inside content
    val chromeTint: Color,    // frosted floating bars (with blur)
    val sheetTint: Color,     // player panels over video (near solid)
    val sheet: Color,         // app sheets, dialogs, menus (solid theme surface)
    val row: Color,           // fields, chips, segmented track
    val segmentOn: Color,     // selected segment of a segmented control
    val hairline: Color,
    val washTop: Color,
    val washBottom: Color,
    val glowA: Color,
    val glowB: Color,
    val textShadow: Color,
    val good: Color,
    val warn: Color,
    val bad: Color,
)

private val Rose = Color(0xFFE11D48)

val LightTokens = Tokens(
    dark = false,
    text = Color(0xFF1C1C1E), muted = Color(0xFF1C1C1E).copy(.68f), faint = Color(0xFF1C1C1E).copy(.40f),
    accent = Rose, onAccent = Color.White, accentText = Color(0xFFBE123C), accentSoft = Rose.copy(.12f),
    glassTint = Color.White.copy(.58f), chromeTint = Color.White.copy(.55f), sheetTint = Color(0xFFF7F7FA).copy(.96f), sheet = Color(0xFFF7F7FA),
    row = Color(0xFF1C1C1E).copy(.06f), segmentOn = Color.White, hairline = Color(0xFF1C1C1E).copy(.10f),
    washTop = Color(0xFFF2F2F7), washBottom = Color(0xFFE5E5EA), glowA = Rose.copy(.10f), glowB = Color(0xFF6366F1).copy(.08f),
    textShadow = Color.White.copy(.4f),
    good = Color(0xFF16A34A), warn = Color(0xFFD97706), bad = Color(0xFFDC2626),
)

val DarkTokens = Tokens(
    dark = true,
    text = Color(0xFFF5F5F7), muted = Color(0xFFF5F5F7).copy(.64f), faint = Color(0xFFF5F5F7).copy(.40f),
    accent = Rose, onAccent = Color.White, accentText = Color(0xFFFB7185), accentSoft = Rose.copy(.20f),
    glassTint = Color.White.copy(.06f), chromeTint = Color(0xFF1C1C1E).copy(.35f), sheetTint = Color(0xFF161618).copy(.95f), sheet = Color(0xFF1A1A1D),
    row = Color.White.copy(.08f), segmentOn = Color.White.copy(.16f), hairline = Color.White.copy(.12f),
    washTop = Color(0xFF1C1C1E), washBottom = Color(0xFF0B0B0D), glowA = Rose.copy(.16f), glowB = Color(0xFF6366F1).copy(.12f),
    textShadow = Color.Black.copy(.4f),
    good = Color(0xFF22C55E), warn = Color(0xFFF59E0B), bad = Color(0xFFF87171),
)

/** On-video chrome is always cinema-dark (white on scrim) in both themes, so it reads over any picture. */
object Cinema {
    val icon = Color.White
    val dim = Color.White.copy(.72f)
    val pill = Color.Black.copy(.38f)
    val pillRim = Color.White.copy(.14f)
    val scrimTop = Brush.verticalGradient(listOf(Color.Black.copy(.62f), Color.Transparent))
    val scrimBottom = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.72f)))
    val track = Color.White.copy(.24f)
    val buffered = Color.White.copy(.40f)
    val shadow = Shadow(Color.Black.copy(.5f), Offset(0f, 1f), 4f)
    val letterbox = Color.Black
    val thumb = Color.White
    val tick = Color.Black.copy(.55f)
    val badge = Color.Black.copy(.55f)
    val panelScrim = Color.Black.copy(.35f)
    val errorScrim = Color.Black.copy(.70f)
    val tile = Color.White.copy(.08f)
    val audioBase = Color(0xFF0B0B0D)
}

val LocalTokens = staticCompositionLocalOf { DarkTokens }
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

object Space { val xs = 4.dp; val s = 8.dp; val m = 12.dp; val l = 16.dp; val xl = 20.dp; val xxl = 24.dp; val xxxl = 32.dp }
object Radius { val sm = 8.dp; val md = 14.dp; val lg = 20.dp; val xl = 28.dp; val pill = 99.dp }

object Type {
    val hero = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.5).sp)
    val title = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.2).sp)
    val heading = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 21.sp)
    val bodyStrong = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 21.sp)
    val small = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val caption = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
    val label = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .6.sp)
    val clock = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
}

object Motion { const val press = 160; const val fade = 250; const val screen = 280; const val crossfade = 600 }

@Composable
fun isDark(): Boolean = when (Prefs.theme) {
    ThemeMode.System -> isSystemInDarkTheme()
    ThemeMode.Light -> false
    ThemeMode.Dark -> true
}

@Composable
fun ReelTheme(content: @Composable () -> Unit) {
    val dark = isDark()
    val t = if (dark) DarkTokens else LightTokens
    val scheme = if (dark) darkColorScheme(
        primary = t.accent, onPrimary = t.onAccent, background = t.washBottom, surface = t.sheet, onSurface = t.text,
        onBackground = t.text, surfaceVariant = t.row, onSurfaceVariant = t.muted, outline = t.hairline, secondaryContainer = t.accentSoft,
        surfaceContainer = t.sheet, surfaceContainerHigh = t.sheet, surfaceContainerHighest = t.sheet, surfaceContainerLow = t.sheet,
    ) else lightColorScheme(
        primary = t.accent, onPrimary = t.onAccent, background = t.washTop, surface = t.sheet, onSurface = t.text,
        onBackground = t.text, surfaceVariant = t.row, onSurfaceVariant = t.muted, outline = t.hairline, secondaryContainer = t.accentSoft,
        surfaceContainer = t.sheet, surfaceContainerHigh = t.sheet, surfaceContainerHighest = t.sheet, surfaceContainerLow = t.sheet,
    )
    CompositionLocalProvider(LocalTokens provides t) {
        MaterialTheme(colorScheme = scheme) {
            // TV remote: the selected item glows instead of rippling
            if (Tv.on) CompositionLocalProvider(androidx.compose.foundation.LocalIndication provides FocusGlow(t.text), content = content)
            else content()
        }
    }
}

/** The soft backdrop every non-player screen sits on: a neutral wash with two faint glows, so glass has something to frost. */
@Composable
fun Wash(modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    Canvas(modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(t.washTop, t.washBottom)))
        val m = maxOf(size.width, size.height)
        drawCircle(Brush.radialGradient(listOf(t.glowA, Color.Transparent), center = Offset(size.width * .95f, size.height * .02f), radius = m * .55f),
            radius = m * .55f, center = Offset(size.width * .95f, size.height * .02f))
        drawCircle(Brush.radialGradient(listOf(t.glowB, Color.Transparent), center = Offset(0f, size.height * .85f), radius = m * .5f),
            radius = m * .5f, center = Offset(0f, size.height * .85f))
    }
}

/** Cards, settings groups and fields: a low-alpha tint of the theme + hairline rim. Blends into the wash, never a grey box. */
@Composable
fun Modifier.card(radius: Dp = Radius.md, selected: Boolean = false): Modifier {
    val t = LocalTokens.current
    val shape = RoundedCornerShape(radius)
    return this.clip(shape).background(if (selected) t.accentSoft else t.glassTint).border(1.dp, if (selected) t.accent.copy(.45f) else t.hairline, shape)
}

/** TV dock: solid near-black pill with a hairline rim and soft shadow (no frosting, which looks grainy on TV boxes). */
@Composable
fun Modifier.dock(): Modifier {
    val t = LocalTokens.current
    val shape = RoundedCornerShape(Radius.pill)
    val fill = if (t.dark) Color(0xFF17171D) else Color(0xFFF7F7FA)
    return this.shadow(16.dp, shape, ambientColor = Color.Black.copy(.5f), spotColor = Color.Black.copy(.5f)).clip(shape).background(fill)
        .border(1.dp, t.hairline, shape).padding(6.dp)
}

/** Floating bars (tab bar, top bar): real frosted glass (blur of the screen under it + theme tint + hairline). */
@Composable
fun Modifier.chrome(radius: Dp): Modifier {
    val t = LocalTokens.current
    val haze = LocalHaze.current
    val shape = RoundedCornerShape(radius)
    if (haze == null) return this.clip(shape).background(t.sheetTint).border(1.dp, t.hairline, shape)
    val style = remember(t) {
        HazeBlurStyle {
            blurEnabled(true)
            blurRadius(30.dp)
            noiseFactor(0f) // no grain: it showed as a speckled bar on TVs
            backgroundColor(t.washBottom)
        }
    }
    return this.clip(shape).hazeBlur(input = HazeInput.Sources(haze), style = style).background(t.chromeTint).border(1.dp, t.hairline, shape)
}
