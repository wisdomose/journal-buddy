package com.wisdomose.journalbuddy.ui.log

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.LimitsDto
import com.wisdomose.journalbuddy.calc.Preview
import com.wisdomose.journalbuddy.calc.Sessions
import com.wisdomose.journalbuddy.calc.TradeMath
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.appContainer
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.Chip
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.PickerField
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.AccountPill
import com.wisdomose.journalbuddy.ui.main.AccountSheet
import com.wisdomose.journalbuddy.ui.main.LogTradeRequest
import com.wisdomose.journalbuddy.ui.main.sessionLabel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private enum class Section { Rules, Shots, Mood, Fees }

/** The pickers that open over the sheet. */
private enum class Picker { Account, Pair, Setup, Risk }

/**
 * `Mobile — Log trade` and its No-setup states: a bottom sheet as tall as its content, up to the
 * screen; past that the form scrolls between the fixed title and Save. First level: pair, direction,
 * prices, the setup card with the risk line. Second level: the collapsed rows, each opening in place.
 * Which rows and pickers are open is kept through rotation, like the form itself (see `SheetForms`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogTradeSheet(request: LogTradeRequest, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val vm = containerViewModel { LogTradeViewModel(it, request) }
    val online by vm.online.collectAsStateWithLifecycle()

    var picker by rememberSaveable { mutableStateOf<Picker?>(null) }
    var open by rememberSaveable { mutableStateOf<Section?>(null) }
    var taggingId by rememberSaveable { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = { vm.discard(); onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        containerColor = JbColors.app,
        dragHandle = { Box(Modifier.padding(top = 8.dp, bottom = 4.dp).size(36.dp, 5.dp).background(JbColors.tint2, RoundedCornerShape(3.dp))) },
        modifier = Modifier.testTag("log-trade-sheet"),
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (vm.editing) R.string.log_edit_title else R.string.log_title), style = text(19, FontWeight.Medium), modifier = Modifier.weight(1f))
                vm.account()?.let { AccountPill(it.name, onClick = { picker = Picker.Account }, size = 12) }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!vm.ready) return@Column
                if (vm.accounts.isEmpty()) {
                    Banner(BannerKind.Info, JbIcons.wallet, stringResource(R.string.log_no_account_title), stringResource(R.string.log_no_account_sub))
                    return@Column
                }
                vm.error?.let { ErrorBanner(it) }
                PickerField(vm.instrument()?.symbol ?: stringResource(R.string.log_pick_pair), { picker = Picker.Pair }, Modifier.testTag("log-pair"), label = stringResource(R.string.log_pair), placeholder = vm.instrument() == null)
                DirectionToggle(vm.direction) { vm.direction = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InputField(vm.entry, { vm.entry = it }, Modifier.weight(1f), label = stringResource(R.string.log_entry), number = true, tag = "log-entry")
                    InputField(vm.stop, { vm.stop = it }, Modifier.weight(1f), label = stringResource(R.string.log_stop), number = true, tag = "log-stop")
                    InputField(vm.target, { vm.target = it }, Modifier.weight(1f), label = stringResource(R.string.log_target), number = true, tag = "log-target")
                }
                SetupCard(vm, onChange = { picker = Picker.Setup }, onAdjust = { picker = Picker.Risk })
                Column {
                    Text(stringResource(R.string.log_details), style = text(12, FontWeight.Medium, JbColors.sub))
                    if (vm.setup() != null) {
                        val rules = vm.variant()?.effectiveRules.orEmpty()
                        DetailRow(JbIcons.listChecks, stringResource(R.string.log_rules), pluralStringResource(R.plurals.rules_count, rules.size, rules.size), open == Section.Rules) { open = if (open == Section.Rules) null else Section.Rules }
                        AnimatedVisibility(open == Section.Rules) { RulesChecklist(vm) }
                    }
                    DetailRow(JbIcons.images, stringResource(R.string.log_shots_notes), if (vm.shots.isEmpty()) stringResource(R.string.log_add_charts) else pluralStringResource(R.plurals.shots_count, vm.shots.size, vm.shots.size), open == Section.Shots) {
                        open = if (open == Section.Shots) null else Section.Shots
                    }
                    AnimatedVisibility(open == Section.Shots) { ShotsAndNotes(vm, onTag = { taggingId = it.id }) }
                    DetailRow(JbIcons.smile, stringResource(R.string.log_state_of_mind), vm.tagIds.size.takeIf { it > 0 }?.toString(), open == Section.Mood) { open = if (open == Section.Mood) null else Section.Mood }
                    AnimatedVisibility(open == Section.Mood) { StateOfMind(vm) }
                    DetailRow(JbIcons.receipt, stringResource(R.string.log_fees_time), stringResource(R.string.log_auto), open == Section.Fees) { open = if (open == Section.Fees) null else Section.Fees }
                    AnimatedVisibility(open == Section.Fees) { FeesTime(vm) }
                }
            }
            Column(Modifier.fillMaxWidth().background(JbColors.app)) {
                Divider()
                Box(Modifier.navigationBarsPadding().padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 18.dp)) {
                    PrimaryButton(
                        stringResource(if (vm.editing) R.string.log_save_changes else R.string.log_save),
                        onClick = { vm.save(onSaved) },
                        enabled = vm.canSave,
                        busy = vm.saving,
                        muted = true,
                        textSize = 16,
                        modifier = Modifier.testTag("log-save"),
                    )
                }
            }
        }
    }

    when (picker) {
        Picker.Account -> AccountSheet(vm.accounts, vm.accountId, onSelect = { vm.accountId = it; picker = null }, onDismiss = { picker = null })
        Picker.Pair -> PickPairSheet(vm.instruments, vm.recentSymbols, vm.instrumentId, onPick = { vm.instrumentId = it; picker = null }, onDismiss = { picker = null })
        Picker.Setup -> SetupSheet(vm.setups, vm.setupId, vm.variant()?.id, onPick = { s, v -> vm.chooseSetup(s, v); picker = null }, onDismiss = { picker = null })
        Picker.Risk -> ChangeRiskSheet(vm, onDismiss = { picker = null })
        null -> Unit
    }
    vm.shots.firstOrNull { it.id == taggingId }?.let { shot ->
        ScreenshotTagSheet(
            shot,
            onSave = if (vm.canEditShot(shot, online)) ({ vm.label(shot, it); taggingId = null }) else null,
            onMove = if (vm.canReorderShots(online)) ({ vm.move(shot, it) }) else null,
            onDismiss = { taggingId = null },
        )
    }
}

@Composable
private fun ErrorBanner(error: LogError) {
    if (error == LogError.LoadFailed) {
        Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(R.string.log_load_failed))
        return
    }
    val (title, body) = when (error) {
        LogError.LoadFailed -> return
        LogError.ReadOnlyOffline -> R.string.log_save_failed to R.string.log_read_only_offline
        LogError.NoAccount -> R.string.log_save_failed to R.string.log_no_account_title
        LogError.NoInstrument -> R.string.log_save_failed to R.string.log_pick_pair
        LogError.Offline -> R.string.log_save_failed to R.string.offline_title
        LogError.ChangedElsewhere -> R.string.log_save_failed to R.string.trade_changed_elsewhere
        LogError.SaveFailed -> R.string.log_save_failed to R.string.try_again
        LogError.ShotsFailed -> R.string.log_shots_failed to R.string.try_again
    }
    Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(title), stringResource(body))
}

/** The frames' Long / Short switch: tint track, the chosen side black. */
@Composable
private fun DirectionToggle(selected: TradeMath.Direction, onSelect: (TradeMath.Direction) -> Unit) {
    val track = RoundedCornerShape(10.dp)
    val segment = RoundedCornerShape(8.dp)
    Row(
        Modifier.fillMaxWidth().background(JbColors.tint, track).border(1.dp, JbColors.border, track).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        listOf(TradeMath.Direction.LONG to R.string.direction_long, TradeMath.Direction.SHORT to R.string.direction_short).forEach { (direction, label) ->
            val on = direction == selected
            Box(
                Modifier.weight(1f).background(if (on) JbColors.black else Color.Transparent, segment)
                    .clickable(role = Role.RadioButton) { onSelect(direction) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(label), style = text(15, FontWeight.Medium, if (on) JbColors.onBlack else JbColors.sub)) }
        }
    }
}

/** "$150 (0.39%) → 0.93 lots" on the setup card; "$192 at risk → 1.20 lots · 2.6R planned" without a setup. */
@Composable
private fun riskMain(vm: LogTradeViewModel, line: Preview.Line): String {
    val currency = vm.account()?.accountCurrency.orEmpty()
    return stringResource(R.string.risk_line, Format.moneyShort(line.riskAmount, currency), Format.pct(line.riskPct), Format.lots(line.size))
}

@Composable
private fun plannedR(line: Preview.Line): String? = line.plannedR?.let { stringResource(R.string.risk_planned_r, Format.r(it, signed = false)) }

@Composable
private fun SetupCard(vm: LogTradeViewModel, onChange: () -> Unit, onAdjust: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val setup = vm.setup()
    Column(Modifier.fillMaxWidth().clip(shape).background(JbColors.app).border(1.dp, JbColors.border, shape)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.log_setup), style = text(12, color = JbColors.dim))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(setup?.name ?: stringResource(R.string.no_setup), style = text(16, FontWeight.Medium))
                    val v = vm.variant()
                    if (setup != null && v != null && setup.variants.size > 1) VariantPill(v.key, v.name)
                }
            }
            SmallButton(stringResource(R.string.change), onChange, modifier = Modifier.testTag("log-change-setup"))
        }
        Divider()
        Column(
            Modifier.fillMaxWidth().background(JbColors.rail).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (setup == null) NoSetupRisk(vm) else SetupRisk(vm, onAdjust)
        }
    }
}

@Composable
private fun VariantPill(key: String, name: String) {
    Row(
        Modifier.background(JbColors.rail, RoundedCornerShape(99.dp)).border(1.dp, JbColors.border, RoundedCornerShape(99.dp)).padding(start = 4.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp).background(JbColors.app, RoundedCornerShape(5.dp)).border(1.dp, JbColors.border, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
            Text(key, style = text(10, FontWeight.Medium))
        }
        Text(name, style = text(12))
    }
}

/** With a setup: the risk line, then planned R, the setup's limit and whether this is within it. */
@Composable
private fun SetupRisk(vm: LogTradeViewModel, onAdjust: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        LucideIcon(JbIcons.calculator, JbColors.sub, 18.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val line = vm.line
            if (line == null) {
                Text(stringResource(if (vm.rateMissing) R.string.log_no_rate else R.string.log_risk_needs_prices), style = text(13, color = JbColors.dim), modifier = Modifier.testTag("risk-line"))
            } else {
                Text(riskMain(vm, line), style = text(15, FontWeight.Medium), modifier = Modifier.testTag("risk-line"))
                val over = vm.overLimit()
                val currency = vm.account()?.accountCurrency.orEmpty()
                val limit = limitLabel(vm)
                val verdict = if (over != null) stringResource(R.string.log_over_limit, Format.moneyShort(over, currency)) else stringResource(R.string.log_within_limits)
                Text(
                    // Over the limit, the verdict names it already.
                    listOfNotNull(plannedR(line), limit.takeIf { over == null }, verdict).joinToString(" · "),
                    style = text(12, color = if (over != null) JbColors.loss else JbColors.dim),
                )
            }
        }
        Text(stringResource(R.string.log_adjust), style = text(13, color = JbColors.sub), modifier = Modifier.clickable(role = Role.Button, onClick = onAdjust).testTag("log-adjust"))
    }
}

/** The setup's limit in a few words: "B's fixed $150", "A's 0.5%". */
@Composable
private fun limitLabel(vm: LogTradeViewModel): String? {
    val l = vm.limits() ?: return null
    val key = vm.variant()?.key ?: vm.setup()?.name ?: return null
    val value = l.riskValue.decimalOrNull() ?: return null
    return if (l.riskMode == LimitsDto.RiskMode.amount) stringResource(R.string.log_limit_fixed, key, Format.moneyShort(value, vm.account()?.accountCurrency.orEmpty()))
    else stringResource(R.string.log_limit_pct, key, Format.pct(value))
}

/** No setup: "Risk for this trade", % or $, required before saving. */
@Composable
private fun NoSetupRisk(vm: LogTradeViewModel) {
    val acc = vm.account()
    Text(stringResource(R.string.log_risk_for_trade), style = text(13, FontWeight.Medium, JbColors.sub))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val mode = if (vm.sizing == Preview.Sizing.Lots) Preview.Sizing.Pct else vm.sizing
        Segmented(listOf(Preview.Sizing.Pct to "%", Preview.Sizing.Amount to "$"), mode, { vm.useSize(it, vm.sizeValue) }, fill = false, segmentWidth = 40.dp, size = 14, segmentPadding = 9.dp)
        InputField(
            vm.sizeValue, { vm.useSize(mode, it) }, Modifier.weight(1f),
            placeholder = stringResource(R.string.log_risk_placeholder),
            suffix = acc?.let { if (mode == Preview.Sizing.Pct) stringResource(R.string.log_pct_of, Format.money(it.equity, it.accountCurrency, 0)) else it.accountCurrency },
            number = true,
            horizontalPadding = 14.dp,
            tag = "log-risk",
        )
    }
    val line = vm.line
    if (line != null) {
        val main = stringResource(R.string.risk_result, Format.moneyShort(line.riskAmount, acc?.accountCurrency.orEmpty()), Format.lots(line.size))
        Text(listOfNotNull(main, plannedR(line)).joinToString(" · "), style = text(13, FontWeight.Medium), modifier = Modifier.testTag("risk-line"))
    } else {
        Text(stringResource(if (vm.rateMissing) R.string.log_no_rate else R.string.log_risk_needed), style = text(13, color = JbColors.dim))
    }
}

@Composable
private fun DetailRow(icon: Int, title: String, value: String?, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 2.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(icon, JbColors.sub, 17.dp)
        Text(title, style = text(15), modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = text(13, color = JbColors.dim))
        LucideIcon(if (open) JbIcons.chevronDown else JbIcons.chevronRight, JbColors.dim, 15.dp)
    }
    Divider()
}

@Composable
private fun RulesChecklist(vm: LogTradeViewModel) {
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        vm.variant()?.effectiveRules.orEmpty().sortedBy { it.position }.forEach { rule ->
            val key = LogTradeViewModel.ruleKey(rule.setupRuleId, rule.variantRuleChangeId)
            val on = key in vm.followed
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { if (on) vm.followed.remove(key) else vm.followed.add(key) },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val shape = RoundedCornerShape(4.dp)
                Box(Modifier.size(16.dp).background(if (on) JbColors.black else JbColors.app, shape).border(1.dp, if (on) JbColors.black else JbColors.border, shape), contentAlignment = Alignment.Center) {
                    if (on) LucideIcon(JbIcons.check, JbColors.onBlack, 12.dp)
                }
                Text(rule.text, style = text(14), modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ShotsAndNotes(vm: LogTradeViewModel, onTag: (Shot) -> Unit) {
    val container = appContainer()
    val online by vm.online.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris -> if (uris.isNotEmpty()) vm.addPicked(uris) }
    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            vm.shots.forEach { shot -> Thumbnail(shot, onClick = { onTag(shot) }, onRemove = if (vm.canEditShot(shot, online)) ({ vm.remove(shot) }) else null) }
            Column(
                Modifier.size(78.dp).border(1.dp, JbColors.border, RoundedCornerShape(8.dp)).clickable(role = Role.Button) {
                    val fake = container.pickImagesForTest
                    if (fake != null) vm.addPicked(fake()) else picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }.testTag("log-add-shot"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                LucideIcon(JbIcons.imagePlus, JbColors.sub, 18.dp)
                Text(stringResource(R.string.add), style = text(12, color = JbColors.sub))
            }
        }
        InputField(vm.notes, { vm.notes = it }, placeholder = stringResource(R.string.log_notes_placeholder), singleLine = false, minHeight = 72.dp, size = 14, tag = "log-notes")
    }
}

@Composable
fun Thumbnail(shot: Shot, onClick: () -> Unit, onRemove: (() -> Unit)?) {
    Box(Modifier.size(width = 104.dp, height = 78.dp).clip(RoundedCornerShape(8.dp)).background(JbColors.rail).clickable(role = Role.Button, onClick = onClick)) {
        AsyncImage(model = shotModel(shot.path, shot.url, shot.id), contentDescription = shot.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(78.dp))
        if (shot.label != null) {
            Text(
                shot.label, style = text(10, FontWeight.Medium),
                modifier = Modifier.padding(4.dp).background(JbColors.app, RoundedCornerShape(5.dp)).border(1.dp, JbColors.border, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp).align(Alignment.BottomStart),
            )
        }
        if (onRemove != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).background(JbColors.black.copy(alpha = 0.6f), CircleShape).clickable(role = Role.Button, onClick = onRemove), contentAlignment = Alignment.Center) {
                LucideIcon(JbIcons.x, JbColors.onBlack, 12.dp, stringResource(R.string.remove))
            }
        }
    }
}

/** What Coil loads for a screenshot: the phone's copy when there is one, else the signed URL, cached by the screenshot's id. */
@Composable
fun shotModel(path: String?, url: String?, id: String): Any? {
    val context = androidx.compose.ui.platform.LocalContext.current
    return when {
        path != null && java.io.File(path).exists() -> java.io.File(path)
        url != null -> coil3.request.ImageRequest.Builder(context).data(url).diskCacheKey(id).memoryCacheKey(id).build()
        else -> null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StateOfMind(vm: LogTradeViewModel) {
    val tags = vm.tags
    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(true to R.string.log_before_trade, false to R.string.log_mistakes).forEach { (mood, title) ->
            val list = tags.filter { it.isMood() == mood }
            if (list.isEmpty()) return@forEach
            Text(stringResource(title), style = text(12, FontWeight.Medium, JbColors.sub))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                list.forEach { t -> Chip(t.name, t.id in vm.tagIds, { if (t.id in vm.tagIds) vm.tagIds.remove(t.id) else vm.tagIds.add(t.id) }, small = true) }
            }
        }
        if (tags.isEmpty()) Text(stringResource(R.string.log_no_tags), style = text(13, color = JbColors.dim))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeesTime(vm: LogTradeViewModel) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PickerField(vm.openedDate?.let(Format::date) ?: "", { picking = true }, Modifier.weight(1f), label = stringResource(R.string.log_opened_on), icon = JbIcons.calendar)
            InputField(vm.openedTime, { vm.openedTime = it }, Modifier.width(110.dp), label = stringResource(R.string.log_at), placeholder = remember(vm.zone) { ZonedDateTime.now(vm.zone).toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString() }, error = vm.openedAt() == null, size = 15)
        }
        val session = vm.openedAt()?.let { Sessions.sessionAt(it) }?.let { s -> com.wisdomose.journalbuddy.api.models.TradeDto.Session.entries.firstOrNull { it.value == s.wire } }
        Text(stringResource(R.string.log_session_auto, sessionLabel(session) ?: stringResource(R.string.session_none)), style = text(13, color = JbColors.sub))
        val currency = vm.account()?.accountCurrency
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InputField(vm.commission, { vm.commission = it }, Modifier.weight(1f), label = stringResource(R.string.log_commission), placeholder = "0", suffix = currency, number = true, size = 15)
            InputField(vm.swap, { vm.swap = it }, Modifier.weight(1f), label = stringResource(R.string.log_swap), placeholder = "0", suffix = currency, number = true, size = 15)
        }
    }
    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = vm.openedDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { vm.openedDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    picking = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
}
