package com.wisdomose.journalbuddy.ui.playbook

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.GreyBox
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.RoundIconButton
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.StatStrip
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.theme.JbColors

/** What a variant screen sheet is open for. */
private sealed interface VariantSheet {
    data object Edit : VariantSheet
    data object Delete : VariantSheet
    data class Rule(val row: VariantRuleRow?, val skip: Boolean) : VariantSheet
    data class Limit(val field: LimitField) : VariantSheet
}

/**
 * A variant of a setup (no frame of its own; built from the Setup frame's panels and the `Dialog — New variant`
 * parts): its results and testing goal, status (make main, retire, back to testing, delete), its rules against
 * the Base rules (changed, added, removed), and its limits, each its own or the setup's.
 */
@Composable
fun VariantScreen(setupId: String, variantId: String, onBack: () -> Unit) {
    val vm = containerViewModel(key = "variant-$variantId") { SetupViewModel(it, setupId) }
    val found by vm.setup.collectAsStateWithLifecycle()
    val currency by vm.currency.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<VariantSheet?>(null) }
    var left by remember { mutableStateOf(false) }
    val s = found?.setup
    val v = s?.variants?.firstOrNull { it.id == variantId }
    // Deleted (here or elsewhere), or its setup is: nothing left to show.
    LaunchedEffect(found, v) { if (found != null && v == null && !left) { left = true; onBack() } }
    val open: (VariantSheet) -> Unit = { vm.problem = null; sheet = it }
    val edit: (@Composable () -> Unit)? = if (v == null) null else {
        { RoundIconButton(JbIcons.pencil, stringResource(R.string.variant_edit), { open(VariantSheet.Edit) }, size = 36.dp, enabled = online) }
    }
    AppScreen(header = { BackHeader(v?.let { "${it.key} · ${it.name}" } ?: "", onBack, sub = s?.name, action = edit) }, onRefresh = vm::refresh) {
        if (s == null || v == null) { item { LoadingNote() }; return@AppScreen }
        if (!online) item { OfflineNote(readOnly = true) }
        vm.notice?.let { n -> item { Banner(BannerKind.Info, JbIcons.circleCheck, stringResource(n)) } }
        if (sheet == null) vm.problem?.let { p -> item { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(p)) } }
        item { StatusPanel(vm, s, v, online) { open(VariantSheet.Delete) } }
        item { StatStrip(playbookStats(v.stats)) }
        val rows = variantRuleRows(s.rules, v.ruleChanges)
        item { VariantRulesPanel(rows, skip = false, online) { open(VariantSheet.Rule(it, false)) } }
        item { VariantRulesPanel(rows, skip = true, online) { open(VariantSheet.Rule(it, true)) } }
        item {
            Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), spacing = 0.dp) {
                PanelHead(stringResource(R.string.limits_title), modifier = Modifier.padding(vertical = 10.dp))
                LimitField.entries.forEach { field ->
                    val own = Limits.override(v.overrides, field)
                    LimitRow(
                        field, limitText(field, Limits.of(v.limits, field), currency), { open(VariantSheet.Limit(field)) }, enabled = online,
                        sub = if (own == null) stringResource(R.string.limit_same_as_setup) else null,
                    )
                }
            }
        }
    }
    if (s == null || v == null) return
    val close = { sheet = null }
    when (val current = sheet) {
        VariantSheet.Edit -> EditVariantSheet(vm, v, onDismiss = close)
        VariantSheet.Delete -> DeleteSheet(stringResource(R.string.setup_delete_title, "${v.key} · ${v.name}"), vm.problem, vm.busy, onDelete = { vm.deleteVariant(v, close) }, onDismiss = close)
        is VariantSheet.Rule -> VariantRuleSheet(vm, s, v, current.row, current.skip, onDismiss = close)
        is VariantSheet.Limit -> EditLimitSheet(vm, s, v, current.field, currency, onDismiss = close)
        null -> Unit
    }
}

/** Status pill, the testing goal ("6 of 20 trades" and its bar), and what can be done from here. */
@Composable
private fun StatusPanel(vm: SetupViewModel, s: SetupDto, v: VariantDto, online: Boolean, onDelete: () -> Unit) {
    val can = online && !vm.busy && !s.archived
    Panel(spacing = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusPill(v, Modifier.testTag("variant-status"))
            if (v.status == VariantDto.Status.testing) {
                Text(stringResource(R.string.variant_progress, v.stats.trades.toInt(), v.decideAfterTrades.toInt()), style = text(13, color = JbColors.sub))
            }
        }
        if (v.status == VariantDto.Status.testing) {
            Box(Modifier.fillMaxWidth().height(6.dp).background(JbColors.tint2, RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth(testingProgress(v)).height(6.dp).background(JbColors.black, RoundedCornerShape(3.dp)))
            }
        }
        if (v.status != VariantDto.Status.main) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (v.status == VariantDto.Status.testing) {
                    SmallButton(stringResource(R.string.variant_promote), { vm.promote(v) }, enabled = can, filled = true, modifier = Modifier.testTag("variant-promote"))
                    SmallButton(stringResource(R.string.variant_retire), { vm.setRetired(v, true) }, enabled = can, modifier = Modifier.testTag("variant-retire"))
                } else {
                    SmallButton(stringResource(R.string.variant_unretire), { vm.setRetired(v, false) }, enabled = can, modifier = Modifier.testTag("variant-unretire"))
                }
                SmallButton(stringResource(R.string.delete), onDelete, enabled = can, icon = JbIcons.trash2, modifier = Modifier.testTag("variant-delete"))
            }
        }
    }
}

/** The variant's entry rules or skip rules, each marked when it differs from Base; "Add rule" adds one only it has. */
@Composable
private fun VariantRulesPanel(rows: List<VariantRuleRow>, skip: Boolean, online: Boolean, onRow: (VariantRuleRow?) -> Unit) {
    val mine = rows.filter { it.skip == skip }
    Panel(spacing = 10.dp) {
        PanelHead(stringResource(if (skip) R.string.rules_skip else R.string.rules_entry))
        var n = 0
        mine.forEach { r ->
            val removed = r.state == RuleState.Removed
            if (!removed) n++
            RuleLine(
                skip = skip,
                number = if (skip || removed) null else n,
                text = r.text,
                onClick = if (online) ({ onRow(r) }) else null,
                was = r.was,
                pill = when (r.state) {
                    RuleState.Changed -> stringResource(R.string.rule_changed)
                    RuleState.Added -> stringResource(R.string.rule_added)
                    RuleState.Removed -> stringResource(R.string.rule_removed)
                    RuleState.Base -> null
                },
                removed = removed,
            )
        }
        if (mine.isEmpty()) Text(stringResource(R.string.rules_none), style = text(13, color = JbColors.dim))
        AddRow(stringResource(R.string.rule_add), { onRow(null) }, enabled = online, tag = if (skip) "vrule-add-skip" else "vrule-add-entry")
    }
}

/**
 * One of the variant's rules. A Base rule can be reworded for this variant, left out, or put back as Base;
 * a rule the variant added can be reworded or removed; a new one is added after the others.
 */
@Composable
private fun VariantRuleSheet(vm: SetupViewModel, s: SetupDto, v: VariantDto, row: VariantRuleRow?, skip: Boolean, onDismiss: () -> Unit) {
    var input by remember { mutableStateOf(row?.text ?: "") }
    val drafts = RuleChanges.drafts(v.ruleChanges)
    val base = row?.setupRuleId?.let { id -> s.rules.firstOrNull { it.id == id } }
    val save = { next: List<ChangeDraft> -> vm.setChanges(v, next, onDismiss) }
    JbSheet(stringResource(if (skip) R.string.rules_skip else R.string.rules_entry), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        if (row?.state == RuleState.Removed) {
            GreyBox { Text(row.text, style = text(14, color = JbColors.sub)) }
        } else {
            InputField(input, { input = it }, singleLine = false, size = 15, tag = "vrule-text")
            if (row?.was != null) Text(row.was, style = text(12, color = JbColors.dim))
        }
        when {
            row == null -> PrimaryButton(
                stringResource(R.string.rule_add), onClick = { save(RuleChanges.add(drafts, s.rules, skip, input)) },
                enabled = input.isNotBlank(), busy = vm.busy, modifier = Modifier.testTag("vrule-save"),
            )
            row.state == RuleState.Added -> {
                PrimaryButton(
                    stringResource(R.string.save), onClick = { save(RuleChanges.editAdded(drafts, row.changeId!!, input)) },
                    enabled = input.isNotBlank() && input.trim() != row.text, busy = vm.busy, modifier = Modifier.testTag("vrule-save"),
                )
                SecondaryButton(stringResource(R.string.remove), onClick = { save(RuleChanges.dropAdded(drafts, row.changeId!!)) }, enabled = !vm.busy)
            }
            base != null -> {
                if (row.state != RuleState.Removed) {
                    PrimaryButton(
                        stringResource(R.string.save), onClick = { save(RuleChanges.replace(drafts, base, input)) },
                        enabled = input.isNotBlank() && input.trim() != row.text, busy = vm.busy, modifier = Modifier.testTag("vrule-save"),
                    )
                    SecondaryButton(stringResource(R.string.rule_leave_out), onClick = { save(RuleChanges.remove(drafts, base)) }, enabled = !vm.busy, modifier = Modifier.testTag("vrule-leave-out"))
                }
                if (row.state != RuleState.Base) {
                    SecondaryButton(stringResource(R.string.rule_use_base), onClick = { save(RuleChanges.undo(drafts, base.id)) }, enabled = !vm.busy, modifier = Modifier.testTag("vrule-use-base"))
                }
            }
        }
    }
}

/** The variant's name and its sample-size goal. */
@Composable
private fun EditVariantSheet(vm: SetupViewModel, v: VariantDto, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(v.name) }
    var decide by remember { mutableStateOf(v.decideAfterTrades.toString()) }
    val count = decide.trim().toLongOrNull()?.takeIf { it in 1..1000 }
    JbSheet(stringResource(R.string.variant_edit), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        InputField(name, { name = it }, label = stringResource(R.string.setup_name), tag = "variant-name")
        InputField(decide, { decide = it.filter(Char::isDigit) }, label = stringResource(R.string.variant_decide_after), suffix = stringResource(R.string.variant_trades_unit), number = true, tag = "variant-decide")
        PrimaryButton(
            stringResource(R.string.save), onClick = { vm.editVariant(v, name, count!!, onDismiss) },
            enabled = name.isNotBlank() && count != null && (name.trim() != v.name || count != v.decideAfterTrades), busy = vm.busy,
        )
    }
}
