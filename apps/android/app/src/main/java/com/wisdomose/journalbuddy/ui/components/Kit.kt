package com.wisdomose.journalbuddy.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.ui.theme.Geist
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.theme.JbShapes
import com.wisdomose.journalbuddy.ui.theme.JbType

// The signed-in app's building blocks, measured from the `Mobile — …` and `Sheet — …` frames.

private val PANEL = RoundedCornerShape(14.dp)

fun text(size: Int, weight: FontWeight = FontWeight.Normal, color: Color = JbColors.text) =
    TextStyle(fontFamily = Geist, fontSize = size.sp, fontWeight = weight, color = color)

/** A tab or pushed screen: rail background, the frames' body padding [6,16,16,16] and 12 between blocks, pull to refresh. */
@Composable
fun AppScreen(
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    header: @Composable ColumnScope.() -> Unit,
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(JbColors.rail).statusBarsPadding()) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp)) { header() }
        val list = @Composable {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
        if (onRefresh != null) PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) { list() }
        else list()
    }
}

/** A tab's header: title 26/500 and round icon buttons. */
@Composable
fun TabHeader(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = text(26, FontWeight.Medium))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }
}

/** A pushed screen's header: back chevron 24, title 22/500 (20 with a sub line). */
@Composable
fun BackHeader(title: String, onBack: () -> Unit, sub: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 2.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        LucideIcon(JbIcons.chevronLeft, JbColors.text, 24.dp, stringResource(R.string.back), Modifier.clickable(role = Role.Button, onClick = onBack))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = text(if (sub != null) 20 else 22, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = text(12, color = JbColors.dim))
        }
        action?.invoke()
    }
}

@Composable
fun RoundIconButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit, size: Dp = 38.dp, enabled: Boolean = true) {
    Box(
        Modifier.size(size).alpha(if (enabled) 1f else 0.4f).background(JbColors.app, CircleShape).border(1.dp, JbColors.border, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { LucideIcon(icon, JbColors.text, 17.dp, description) }
}

/** White card, radius 14, 1px border. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(14.dp), spacing: Dp = 8.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().background(JbColors.app, PANEL).border(1.dp, JbColors.border, PANEL).padding(padding),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/** A card of rows separated by 1px lines (padding [0,14]). */
@Composable
fun ListPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Panel(modifier, PaddingValues(horizontal = 14.dp), 0.dp, content)

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(JbColors.border))

/** The 11/500 dim caps label above a group: "FOLDERS". [indent] lines it up with a panel's rows; sheets use 0. */
@Composable
fun SectionLabel(label: String, modifier: Modifier = Modifier, indent: Dp = 8.dp) =
    Text(label.uppercase(), style = text(11, FontWeight.Medium, JbColors.dim), modifier = modifier.padding(start = indent))

/** A row in a [ListPanel]: icon 18, title 14–15, optional sub, value and chevron. */
@Composable
fun ListRow(
    title: String,
    first: Boolean,
    @DrawableRes icon: Int? = null,
    sub: String? = null,
    value: String? = null,
    chevron: Boolean = true,
    tint: Color = JbColors.text,
    titleSize: Int = 14,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    if (!first) Divider()
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = if (titleSize >= 15) 13.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) LucideIcon(icon, tint, 18.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = text(titleSize, color = tint))
            if (sub != null) Text(sub, style = text(12, color = JbColors.dim))
        }
        if (value != null) Text(value, style = text(13, color = JbColors.sub))
        trailing?.invoke()
        if (chevron && onClick != null) LucideIcon(JbIcons.chevronRight, JbColors.dim, 16.dp)
    }
}

/** Pill chip, radius 99: black with a check when selected. */
@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, check: Boolean = true, small: Boolean = false) {
    val shape = RoundedCornerShape(99.dp)
    Row(
        modifier.background(if (selected) JbColors.black else JbColors.app, shape).border(1.dp, if (selected) JbColors.black else JbColors.border, shape)
            .clickable(role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = if (small) 10.dp else 12.dp, vertical = if (small) 5.dp else 7.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected && check) LucideIcon(JbIcons.check, JbColors.onBlack, 13.dp)
        Text(label, style = text(if (small) 12 else 13, FontWeight.Medium, if (selected) JbColors.onBlack else JbColors.text))
    }
}

/** A box chip that shares a row evenly (timeframes, moments, currencies): radius 10. */
@Composable
fun BoxChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.background(if (selected) JbColors.black else JbColors.app, shape).border(1.dp, if (selected) JbColors.black else JbColors.border, shape)
            .clickable(role = Role.RadioButton, onClick = onClick).padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = text(13, FontWeight.Medium, if (selected) JbColors.onBlack else JbColors.text)) }
}

/** Segmented control: tint2 track, the selected segment white with a border. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier, fill: Boolean = true, segmentWidth: Dp? = null, size: Int = 13, segmentPadding: Dp = 8.dp) {
    Row(modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier).background(JbColors.tint2, JbShapes.input).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier.then(if (segmentWidth != null) Modifier.width(segmentWidth) else if (fill) Modifier.weight(1f) else Modifier)
                    .background(if (on) JbColors.app else Color.Transparent, JbShapes.control)
                    .then(if (on) Modifier.border(1.dp, JbColors.border, JbShapes.control) else Modifier)
                    .clickable(role = Role.RadioButton) { onSelect(value) }
                    .padding(vertical = segmentPadding),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = text(size, if (on) FontWeight.Medium else FontWeight.Normal, if (on) JbColors.text else JbColors.sub)) }
        }
    }
}

/** Small card with a label and a number: Dashboard and Calendar stats. */
@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier, color: Color = JbColors.text, size: Int = 20) {
    Column(modifier.background(JbColors.app, PANEL).border(1.dp, JbColors.border, PANEL).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = text(11, color = JbColors.sub))
        Text(value, style = text(size, FontWeight.Medium, color))
    }
}

/** One figure in a [StatStrip]; [tag] goes on its value for tests. */
data class Stat(val label: String, val value: String, val color: Color = JbColors.text, val tag: String? = null)

/** A row of figures in one card split by 1px lines (Folder, Setup: "Trades 24 · Win 62% · …"). */
@Composable
fun StatStrip(stats: List<Stat>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).background(JbColors.app, PANEL).border(1.dp, JbColors.border, PANEL)) {
        stats.forEachIndexed { i, s ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(JbColors.border))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.label, style = text(11, color = JbColors.sub), maxLines = 1)
                Text(s.value, style = text(16, FontWeight.Medium, s.color), maxLines = 1, modifier = if (s.tag != null) Modifier.testTag(s.tag) else Modifier)
            }
        }
    }
}

fun resultColor(sign: Int?): Color = when {
    sign == null -> JbColors.text
    sign > 0 -> JbColors.gain
    sign < 0 -> JbColors.loss
    else -> JbColors.text
}

/** The "not synced" marker on anything still only on this phone. */
@Composable
fun NotSyncedMarker(failed: Boolean = false) {
    Row(Modifier.testTag("not-synced"), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        LucideIcon(JbIcons.cloudOff, if (failed) JbColors.loss else JbColors.warnInk, 12.dp)
        Text(stringResource(if (failed) R.string.not_synced_failed else R.string.not_synced), style = text(11, FontWeight.Medium, if (failed) JbColors.loss else JbColors.warnInk))
    }
}

/** Shown on top of a screen's content while there is no connection. */
@Composable
fun OfflineNote(readOnly: Boolean) {
    Banner(BannerKind.Warn, JbIcons.wifiOff, stringResource(R.string.offline_title), stringResource(if (readOnly) R.string.offline_read_only else R.string.offline_saves_here))
}

@Composable
fun EmptyNote(title: String, sub: String? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = text(15, FontWeight.Medium), textAlign = TextAlign.Center)
        if (sub != null) Text(sub, style = text(13, color = JbColors.sub), textAlign = TextAlign.Center)
    }
}

@Composable
fun LoadingNote() {
    Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) { Spinner(JbColors.dim, 22.dp) }
}

@Composable
fun ErrorNote(onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.load_failed), style = text(14, color = JbColors.sub))
        SmallButton(stringResource(R.string.try_again), onRetry)
    }
}

/** Outlined 13/500 radius 8: "Change", "Edit", "Remove". */
@Composable
fun SmallButton(label: String, onClick: () -> Unit, enabled: Boolean = true, filled: Boolean = false, @DrawableRes icon: Int? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.alpha(if (enabled) 1f else 0.4f).background(if (filled) JbColors.black else Color.Transparent, JbShapes.control)
            .then(if (filled) Modifier else Modifier.border(1.dp, JbColors.border, JbShapes.control))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) LucideIcon(icon, if (filled) JbColors.onBlack else JbColors.text, 14.dp)
        Text(label, style = text(13, FontWeight.Medium, if (filled) JbColors.onBlack else JbColors.text))
    }
}

/** A full-width button in a colour of its own: the red "Delete account", "Remove". */
@Composable
fun DangerButton(label: String, onClick: () -> Unit, enabled: Boolean = true, busy: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled || busy) 1f else 0.4f).background(JbColors.loss, JbShapes.button)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick).padding(vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) Spinner(JbColors.onBlack, 17.dp)
        Text(label, style = JbType.button.copy(color = JbColors.onBlack))
    }
}

/**
 * A Material 3 bottom sheet dressed as the `Sheet — …` frames: top radius 22, a 36×5 grabber, a title 18/500
 * with a close cross (or [headerAction]), padding [8,16,30,16] and 12 between blocks. Scrolls when taller
 * than the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JbSheet(
    title: String,
    onDismiss: () -> Unit,
    headerAction: (@Composable () -> Unit)? = null,
    skipPartial: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartial),
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = JbColors.app,
        dragHandle = { Box(Modifier.padding(top = 8.dp).size(36.dp, 5.dp).background(JbColors.tint2, RoundedCornerShape(3.dp))) },
    ) {
        // The frame's 30 at the bottom already allows for the home bar, so the navigation bar sits inside it
        // rather than being added on top.
        val bottom = maxOf(30.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = text(18, FontWeight.Medium), modifier = Modifier.weight(1f))
                if (headerAction != null) headerAction()
                else LucideIcon(JbIcons.x, JbColors.sub, 20.dp, stringResource(R.string.close), Modifier.clickable(role = Role.Button, onClick = onDismiss))
            }
            content()
        }
    }
}

/** An option in a sheet's list (p=[11,4]): medium title when chosen, a check or a radio at the end. */
@Composable
fun OptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    first: Boolean,
    sub: String? = null,
    value: String? = null,
    radio: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    if (!first) Divider()
    Row(
        Modifier.fillMaxWidth().clickable(role = if (radio) Role.RadioButton else Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = text(14, if (selected) FontWeight.Medium else FontWeight.Normal))
            if (sub != null) Text(sub, style = text(12, color = JbColors.dim))
        }
        if (value != null) Text(value, style = text(13, color = JbColors.sub))
        if (radio) {
            Box(Modifier.size(20.dp).border(if (selected) 6.dp else 1.5.dp, if (selected) JbColors.black else JbColors.border, CircleShape))
        } else if (selected) LucideIcon(JbIcons.check, JbColors.text, 18.dp) else Spacer(Modifier.size(18.dp))
    }
}

/** The grey search box at the top of a picker sheet. */
@Composable
fun SearchBox(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    val state = rememberSyncedTextFieldState(value, onValueChange)
    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = text(14),
        cursorBrush = SolidColor(JbColors.text),
        modifier = Modifier.fillMaxWidth(),
        decorator = TextFieldDecorator { inner ->
            Row(
                Modifier.fillMaxWidth().background(JbColors.rail, JbShapes.button).border(1.dp, JbColors.border, JbShapes.button).padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LucideIcon(JbIcons.search, JbColors.dim, 16.dp)
                Box(Modifier.weight(1f)) {
                    if (state.text.isEmpty()) Text(placeholder, style = text(14, color = JbColors.dim))
                    inner()
                }
            }
        },
    )
}

/**
 * A field from the Log trade and sheet frames: label 12/500 sub, then an input radius 10, padding 12, that
 * turns black when focused. [big] is the [bigSize]/500 amount input with a [suffix] ("USD").
 */
@Composable
fun InputField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    suffix: String? = null,
    number: Boolean = false,
    big: Boolean = false,
    size: Int = 16,
    singleLine: Boolean = true,
    minHeight: Dp = 0.dp,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    error: Boolean = false,
    tag: String? = null,
    bigSize: Int = 24,
    horizontalPadding: Dp = 12.dp,
    verticalPadding: Dp = 12.dp,
    shape: Shape = JbShapes.input,
    suffixSize: Int = if (big) 14 else 13,
) {
    val state = rememberSyncedTextFieldState(value, onValueChange)
    var focused by remember { mutableStateOf(false) }
    val style = if (big) text(bigSize, FontWeight.Medium) else text(size)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) Text(label, style = text(12, FontWeight.Medium, JbColors.sub))
        BasicTextField(
            state = state,
            enabled = enabled,
            lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minHeightInLines = 3),
            textStyle = style.copy(color = if (enabled) JbColors.text else JbColors.sub),
            cursorBrush = SolidColor(JbColors.text),
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.then(if (tag != null) Modifier.testTag(tag) else Modifier),
            decorator = TextFieldDecorator { inner ->
                val color = when {
                    error -> JbColors.loss
                    focused -> JbColors.black
                    else -> JbColors.border
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = minHeight).background(if (enabled) JbColors.app else JbColors.rail, shape)
                        .border(if (focused || error) 1.5.dp else 1.dp, color, shape)
                        .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                ) {
                    if (icon != null) LucideIcon(icon, JbColors.sub, 16.dp)
                    Box(Modifier.weight(1f)) {
                        if (state.text.isEmpty()) Text(placeholder, style = style.copy(color = JbColors.dim), maxLines = 1)
                        inner()
                    }
                    if (suffix != null) Text(suffix, style = text(suffixSize, color = JbColors.sub))
                }
            },
        )
    }
}

/** A tappable field that opens a picker: looks like [InputField], shows [value] and a chevron or icon. */
@Composable
fun PickerField(value: String, onClick: () -> Unit, modifier: Modifier = Modifier, label: String? = null, @DrawableRes icon: Int? = null, placeholder: Boolean = false, enabled: Boolean = true) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) Text(label, style = text(12, FontWeight.Medium, JbColors.sub))
        Row(
            Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).border(1.dp, JbColors.border, JbShapes.input).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) LucideIcon(icon, JbColors.sub, 16.dp)
            Text(value, style = text(if (icon != null) 15 else 16, color = if (placeholder) JbColors.dim else JbColors.text), modifier = Modifier.weight(1f))
            if (icon == null) LucideIcon(JbIcons.chevronDown, JbColors.dim, 15.dp)
        }
    }
}

/** The centred dialogs (Sign out · Unsynced, Delete account): radius 20 card on a scrim. */
@Composable
fun JbDialog(onDismiss: () -> Unit, @DrawableRes icon: Int, iconTint: Color, iconBackground: Color, title: String, body: String, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(20.dp).fillMaxWidth().background(JbColors.app, RoundedCornerShape(20.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(44.dp).background(iconBackground, CircleShape), contentAlignment = Alignment.Center) { LucideIcon(icon, iconTint, 20.dp) }
            Text(title, style = text(19, FontWeight.Medium))
            Text(body, style = text(14, color = JbColors.sub))
            content()
        }
    }
}

/** Grey rounded note (the frames' rail-coloured result boxes). */
@Composable
fun GreyBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(JbColors.rail, JbShapes.button).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

/** An on/off switch drawn in the frames' palette: black track when on, the knob at the end it points to. Its row takes the tap. */
@Composable
fun SwitchMark(checked: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.size(40.dp, 24.dp).background(if (checked) JbColors.black else JbColors.tint2, CircleShape).padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(18.dp).background(JbColors.app, CircleShape)) }
}
