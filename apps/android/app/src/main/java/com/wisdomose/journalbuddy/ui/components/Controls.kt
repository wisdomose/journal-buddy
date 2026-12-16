package com.wisdomose.journalbuddy.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.theme.JbMotion
import com.wisdomose.journalbuddy.ui.theme.JbShapes
import com.wisdomose.journalbuddy.ui.theme.JbType

/** "Journal Buddy" in Geist 600. There is no logo icon. */
@Composable
fun Wordmark() = Text(stringResource(R.string.wordmark), style = JbType.wordmark)

@Composable
fun Gap(height: Dp) = Spacer(Modifier.height(height))

@Composable
fun BackRow(onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LucideIcon(
            JbIcons.chevronLeft, JbColors.text, 22.dp, stringResource(R.string.back),
            Modifier.clickable(role = Role.Button, onClick = onBack),
        )
    }
}

@Composable
fun ScreenTitle(title: String, sub: String?, display: Boolean = false) {
    Text(title, style = if (display) JbType.display else JbType.title, modifier = Modifier.fillMaxWidth())
    if (sub != null) {
        Gap(6.dp)
        Text(sub, style = JbType.body, modifier = Modifier.fillMaxWidth())
    }
}

/** A spinning `loader-circle`, as the busy buttons and the Checking screen show. */
@Composable
fun Spinner(tint: Color, size: Dp) {
    val angle by rememberInfiniteTransition(label = "spinner").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle",
    )
    LucideIcon(JbIcons.loaderCircle, tint, size, modifier = Modifier.rotate(angle))
}

/**
 * Size of a button's icon or busy spinner. A label-only button's content is held to the same height,
 * so swapping "Sign in" for the busy "Signing in…" (another button, with a spinner) moves nothing.
 */
private val BUTTON_ICON = 17.dp

/**
 * Black, full-width, radius 12: the main action. Disabled shows at 40% like the frames, or [muted] (tint2
 * with a dim label, as Log trade's Save). [busy] puts a spinner in front of the label, in the icon's place
 * when there is one; the button keeps its size.
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
    muted: Boolean = false,
    textSize: Int = 15,
) {
    val active = enabled && !busy
    val greyed = muted && !enabled && !busy
    val ink = if (greyed) JbColors.dim else JbColors.onBlack
    Row(
        modifier
            .fillMaxWidth()
            .alpha(if (enabled || busy || muted) 1f else 0.4f)
            .background(if (greyed) JbColors.tint2 else JbColors.black, JbShapes.button)
            .clickable(enabled = active, role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            busy -> Spinner(JbColors.onBlack, BUTTON_ICON)
            icon != null -> LucideIcon(icon, ink, BUTTON_ICON)
        }
        Text(text, style = JbType.button.copy(color = ink, fontSize = textSize.sp))
    }
}

/** White with a 1px border (or none, for "Not now"-style actions). */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    bordered: Boolean = true,
) {
    Box(
        modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f)
            .background(JbColors.app, JbShapes.button)
            .then(if (bordered) Modifier.border(1.dp, JbColors.border, JbShapes.button) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp)
            .heightIn(min = BUTTON_ICON),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = JbType.button)
    }
}

@Composable
fun DividerWithText(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(1.dp).background(JbColors.border))
        Text(text, style = JbType.small.copy(color = JbColors.dim))
        Box(Modifier.weight(1f).height(1.dp).background(JbColors.border))
    }
}

/** Icon + small coloured line under a field or code: errors, and "Email confirmed". */
@Composable
fun InlineMessage(text: String, color: Color = JbColors.loss, @DrawableRes icon: Int = JbIcons.circleAlert) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LucideIcon(icon, color, 14.dp)
        Text(text, style = JbType.small.copy(color = color))
    }
}

enum class FieldKind { Text, Email, Password }

/**
 * A [TextFieldState] that follows [value] from the screen's state and reports typing through
 * [onValueChange], so screens keep plain strings while the field uses Compose's state-based text input.
 */
@Composable
internal fun rememberSyncedTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val state = rememberTextFieldState(value)
    val latest by rememberUpdatedState(onValueChange)
    val current by rememberUpdatedState(value)
    LaunchedEffect(value) { if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value) }
    LaunchedEffect(state) { snapshotFlow { state.text.toString() }.collect { if (it != current) latest(it) } }
    return state
}

@Composable
fun LabeledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    kind: FieldKind = FieldKind.Text,
    placeholder: String = "",
    error: String? = null,
    highlightError: Boolean = error != null,
    enabled: Boolean = true,
    trailingLabel: (@Composable () -> Unit)? = null,
    imeAction: ImeAction = ImeAction.Next,
    /** Test tag on the text field itself, for the end-to-end tests. */
    tag: String? = null,
) {
    val state = rememberSyncedTextFieldState(value, onValueChange)
    var focused by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val borderColor = when {
        highlightError -> JbColors.loss
        focused -> JbColors.black
        else -> JbColors.border
    }
    val borderWidth = if (highlightError || focused) 1.5.dp else 1.dp
    val decorator = TextFieldDecorator { inner ->
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (enabled) JbColors.app else JbColors.rail, JbShapes.input)
                .border(borderWidth, borderColor, JbShapes.input)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                if (state.text.isEmpty()) Text(placeholder, style = JbType.input.copy(color = JbColors.dim))
                inner()
            }
            if (kind == FieldKind.Password) {
                LucideIcon(
                    if (visible) JbIcons.eyeOff else JbIcons.eye, JbColors.dim, 17.dp,
                    stringResource(if (visible) R.string.hide_password else R.string.show_password),
                    Modifier.clickable(role = Role.Button) { visible = !visible },
                )
            }
        }
    }
    val textStyle = JbType.input.copy(color = if (enabled) JbColors.text else JbColors.sub)
    val fieldModifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
        .then(if (tag != null) Modifier.testTag(tag) else Modifier)
    Column(modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = JbType.label.copy(color = if (highlightError) JbColors.loss else JbColors.sub))
            trailingLabel?.invoke()
        }
        if (kind == FieldKind.Password) {
            BasicSecureTextField(
                state = state,
                enabled = enabled,
                textStyle = textStyle,
                cursorBrush = SolidColor(JbColors.text),
                textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
                textObfuscationCharacter = '•',
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
                modifier = fieldModifier,
                decorator = decorator,
            )
        } else {
            BasicTextField(
                state = state,
                enabled = enabled,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = textStyle,
                cursorBrush = SolidColor(JbColors.text),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (kind == FieldKind.Email) KeyboardType.Email else KeyboardType.Text,
                    imeAction = imeAction,
                ),
                modifier = fieldModifier,
                decorator = decorator,
            )
        }
        // Its 6dp gap opens with it, so nothing below moves before the message does.
        Reveal(error) {
            Gap(6.dp)
            InlineMessage(it)
        }
    }
}

enum class BannerKind { Error, Warn, Info, Ok }

/** What a [Banner] says, so a screen can name the banner it wants and [RevealBanner] can hold it while it closes. */
data class BannerContent(val kind: BannerKind, @DrawableRes val icon: Int, val title: String, val body: String? = null)

/**
 * Shows [value] through [content] when it is not null, opening and closing it in place with
 * [JbMotion.revealIn] and [JbMotion.revealOut]: banners and error lines, which would otherwise push
 * everything under them down in one frame. While closing it keeps drawing the last value it had, so
 * the message doesn't go blank on its way out. Put a gap that belongs to the content inside it.
 */
@Composable
fun <T : Any> Reveal(value: T?, content: @Composable (T) -> Unit) {
    val held = remember { arrayOfNulls<Any>(1) }
    if (value != null) held[0] = value
    @Suppress("UNCHECKED_CAST")
    val shown = (value ?: held[0]) as T?
    AnimatedVisibility(visible = value != null, enter = JbMotion.revealIn, exit = JbMotion.revealOut) {
        if (shown != null) Column(Modifier.fillMaxWidth()) { content(shown) }
    }
}

/** The banner above a form, with the 16dp under it, opening and closing in place; null shows none. */
@Composable
fun RevealBanner(content: BannerContent?) {
    Reveal(content) {
        Banner(it.kind, it.icon, it.title, it.body)
        Gap(16.dp)
    }
}

@Composable
fun Banner(kind: BannerKind, @DrawableRes icon: Int, title: String, body: String? = null, modifier: Modifier = Modifier) {
    val (bg, ink) = when (kind) {
        BannerKind.Error -> JbColors.errBg to JbColors.loss
        BannerKind.Warn -> JbColors.warnBg to JbColors.warnInk
        BannerKind.Info -> JbColors.infoBg to JbColors.text
        BannerKind.Ok -> JbColors.okBg to JbColors.gain
    }
    Row(
        modifier.fillMaxWidth().background(bg, JbShapes.panel).border(1.dp, JbColors.border, JbShapes.panel).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LucideIcon(icon, ink, 18.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = JbType.bannerTitle.copy(color = ink))
            if (body != null) Text(body, style = JbType.bannerBody)
        }
    }
}

/** The grey note with a `mail-open` icon under the code boxes. */
@Composable
fun LinkNote(text: String) {
    Row(
        Modifier.fillMaxWidth().background(JbColors.rail, JbShapes.panel).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LucideIcon(JbIcons.mailOpen, JbColors.sub, 17.dp)
        Text(text, style = JbType.note, modifier = Modifier.weight(1f))
    }
}

@Composable
fun RuleRow(text: String, met: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        LucideIcon(if (met) JbIcons.circleCheck else JbIcons.circleX, if (met) JbColors.gain else JbColors.loss, 14.dp)
        Text(text, style = JbType.small.copy(color = if (met) JbColors.sub else JbColors.loss))
    }
}

/** "New here? Create an account": plain text then a tappable medium-weight link. */
@Composable
fun FooterLink(lead: String, link: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
        Text(lead, style = JbType.body)
        Text(link, style = JbType.bodyStrong, modifier = Modifier.clickable(role = Role.Button, onClick = onClick))
    }
}

/** Circle icon, title and sub, centred: the Email link, Add passkey and Session ended screens. */
@Composable
fun CenteredStatus(
    @DrawableRes icon: Int,
    iconTint: Color,
    iconBackground: Color,
    title: String,
    sub: String?,
    circle: Dp = 72.dp,
    spinning: Boolean = false,
    extra: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(circle).background(iconBackground, CircleShape), contentAlignment = Alignment.Center) {
            if (spinning) Spinner(iconTint, circle * 0.44f) else LucideIcon(icon, iconTint, circle * 0.44f)
        }
        Text(title, style = JbType.statusTitle, textAlign = TextAlign.Center, modifier = Modifier.width(330.dp))
        if (sub != null) Text(sub, style = JbType.body, textAlign = TextAlign.Center, modifier = Modifier.width(320.dp))
        extra?.invoke()
    }
}
