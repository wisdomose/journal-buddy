package com.wisdomose.journalbuddy.ui.playbook

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.RuleDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.compare.ComparePick
import com.wisdomose.journalbuddy.ui.compare.picksForSetup
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.Chip
import com.wisdomose.journalbuddy.ui.components.DangerButton
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.RoundIconButton
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.StatStrip
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.log.decimalOrNull
import com.wisdomose.journalbuddy.ui.theme.JbColors

/** `Mobile — Playbook`: the setups with their results and testing variants; archived ones below. */
@Composable
fun PlaybookScreen(onBack: () -> Unit, onSetup: (String) -> Unit, onCompare: () -> Unit) {
    val vm = containerViewModel { PlaybookViewModel(it) }
    val setups by vm.setups.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    AppScreen(
        header = {
            BackHeader(stringResource(R.string.more_playbook), onBack, action = {
                Box(Modifier.testTag("playbook-new")) {
                    RoundIconButton(JbIcons.plus, stringResource(R.string.playbook_new_setup), { vm.problem = null; creating = true }, size = 36.dp, enabled = online)
                }
            })
        },
        onRefresh = vm::refresh,
    ) {
        if (!online) item { OfflineNote(readOnly = true) }
        val all = setups
        when {
            all == null -> item { LoadingNote() }
            all.isEmpty() -> item { EmptyNote(stringResource(R.string.setup_none_yet)) }
            else -> {
                val active = all.filter { !it.archived }
                val archived = all.filter { it.archived }
                item {
                    val variants = active.sumOf { liveVariants(it).size }
                    Text(
                        stringResource(R.string.dot_join, pluralStringResource(R.plurals.setups_count, active.size, active.size), pluralStringResource(R.plurals.variants_count, variants, variants)),
                        style = text(13, color = JbColors.sub),
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
                active.forEach { s -> item(key = s.id) { SetupCard(s) { onSetup(s.id) } } }
                if (active.isNotEmpty()) item { CompareButton(onCompare) }
                if (archived.isNotEmpty()) {
                    item { SectionLabel(stringResource(R.string.playbook_archived)) }
                    archived.forEach { s -> item(key = s.id) { SetupCard(s) { onSetup(s.id) } } }
                }
            }
        }
    }
    if (creating) NewSetupSheet(vm, onDone = { creating = false; onSetup(it) }, onDismiss = { creating = false })
}

/** `Compare button`: full width, radius 12, columns icon 16, "Compare setups" 14/500. */
@Composable
private fun CompareButton(onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().background(JbColors.app, shape).border(1.dp, JbColors.border, shape).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp).testTag("playbook-compare"),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(JbIcons.columns3, JbColors.text, 16.dp)
        Text(stringResource(R.string.compare_setups), style = text(14, FontWeight.Medium))
    }
}

/** `Setup London breakout`: icon 38, name 15/500, "+0.8R avg · 24 trades", "3 variants · B testing 6/20". */
@Composable
private fun SetupCard(s: SetupDto, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val avg = Format.dec(s.stats.avgR)
    val trades = pluralStringResource(R.plurals.trades_count, s.stats.trades.toInt(), s.stats.trades.toInt())
    val live = liveVariants(s)
    val testing = live.filter { it.status == VariantDto.Status.testing }.map { stringResource(R.string.playbook_testing, it.key, it.stats.trades.toInt(), it.decideAfterTrades.toInt()) }
    Row(
        Modifier.fillMaxWidth().background(JbColors.app, shape).border(1.dp, JbColors.border, shape).clickable(role = Role.Button, onClick = onClick).padding(14.dp).testTag("setup-${s.name}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).background(JbColors.tint, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { LucideIcon(JbIcons.bookOpen, JbColors.text, 18.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(s.name, style = text(15, FontWeight.Medium))
            Text(
                if (avg != null) stringResource(R.string.dot_join, stringResource(R.string.playbook_avg, Format.r(avg)), trades) else trades,
                style = text(13, color = if (avg != null && avg.signum() < 0) JbColors.loss else JbColors.sub),
            )
            Text((listOf(pluralStringResource(R.plurals.variants_count, live.size, live.size)) + testing).joinToString(" · "), style = text(12, color = JbColors.dim))
        }
        LucideIcon(JbIcons.chevronRight, JbColors.dim, 18.dp)
    }
}

/** A new setup: name and risk per trade; rules, variants and the other limits are added on its screen. */
@Composable
private fun NewSetupSheet(vm: PlaybookViewModel, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(RiskKind.Pct) }
    var risk by remember { mutableStateOf("") }
    val value = risk.decimalOrNull()
    JbSheet(stringResource(R.string.playbook_new_setup), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        InputField(name, { name = it }, label = stringResource(R.string.setup_name), placeholder = stringResource(R.string.setup_name_placeholder), tag = "setup-name")
        Text(stringResource(R.string.limit_risk), style = text(12, FontWeight.Medium, JbColors.sub))
        Segmented(listOf(RiskKind.Pct to stringResource(R.string.risk_kind_pct), RiskKind.Amount to stringResource(R.string.risk_kind_amount)), kind, { kind = it })
        InputField(risk, { risk = it }, number = true, suffix = if (kind == RiskKind.Pct) "%" else null, placeholder = if (kind == RiskKind.Pct) "0.5" else "150", tag = "setup-risk")
        PrimaryButton(
            stringResource(R.string.setup_create),
            onClick = { vm.create(name, kind, value!!.stripTrailingZeros().toPlainString(), onDone) },
            enabled = name.isNotBlank() && Limits.valid(LimitField.Risk, value), busy = vm.busy, modifier = Modifier.testTag("setup-create"),
        )
    }
}

/** What a setup screen sheet is open for. */
private sealed interface SetupSheet {
    data object Edit : SetupSheet
    data object Delete : SetupSheet
    data object NewVariant : SetupSheet
    data class Rule(val rule: RuleDto?, val skip: Boolean) : SetupSheet
    data class Limit(val field: LimitField, val variantId: String?) : SetupSheet
}

/**
 * `Mobile — Setup: London breakout`: results, variants (each with its results, the per-variant table), risk
 * limits with the variants' own values under them, and the Base rules. Compare opens with the setup's variants.
 */
@Composable
fun SetupScreen(id: String, onBack: () -> Unit, onVariant: (String) -> Unit, onCompare: (String) -> Unit) {
    val vm = containerViewModel(key = "setup-$id") { SetupViewModel(it, id) }
    val found by vm.setup.collectAsStateWithLifecycle()
    val currency by vm.currency.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<SetupSheet?>(null) }
    var left by remember { mutableStateOf(false) }
    // Deleted (here or on another device): nothing left to show.
    LaunchedEffect(found) { if (found != null && found?.setup == null && !left) { left = true; onBack() } }
    val s = found?.setup
    val open: (SetupSheet) -> Unit = { vm.problem = null; sheet = it }
    val edit: (@Composable () -> Unit)? = if (s == null) null else {
        { RoundIconButton(JbIcons.pencil, stringResource(R.string.setup_edit), { open(SetupSheet.Edit) }, size = 36.dp, enabled = online) }
    }
    AppScreen(
        header = { BackHeader(s?.name ?: "", onBack, action = edit) },
        onRefresh = vm::refresh,
    ) {
        if (s == null) { item { LoadingNote() }; return@AppScreen }
        if (!online) item { OfflineNote(readOnly = true) }
        vm.notice?.let { n -> item { Banner(BannerKind.Info, JbIcons.circleCheck, stringResource(n)) } }
        if (sheet == null) vm.problem?.let { p -> item { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(p)) } }
        if (s.archived) {
            item {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.playbook_archived), style = text(14, FontWeight.Medium), modifier = Modifier.weight(1f))
                        SmallButton(stringResource(R.string.setup_restore), { vm.restore(s) }, enabled = online && !vm.busy, modifier = Modifier.testTag("setup-restore"))
                    }
                }
            }
        }
        item { StatStrip(playbookStats(s.stats)) }
        item { VariantsPanel(s, online, onVariant = onVariant, onNew = { open(SetupSheet.NewVariant) }, onCompare = { onCompare(ComparePick.encode(picksForSetup(s))) }) }
        item { LimitsPanel(s, currency, online) { field, variantId -> open(SetupSheet.Limit(field, variantId)) } }
        item { BaseRulesPanel(s, skip = false, online) { open(SetupSheet.Rule(it, false)) } }
        item { BaseRulesPanel(s, skip = true, online) { open(SetupSheet.Rule(it, true)) } }
    }
    if (s == null) return
    val close = { sheet = null }
    when (val current = sheet) {
        SetupSheet.Edit -> EditSetupSheet(vm, s, onDelete = { open(SetupSheet.Delete) }, onDismiss = close)
        SetupSheet.Delete -> DeleteSheet(stringResource(R.string.setup_delete_title, s.name), vm.problem, vm.busy, onDelete = { vm.delete(s, close) }, onDismiss = close)
        SetupSheet.NewVariant -> NewVariantSheet(vm, s, onDone = { close(); onVariant(it) }, onDismiss = close)
        is SetupSheet.Rule -> RuleSheet(vm, s, current.rule, current.skip, onDismiss = close)
        is SetupSheet.Limit -> EditLimitSheet(vm, s, current.variantId?.let { v -> s.variants.firstOrNull { it.id == v } }, current.field, currency, onDismiss = close)
        null -> Unit
    }
}

/** `Variants`: each variant's key, name, results and status; "New variant". */
@Composable
private fun VariantsPanel(s: SetupDto, online: Boolean, onVariant: (String) -> Unit, onNew: () -> Unit, onCompare: () -> Unit) {
    Panel(spacing = 10.dp) {
        PanelHead(stringResource(R.string.variants_title))
        s.variants.sortedWith(compareBy<VariantDto> { it.status == VariantDto.Status.retired }.thenBy { it.key }).forEach { v ->
            Column {
                Divider()
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onVariant(v.id) }.padding(top = 10.dp).testTag("variant-${v.key}"),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KeyBox(v.key, v.status == VariantDto.Status.main)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(v.name, style = text(14, FontWeight.Medium, if (v.status == VariantDto.Status.retired) JbColors.dim else JbColors.text))
                        Text(variantResults(v), style = text(12, color = JbColors.sub))
                    }
                    StatusPill(v, Modifier.testTag("variant-status-${v.key}"))
                }
            }
        }
        // `Variant actions`: Compare and New variant side by side.
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelButton(JbIcons.columns3, stringResource(R.string.compare_title), onCompare, enabled = true, tag = "setup-compare", modifier = Modifier.weight(1f))
            PanelButton(JbIcons.gitBranchPlus, stringResource(R.string.variant_new), onNew, enabled = online && !s.archived, tag = "variant-new", modifier = Modifier.weight(1f))
        }
    }
}

/** "15 trades · +0.7R" (average R). */
@Composable
fun variantResults(v: VariantDto): String {
    val trades = pluralStringResource(R.plurals.trades_count, v.stats.trades.toInt(), v.stats.trades.toInt())
    return if (v.stats.avgR != null) stringResource(R.string.dot_join, trades, Format.r(v.stats.avgR)) else trades
}

/** `Risk limits`: the setup's four, each with the variants that set their own under it. */
@Composable
private fun LimitsPanel(s: SetupDto, currency: String?, online: Boolean, onEdit: (LimitField, String?) -> Unit) {
    Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), spacing = 0.dp) {
        PanelHead(stringResource(R.string.limits_title), modifier = Modifier.padding(vertical = 10.dp))
        LimitField.entries.forEach { field ->
            LimitRow(field, limitText(field, Limits.of(s.limits, field), currency), { onEdit(field, null) }, enabled = online)
            Limits.overridesOf(s, field).forEach { (v, value) ->
                OverrideRow(v, field, limitText(field, value, currency), { onEdit(field, v.id) }, enabled = online)
            }
        }
    }
}

/** `Entry rules` (numbered, "Base") or `Skip it when` (ban marks), with "Add rule". */
@Composable
private fun BaseRulesPanel(s: SetupDto, skip: Boolean, online: Boolean, onRule: (RuleDto?) -> Unit) {
    val rules = s.rules.filter { (it.kind == RuleDto.Kind.skip) == skip }.sortedBy { it.position }
    Panel(spacing = 10.dp) {
        PanelHead(stringResource(if (skip) R.string.rules_skip else R.string.rules_entry), if (skip) null else stringResource(R.string.rules_base))
        rules.forEachIndexed { i, r -> RuleLine(skip, if (skip) null else i + 1, r.text, onClick = if (online) ({ onRule(r) }) else null) }
        if (rules.isEmpty()) Text(stringResource(R.string.rules_none), style = text(13, color = JbColors.dim))
        AddRow(stringResource(R.string.rule_add), { onRule(null) }, enabled = online, tag = if (skip) "rule-add-skip" else "rule-add-entry")
    }
}

/** A Base rule: its wording, its place among rules of its kind, or removed (archived when trades used it). */
@Composable
private fun RuleSheet(vm: SetupViewModel, s: SetupDto, rule: RuleDto?, skip: Boolean, onDismiss: () -> Unit) {
    var input by remember { mutableStateOf(rule?.text ?: "") }
    // The rule as it is now, after a move.
    val now = rule?.let { r -> s.rules.firstOrNull { it.id == r.id } }
    JbSheet(stringResource(if (skip) R.string.rules_skip else R.string.rules_entry), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        InputField(input, { input = it }, singleLine = false, size = 15, tag = "rule-text")
        if (now != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton(stringResource(R.string.rule_move_up), { vm.move(s, now, up = true) }, enabled = !vm.busy && moveRule(s.rules, now.id, true) != null, icon = JbIcons.arrowUp, modifier = Modifier.weight(1f).testTag("rule-up"))
                SmallButton(stringResource(R.string.rule_move_down), { vm.move(s, now, up = false) }, enabled = !vm.busy && moveRule(s.rules, now.id, false) != null, icon = JbIcons.arrowDown, modifier = Modifier.weight(1f).testTag("rule-down"))
            }
        }
        PrimaryButton(
            stringResource(if (now == null) R.string.rule_add else R.string.save),
            onClick = { if (now == null) vm.addRule(skip, input, onDismiss) else vm.editRule(now, input, onDismiss) },
            enabled = input.isNotBlank() && input.trim() != now?.text, busy = vm.busy, modifier = Modifier.testTag("rule-save"),
        )
        if (now != null) SecondaryButton(stringResource(R.string.remove), onClick = { vm.removeRule(now, onDismiss) }, enabled = !vm.busy, modifier = Modifier.testTag("rule-remove"))
    }
}

/** The setup's name, and deleting it. */
@Composable
private fun EditSetupSheet(vm: SetupViewModel, s: SetupDto, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(s.name) }
    JbSheet(stringResource(R.string.setup_edit), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        InputField(name, { name = it }, label = stringResource(R.string.setup_name), tag = "setup-name")
        PrimaryButton(stringResource(R.string.save), onClick = { vm.rename(s, name, onDismiss) }, enabled = name.isNotBlank() && name.trim() != s.name, busy = vm.busy)
        SecondaryButton(stringResource(R.string.setup_delete), onClick = onDelete, modifier = Modifier.testTag("setup-delete"))
    }
}

/** "Delete London breakout?": red Delete, Keep it. */
@Composable
fun DeleteSheet(title: String, problem: Int?, busy: Boolean, onDelete: () -> Unit, onDismiss: () -> Unit) {
    JbSheet(title, onDismiss) {
        problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        Box(Modifier.testTag("delete-confirm")) { DangerButton(stringResource(R.string.delete), onClick = onDelete, busy = busy) }
        SecondaryButton(stringResource(R.string.keep_it), onClick = onDismiss)
    }
}

/**
 * A new testing variant (from the `Dialog — New variant` parts; dialogs aren't built on the phone): its name,
 * the variant it starts from and the trades to decide after. Its rule changes and limits are set on its screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewVariantSheet(vm: SetupViewModel, s: SetupDto, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    val live = liveVariants(s)
    val main = live.firstOrNull { it.status == VariantDto.Status.main } ?: live.firstOrNull() ?: return
    var name by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf(main.id) }
    var decide by remember { mutableStateOf(main.decideAfterTrades.toString()) }
    val count = decide.trim().toLongOrNull()?.takeIf { it in 1..1000 }
    JbSheet(stringResource(R.string.variant_new), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        InputField(name, { name = it }, label = stringResource(R.string.setup_name), placeholder = stringResource(R.string.variant_name_placeholder), tag = "variant-name")
        if (live.size > 1) {
            Text(stringResource(R.string.variant_start_from), style = text(12, FontWeight.Medium, JbColors.sub))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                live.forEach { v -> Chip("${v.key} · ${v.name}", parent == v.id, { parent = v.id }, check = false, small = true) }
            }
        }
        InputField(decide, { decide = it.filter(Char::isDigit) }, label = stringResource(R.string.variant_decide_after), suffix = stringResource(R.string.variant_trades_unit), number = true, tag = "variant-decide")
        PrimaryButton(
            stringResource(R.string.variant_create), onClick = { vm.createVariant(name, parent, count!!, onDone) },
            enabled = name.isNotBlank() && count != null, busy = vm.busy, modifier = Modifier.testTag("variant-create"),
        )
    }
}
