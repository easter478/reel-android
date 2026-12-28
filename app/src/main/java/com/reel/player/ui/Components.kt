package com.reel.player.ui

import androidx.compose.ui.semantics.selected

import androidx.compose.ui.semantics.semantics

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import com.reel.player.player.Engine
import com.reel.player.player.VlcPrompt
import com.reel.player.data.Proto
import com.reel.player.data.Prefs
import com.reel.player.data.Server
import com.reel.player.data.Servers

@Composable
fun T(text: String, style: androidx.compose.ui.text.TextStyle = Type.body, color: Color = LocalTokens.current.text, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) =
    Text(text, style = style, color = color, modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** 44dp round icon button with a press scale. */
@Composable
fun IconBtn(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = LocalTokens.current.text, size: Dp = 44.dp, filled: Boolean = false, onClick: () -> Unit) {
    val base = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) .9f else 1f, androidx.compose.animation.core.tween(Motion.press), label = "press")
    Spot(src) {
        val t = LocalTokens.current
        // selected on a TV: dark icon on the white spotlight (accent icons keep a darker accent)
        val ink = if (LocalSpotOn.current) (if (tint == base.accentText || tint == base.accent) t.accentText else t.text) else tint
        Box(
            modifier.size(size).scale(s).clip(CircleShape)
                .then(if (filled) Modifier.background(t.row) else Modifier)
                .clickable(interactionSource = src, indication = if (Tv.on) spot() else null, role = Role.Button, onClickLabel = label, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = label, tint = ink, modifier = Modifier.size(size * .5f)) }
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = if (onBack != null) Space.xs else Space.xl, end = Space.s, top = Space.s, bottom = Space.s),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
        Column(Modifier.weight(1f).padding(start = if (onBack != null) Space.xs else 0.dp)) {
            T(title, if (onBack != null) Type.title else Type.hero, maxLines = 1)
            subtitle?.let { T(it, Type.small, LocalTokens.current.muted, maxLines = 1) }
        }
        actions()
    }
}


@Composable
fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, actionLabel: String? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
    val t = LocalTokens.current
    Row(
        modifier.minimumInteractiveComponentSize().height(36.dp).clip(RoundedCornerShape(Radius.pill))
            .background(if (selected) t.accent else t.row)
            .then(if (selected) Modifier else Modifier.border(1.dp, t.hairline, RoundedCornerShape(Radius.pill)))
            .semantics { this.selected = selected }
            .clickable(interactionSource = src, indication = spot(), onClickLabel = actionLabel, role = Role.Tab, onClick = onClick).padding(horizontal = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, null, tint = if (selected) t.onAccent else t.muted, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(Space.s)) }
        T(text, if (selected && LocalSpotOn.current) Type.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) else Type.caption,
            if (selected) t.onAccent else t.text, maxLines = 1)
    }
    }
}

@Composable
fun <E> Segmented(options: List<E>, selected: E, label: (E) -> String, modifier: Modifier = Modifier, onSelect: (E) -> Unit) {
    val t = LocalTokens.current
    Row(modifier.clip(RoundedCornerShape(Radius.pill)).background(t.row).padding(3.dp)) {
        options.forEach { o ->
            val on = o == selected
            val src = remember { MutableInteractionSource() }
            Spot(src) {
                val st = LocalTokens.current
                Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(Radius.pill))
                    .background(if (on) st.segmentOn else Color.Transparent)
                    .semantics { this.selected = on }
                    .clickable(interactionSource = src, indication = spot(), role = Role.Tab) { onSelect(o) }, contentAlignment = Alignment.Center) {
                    T(label(o), Type.caption, if (on) st.text else st.muted, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    T(text.uppercase(), Type.label, LocalTokens.current.muted, modifier.padding(start = Space.xs, top = Space.l, bottom = Space.s))

@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth().card(Radius.lg), content = content)

@Composable
fun GroupDivider() = HorizontalDivider(Modifier.padding(start = 56.dp), thickness = 1.dp, color = LocalTokens.current.hairline)

@Composable
fun RowItem(icon: ImageVector?, title: String, subtitle: String? = null, trailing: @Composable (() -> Unit)? = null,
            onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null, onClick: (() -> Unit)? = null) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
        val t = LocalTokens.current
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.combinedClickable(interactionSource = src, indication = spot(radius = 14.dp, inset = 4.dp),
                onLongClick = onLongClick, onLongClickLabel = onLongClickLabel, onClick = onClick) else Modifier)
            .padding(horizontal = Space.l, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = t.muted, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(Space.l)) }
            Column(Modifier.weight(1f)) {
                T(title, Type.bodyStrong, maxLines = 2)
                subtitle?.let { T(it, Type.small, t.muted, maxLines = 3) }
            }
            trailing?.let { Spacer(Modifier.width(Space.s)); it() }
        }
    }
}

@Composable
fun ToggleRow(icon: ImageVector, title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    RowItem(icon, title, subtitle, trailing = {
        val t = LocalTokens.current // inside the row, so it follows the TV spotlight
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = t.onAccent,
            uncheckedTrackColor = t.row, uncheckedBorderColor = t.hairline, uncheckedThumbColor = t.muted))
    }) { onChange(!checked) }
}

/** A dialog's text button: on a TV the selected one gets the white spotlight with dark text. */
@Composable
fun DialogButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
        Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.pill))
            .clickable(interactionSource = src, indication = spot(radius = Radius.pill), enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = Space.l), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

/** A themed menu entry: on a TV the selected one gets the white spotlight with dark text, like every other item. */
@Composable
fun MenuItem(text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier,
             leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
        // own row instead of Material's DropdownMenuItem, which always draws a ripple and ignores the spotlight
        Row(modifier.fillMaxWidth().widthIn(min = 160.dp).heightIn(min = 48.dp).padding(horizontal = 4.dp).clip(RoundedCornerShape(Radius.sm))
            .clickable(interactionSource = src, indication = spot(radius = Radius.sm), role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = Space.m), verticalAlignment = Alignment.CenterVertically) {
            if (leadingIcon != null) { Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { leadingIcon() }; Spacer(Modifier.width(Space.m)) }
            Box(Modifier.weight(1f, fill = false)) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides LocalTokens.current.text) { text() }
            }
            if (trailingIcon != null) { Spacer(Modifier.width(Space.m)); Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { trailingIcon() } }
        }
    }
}

/** A row that opens a small themed menu of choices. */
@Composable
fun <E> ChoiceRow(icon: ImageVector, title: String, options: List<E>, selected: E, label: (E) -> String, hint: ((E) -> String)? = null, onSelect: (E) -> Unit) {
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    Box {
        RowItem(icon, title, hint?.invoke(selected), trailing = { T(label(selected), Type.small, LocalTokens.current.accentText, maxLines = 1) }) { open = true }
        DropdownMenu(open, { open = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md),
            border = androidx.compose.foundation.BorderStroke(1.dp, t.hairline), modifier = Modifier.align(Alignment.CenterEnd)) {
            options.forEach { o ->
                MenuItem(text = { T(label(o), Type.body, if (o == selected) LocalTokens.current.accentText else LocalTokens.current.text) },
                    trailingIcon = { if (o == selected) Icon(Icons.Rounded.Check, null, tint = LocalTokens.current.accentText) },
                    onClick = { onSelect(o); open = false })
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
    val t = LocalTokens.current
    Row(modifier.height(48.dp).clip(RoundedCornerShape(Radius.pill)).background(if (enabled) t.accent else t.row)
        .clickable(interactionSource = src, indication = spot(), enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = Space.xl),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        icon?.let { Icon(it, null, tint = if (enabled) t.onAccent else t.faint, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(Space.s)) }
        T(text, Type.bodyStrong, if (enabled) t.onAccent else t.faint, maxLines = 1)
    }
    }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
    val t = LocalTokens.current
    Row(modifier.height(48.dp).clip(RoundedCornerShape(Radius.pill)).background(t.row).border(1.dp, t.hairline, RoundedCornerShape(Radius.pill))
        .clickable(interactionSource = src, indication = spot(), role = Role.Button, onClick = onClick).padding(horizontal = Space.xl),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        icon?.let { Icon(it, null, tint = t.text, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(Space.s)) }
        T(text, Type.bodyStrong, maxLines = 1)
    }
    }
}

/** Labelled text field on a low-alpha tint (label always visible, never placeholder-only). */
@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "", password: Boolean = false,
          keyboard: KeyboardType = KeyboardType.Text, helper: String? = null,
          ime: androidx.compose.ui.text.input.ImeAction = androidx.compose.ui.text.input.ImeAction.Default, onDone: (() -> Unit)? = null) {
    val t = LocalTokens.current
    var show by remember { mutableStateOf(false) }
    TvTextInput { tvField, selected ->
    Column(modifier.fillMaxWidth()) {
        T(label, Type.caption, t.muted, Modifier.padding(start = Space.xs, bottom = 6.dp))
        Row(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(Radius.md)).background(t.row)
            .border(if (selected) 2.dp else 1.dp, if (selected) t.accent else t.hairline, RoundedCornerShape(Radius.md))
            .padding(horizontal = Space.m), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty() && placeholder.isNotEmpty()) T(placeholder, Type.body, t.muted, maxLines = 1)
                BasicTextField(value, onChange, singleLine = true, textStyle = Type.body.copy(color = t.text), cursorBrush = SolidColor(t.accent),
                    visualTransformation = if (password && !show) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard, autoCorrectEnabled = false, imeAction = ime),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { defaultKeyboardAction(androidx.compose.ui.text.input.ImeAction.Done); onDone?.invoke() }),
                    modifier = Modifier.fillMaxWidth().then(tvField))
            }
            if (password) IconBtn(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Hide password" else "Show password",
                size = 44.dp, tint = t.muted) { show = !show }
        }
        helper?.let { T(it, Type.small, t.muted, Modifier.padding(start = Space.xs, top = 4.dp)) }
    }
    }
}

/**
 * Search box that opens with the keyboard up. Placed outside scrolling lists (under the screen title) so it shows
 * however far down the list is scrolled.
 */
@Composable
fun SearchField(query: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val shape = RoundedCornerShape(Radius.md)
    TvTextInput(startArmed = true) { tvField, selected ->
    Row(modifier.fillMaxWidth().height(48.dp).clip(shape).background(t.row)
        .border(if (selected) 2.dp else 1.dp, if (selected) t.accent else t.hairline, shape).padding(start = Space.m, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = t.muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Space.s))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) T(placeholder, Type.body, t.muted, maxLines = 1)
            BasicTextField(query, onChange, singleLine = true, textStyle = Type.body.copy(color = t.text), cursorBrush = SolidColor(t.accent),
                keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { kb?.hide() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search" }.then(Modifier.focusRequester(focus)).then(tvField))
        }
        if (query.isNotEmpty()) IconBtn(Icons.Rounded.Close, "Clear search", size = 40.dp, tint = t.muted) { onChange("") }
    }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, action: @Composable (() -> Unit)? = null) {
    val t = LocalTokens.current
    Column(modifier.fillMaxWidth().padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(t.row), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = t.muted, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(Space.l))
        T(title, Type.heading)
        Spacer(Modifier.height(Space.xs))
        T(text, Type.small, t.muted, Modifier.padding(horizontal = Space.l))
        action?.let { Spacer(Modifier.height(Space.l)); it() }
    }
}

@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    Box(modifier.fillMaxWidth().height(3.dp).background(Cinema.track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(t.accent))
    }
}

/** Frames from across a phone video (10 % … 90 %), loaded after a short wait so flinging past tiles grabs nothing. */
@Composable
fun rememberFrames(uri: android.net.Uri?, enabled: Boolean): List<Thumbs.Frame>? {
    val ctx = LocalContext.current
    val frames by produceState(if (enabled && uri != null) Thumbs.cachedFrames(uri) else null, uri, enabled) {
        if (!enabled || uri == null) { value = null; return@produceState }
        if (value != null) return@produceState
        kotlinx.coroutines.delay(450)
        Thumbs.frames(ctx, uri) { value = it }
    }
    return frames
}

/**
 * Video thumbnail: the phone's own thumbnail or a frame when it can read the file, otherwise a soft gradient with an icon.
 * [cycle]: slowly flip through frames from across the video (Settings › Moving thumbnails). [frame]: show that one frame
 * instead (Filmstrip, Slide to peek). [dots]: small markers for which frame is showing.
 */
@Composable
fun Thumb(model: Any?, icon: ImageVector?, modifier: Modifier = Modifier, cycle: Boolean = Prefs.thumbCycle, frame: Int? = null,
          loadFrames: Boolean = cycle || frame != null, dots: Boolean = false) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val uri = model as? android.net.Uri
    val bmp by produceState(uri?.let { Thumbs.cached(it) }, uri) { if (uri != null && value == null) value = Thumbs.load(ctx, uri) }
    val frames = rememberFrames(uri, uri != null && loadFrames)
    val latest by rememberUpdatedState(frames)
    var idx by remember(uri) { mutableIntStateOf(-1) }
    if (cycle && frame == null && uri != null) {
        val life by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
        val resumed by rememberUpdatedState(life.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        LaunchedEffect(uri) {
            // tiles start at different moments so the screen doesn't flip all at once
            kotlinx.coroutines.delay(((uri.hashCode() and 0x7fffffff) % 1500).toLong())
            while (true) {
                kotlinx.coroutines.delay(1500)
                val f = latest
                if (f != null && f.size > 1 && resumed) idx = (idx + 1) % f.size
            }
        }
    }
    val shown = when {
        frame != null -> frames?.let { it.getOrNull(frame.coerceIn(0, it.size - 1))?.bmp } ?: bmp
        cycle -> frames?.getOrNull(idx)?.bmp ?: bmp
        else -> bmp
    }
    Box(modifier.background(t.row)) {
        androidx.compose.animation.Crossfade(shown, androidx.compose.ui.Modifier.fillMaxSize(),
            animationSpec = androidx.compose.animation.core.tween(if (frame != null) 0 else Motion.crossfade), label = "thumb") { b ->
            if (b != null) Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(t.accent.copy(.20f), t.glowB.copy(.5f), t.row))), contentAlignment = Alignment.Center) {
                if (icon != null) Icon(icon, null, tint = t.muted, modifier = Modifier.size(28.dp))
            }
        }
        val f = frames
        if (dots && f != null && f.size > 1) FrameDots(f.size, if (frame != null) frame else idx, Modifier.align(Alignment.BottomStart).padding(8.dp))
    }
}

/** Which of the frames is showing, as a row of small dots over the picture. */
@Composable
fun FrameDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(count) { i -> Box(Modifier.size(5.dp).clip(CircleShape).background(if (i == current) Cinema.icon else Cinema.track)) }
    }
}

@Composable
fun Badge(text: String, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(Radius.sm)).background(Cinema.badge).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text, style = Type.caption, color = Cinema.icon)
    }
}

fun protoIcon(p: Proto?): ImageVector = when (p) {
    Proto.SMB -> Icons.Rounded.Dns
    Proto.NFS -> Icons.Rounded.Storage
    Proto.WEBDAV -> Icons.Rounded.Cloud
    Proto.DLNA -> Icons.Rounded.Cast
    null -> Icons.Rounded.Lan
}

/** Shows libVLC prompts (share login, certificate question, errors) in the theme. */
@Composable
fun PromptHost() {
    val t = LocalTokens.current
    when (val p = Engine.prompt) {
        null -> {}
        is VlcPrompt.Login -> {
            var user by remember(p) { mutableStateOf(p.defaultUser) }
            var pass by remember(p) { mutableStateOf("") }
            var remember by remember(p) { mutableStateOf(true) }
            AlertDialog(
                onDismissRequest = { p.dialog.dismiss(); Engine.prompt = null },
                containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
                icon = { Icon(Icons.Rounded.Lock, null, tint = t.accentText) },
                title = { T(p.title.ifBlank { "Sign in to the share" }, Type.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                        if (p.text.isNotBlank()) T(p.text, Type.small, t.muted)
                        Field("User name", user, { user = it })
                        Field("Password", pass, { pass = it }, password = true)
                        val ctx = Engine.loginContext
                        if (ctx != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { remember = !remember }) {
                            Checkbox(remember, { remember = it }, colors = CheckboxDefaults.colors(checkedColor = t.accent, uncheckedColor = t.muted))
                            T("Save this login (encrypted on the phone)", Type.small)
                        }
                    }
                },
                confirmButton = {
                    DialogButton({
                        val ctx = Engine.loginContext
                        if (remember && ctx != null && user.isNotEmpty()) {
                            val existing = Servers.list.firstOrNull { it.proto == ctx.first && it.host.equals(ctx.second, true) }
                            Servers.upsert((existing ?: Server(proto = ctx.first, name = ctx.second, host = ctx.second))
                                .copy(user = user, sealedPassword = com.reel.player.data.SecretBox.seal(pass)))
                        }
                        Engine.typed = if (!remember && ctx != null && user.isNotEmpty())
                            Server(proto = ctx.first, name = ctx.second, host = ctx.second, user = user, sealedPassword = com.reel.player.data.SecretBox.seal(pass)) else null
                        p.dialog.postLogin(user, pass, false); Engine.prompt = null
                    }) { T("Sign in", Type.bodyStrong, LocalTokens.current.accentText) }
                },
                dismissButton = { DialogButton({ p.dialog.dismiss(); Engine.prompt = null }) { T("Cancel", Type.bodyStrong, LocalTokens.current.muted) } },
            )
        }
        is VlcPrompt.Question -> AlertDialog(
            onDismissRequest = { p.dialog.dismiss(); Engine.prompt = null },
            containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
            title = { T(p.title.ifBlank { "Question" }, Type.title) },
            text = { T(p.text, Type.small, t.muted) },
            confirmButton = {
                Row {
                    p.a2?.let { DialogButton({ p.dialog.postAction(2); Engine.prompt = null }) { T(it, Type.bodyStrong, LocalTokens.current.muted) } }
                    p.a1?.let { DialogButton({ p.dialog.postAction(1); Engine.prompt = null }) { T(it, Type.bodyStrong, LocalTokens.current.accentText) } }
                }
            },
            dismissButton = { p.cancel?.let { DialogButton({ p.dialog.dismiss(); Engine.prompt = null }) { T(it, Type.bodyStrong, LocalTokens.current.muted) } } },
        )
        is VlcPrompt.Error -> AlertDialog(
            onDismissRequest = { Engine.prompt = null },
            containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
            icon = { Icon(Icons.Rounded.ErrorOutline, null, tint = t.bad) },
            title = { T(p.title, Type.title) },
            text = { T(p.text, Type.small, t.muted) },
            confirmButton = { DialogButton({ Engine.prompt = null }) { T("OK", Type.bodyStrong, LocalTokens.current.accentText) } },
        )
    }
}
