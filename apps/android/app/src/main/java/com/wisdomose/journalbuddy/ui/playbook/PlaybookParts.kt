package com.wisdomose.journalbuddy.ui.playbook

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.PlaybookStatsDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.BoxChip
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.Stat
import com.wisdomose.journalbuddy.ui.components.rememberSyncedTextFieldState
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.log.decimalOrNull
import com.wisdomose.journalbuddy.ui.theme.JbColors
import java.math.BigDecimal

// Pieces the Playbook, Setup and Variant screens share, measured from `Mobile — Setup: London breakout`.

/** The variant's key in a square: black for the main variant (22, radius 6; 20 radius 5 in override rows). */
@Composable
fun KeyBox(key: String, main: Boolean, size: Dp = 22.dp) {
    val shape = RoundedCornerShape(if (size < 22.dp) 5.dp else 6.dp)
    Box(
        Modifier.size(size).background(if (main) JbColors.black else JbColors.tint, shape).border(1.dp, JbColors.border, shape),
        contentAlignment = Alignment.Center,
    ) { Text(key, style = text(11, FontWeight.Medium, if (main) JbColors.onBlack else JbColors.text)) }
}

/** "Main" (black), "Testing 6/20", "Retired". */
@Composable
fun StatusPill(v: VariantDto, modifier: Modifier = Modifier) {
    val main = v.status == VariantDto.Status.main
    val label = when (v.status) {
        VariantDto.Status.main -> stringResource(R.string.variant_main)
        VariantDto.Status.retired -> stringResource(R.string.variant_retired)
        else -> stringResource(R.string.variant_testing, v.stats.trades.toInt(), v.decideAfterTrades.toInt())
    }
    Text(
        label,
        style = text(11, FontWeight.Medium, if (main) JbColors.onBlack else JbColors.text),
        modifier = modifier.background(if (main) JbColors.black else JbColors.tint, RoundedCornerShape(99.dp))
            .border(1.dp, if (main) JbColors.black else JbColors.border, RoundedCornerShape(99.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** The Setup frame's four figures: Trades, Win, Avg R, Rules (closed trades breaking no rule). */
@Composable
fun playbookStats(s: PlaybookStatsDto): List<Stat> = listOf(
    Stat(stringResource(R.string.stat_trades), s.trades.toString(), tag = "stat-trades"),
    Stat(stringResource(R.string.stat_win), s.winRate?.let { Format.pct(Format.dec(it)) } ?: "—"),
    Stat(stringResource(R.string.stat_avg_r), Format.r(s.avgR), resultColor(Format.dec(s.avgR)?.signum())),
    Stat(stringResource(R.string.stat_rules), s.rulesFollowedPct?.let { Format.pct(Format.dec(it)) } ?: "—"),
)

/** A panel's head: title 14/500, a dim meta on the right. */
@Composable
fun PanelHead(title: String, meta: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = text(14, FontWeight.Medium), modifier = Modifier.weight(1f))
        if (meta != null) Text(meta, style = text(12, color = JbColors.dim))
    }
}

/** A full-width outlined button inside a panel: "New variant" (radius 10, 13/500, icon 15). */
@Composable
fun PanelButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit, enabled: Boolean, tag: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).background(JbColors.app, shape).border(1.dp, JbColors.border, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 9.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(icon, JbColors.text, 15.dp)
        Text(label, style = text(13, FontWeight.Medium))
    }
}

/** "+ Add rule" under a rules panel. */
@Composable
fun AddRow(label: String, onClick: () -> Unit, enabled: Boolean, tag: String) {
    Row(
        Modifier.alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 4.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(JbIcons.plus, JbColors.text, 14.dp)
        Text(label, style = text(13))
    }
}

/**
 * A rule line: its number in a tinted square (entry rules; an empty one when a variant leaves it out) or a
 * ban mark (skip rules), the text 13, and a pill for how a variant changes it. A replaced rule shows what it [was] under it, struck through.
 */
@Composable
fun RuleLine(skip: Boolean, number: Int?, text: String, onClick: (() -> Unit)?, was: String? = null, pill: String? = null, removed: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        val shape = RoundedCornerShape(6.dp)
        when {
            skip -> Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { LucideIcon(JbIcons.ban, JbColors.sub, 15.dp) }
            number != null -> Box(Modifier.size(20.dp).background(JbColors.tint, shape).border(1.dp, JbColors.border, shape), contentAlignment = Alignment.Center) {
                Text(number.toString(), style = text(11))
            }
            else -> Box(Modifier.size(20.dp).border(1.dp, JbColors.border, shape))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text,
                style = text(13, if (pill != null && !removed) FontWeight.Medium else FontWeight.Normal, if (removed) JbColors.dim else JbColors.text)
                    .copy(textDecoration = if (removed) TextDecoration.LineThrough else null),
            )
            if (was != null) Text(was, style = text(12, color = JbColors.dim).copy(textDecoration = TextDecoration.LineThrough))
        }
        if (pill != null) {
            Text(
                pill, style = text(10, FontWeight.Medium, JbColors.onBlack),
                modifier = Modifier.background(if (removed) JbColors.dim else JbColors.black, RoundedCornerShape(99.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
fun limitLabel(field: LimitField): String = stringResource(
    when (field) {
        LimitField.Risk -> R.string.limit_risk
        LimitField.DailyLoss -> R.string.limit_daily_loss
        LimitField.MaxTrades -> R.string.limit_max_trades
        LimitField.Cooloff -> R.string.limit_cooloff
    },
)

/** "0.5%", "$150", "−2R", "2", "30 min"; "Off" when the setup has none. */
@Composable
fun limitText(field: LimitField, v: LimitValue?, currency: String?): String {
    if (v == null) return stringResource(R.string.limit_off)
    return when (field) {
        LimitField.Risk -> if (v.kind == RiskKind.Amount) amountText(v.value, currency) else Format.pct(v.value)
        LimitField.DailyLoss -> Format.r(v.value.negate())
        LimitField.MaxTrades -> v.value.toPlainString()
        LimitField.Cooloff -> stringResource(R.string.limit_minutes, v.value.toInt())
    }
}

private fun amountText(value: BigDecimal, currency: String?): String =
    if (currency != null) Format.moneyShort(value, currency) else Format.number(value, if (value.stripTrailingZeros().scale() > 0) 2 else 0)

/** A limit row: label 14, value 13 sub (tagged `limit-value-<field>`), chevron; [sub] for a variant's inherited value. */
@Composable
fun LimitRow(field: LimitField, value: String, onClick: () -> Unit, enabled: Boolean, sub: String? = null) {
    Divider()
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 11.dp).testTag("limit-${field.tag}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(limitLabel(field), style = text(14))
            if (sub != null) Text(sub, style = text(12, color = JbColors.dim))
        }
        Text(value, style = text(13, color = JbColors.sub), modifier = Modifier.testTag("limit-value-${field.tag}"))
        LucideIcon(JbIcons.chevronRight, JbColors.dim, 16.dp)
    }
}

/** `Override B`: a variant's own value under the setup's, on the rail colour. */
@Composable
fun OverrideRow(v: VariantDto, field: LimitField, value: String, onClick: () -> Unit, enabled: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).alpha(if (enabled) 1f else 0.4f).background(JbColors.rail, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp).testTag("limit-${field.tag}-${v.key}"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyBox(v.key, main = false, size = 20.dp)
        Text(v.name, style = text(13, color = JbColors.sub), modifier = Modifier.weight(1f))
        Text(value, style = text(13, color = JbColors.sub))
        LucideIcon(JbIcons.chevronRight, JbColors.dim, 14.dp)
    }
}

/**
 * `Sheet — Edit limit` (and its `· Fixed amount` state), per PLAN.md §15.1: risk per trade as a percentage or a
 * fixed amount; the other limits as a number. For a [variant] it sets the variant's own value, mode and value
 * together, and can hand it back to the setup's; for the setup an optional limit can be turned off.
 */
@Composable
fun EditLimitSheet(vm: SetupViewModel, setup: SetupDto, variant: VariantDto?, field: LimitField, currency: String?, onDismiss: () -> Unit) {
    val own = variant?.let { Limits.override(it.overrides, field) }
    val start = if (variant != null) Limits.of(variant.limits, field) else Limits.of(setup.limits, field)
    var kind by remember { mutableStateOf(start?.kind ?: RiskKind.Pct) }
    var input by remember { mutableStateOf(start?.value?.stripTrailingZeros()?.toPlainString() ?: "") }
    val k = if (field == LimitField.Risk) kind else null
    val value = input.decimalOrNull()
    JbSheet(limitLabel(field), onDismiss) {
        Text(stringResource(R.string.limit_for, variant?.let { "${it.key} · ${it.name}" } ?: setup.name), style = text(13, color = JbColors.sub))
        if (field == LimitField.Risk) {
            Segmented(
                listOf(RiskKind.Pct to stringResource(R.string.risk_kind_pct), RiskKind.Amount to stringResource(R.string.risk_kind_amount)),
                kind,
                { if (it != kind) { kind = it; input = "" } },
            )
        }
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        Stepper(
            input, { input = it },
            suffix = when (field) {
                LimitField.Risk -> if (kind == RiskKind.Pct) "%" else currency
                LimitField.DailyLoss -> "R"
                LimitField.MaxTrades -> null
                LimitField.Cooloff -> stringResource(R.string.limit_minutes_unit)
            },
            onStep = { up -> input = Limits.stepped(field, k, value, up).toPlainString() },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Limits.presets(field, k).forEach { p ->
                val label = when (field) {
                    LimitField.DailyLoss -> Format.r(p, signed = false)
                    else -> limitText(field, LimitValue(k, p), currency)
                }
                BoxChip(label, value?.compareTo(p) == 0, { input = p.toPlainString() }, Modifier.weight(1f))
            }
        }
        PrimaryButton(
            stringResource(R.string.save), onClick = { vm.setLimit(setup, variant, field, LimitValue(k, value!!), onDismiss) },
            enabled = Limits.valid(field, value), busy = vm.busy, modifier = Modifier.testTag("limit-save"),
        )
        val clear = when {
            variant != null && own != null -> R.string.limit_use_setup
            variant == null && field != LimitField.Risk && start != null -> R.string.limit_turn_off
            else -> null
        }
        if (clear != null) {
            SecondaryButton(stringResource(clear), onClick = { vm.setLimit(setup, variant, field, null, onDismiss) }, enabled = !vm.busy, bordered = false, modifier = Modifier.testTag("limit-clear"))
        }
    }
}

/** The sheet's stepper: a black-bordered box, radius 14, round − and + (44, tint), the value 28/500 between. */
@Composable
private fun Stepper(value: String, onValue: (String) -> Unit, suffix: String?, onStep: (Boolean) -> Unit) {
    val state = rememberSyncedTextFieldState(value, onValue)
    Row(
        Modifier.fillMaxWidth().border(1.dp, JbColors.black, RoundedCornerShape(14.dp)).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(JbIcons.minus, stringResource(R.string.step_down), "limit-minus") { onStep(false) }
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = text(28, FontWeight.Medium).copy(textAlign = TextAlign.Center),
            cursorBrush = SolidColor(JbColors.text),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f).testTag("limit-input"),
        )
        if (!suffix.isNullOrEmpty()) Text(suffix, style = text(16, color = JbColors.sub))
        StepButton(JbIcons.plus, stringResource(R.string.step_up), "limit-plus") { onStep(true) }
    }
}

@Composable
private fun StepButton(@DrawableRes icon: Int, description: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).background(JbColors.tint, CircleShape).clickable(role = Role.Button, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { LucideIcon(icon, JbColors.text, 18.dp, description) }
}
