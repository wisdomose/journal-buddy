package com.wisdomose.journalbuddy.ui.log

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.InstrumentDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.calc.Preview
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.BoxChip
import com.wisdomose.journalbuddy.ui.components.Chip
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.GreyBox
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OptionRow
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.SearchBox
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.theme.JbColors
import java.math.BigDecimal
import java.math.RoundingMode

/** `Sheet — Pick pair`: search, recent pairs, then every instrument by kind. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PickPairSheet(instruments: List<InstrumentDto>, recentIds: List<String>, selectedId: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    JbSheet(stringResource(R.string.log_pair), onDismiss) {
        SearchBox(query, { query = it }, stringResource(R.string.pair_search))
        val q = query.trim()
        val recent = recentIds.mapNotNull { id -> instruments.firstOrNull { it.id == id } }
        if (q.isEmpty() && recent.isNotEmpty()) {
            SectionLabel(stringResource(R.string.pair_recent), Modifier.padding(start = 0.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                recent.forEach { i -> Chip(i.symbol, i.id == selectedId, { onPick(i.id) }, check = false) }
            }
        }
        val shown = instruments.filter { q.isEmpty() || it.symbol.contains(q, ignoreCase = true) }
        val groups = listOf(
            R.string.pair_forex to shown.filter { it.assetClass == InstrumentDto.AssetClass.fx },
            R.string.pair_metals_indices to shown.filter { it.assetClass == InstrumentDto.AssetClass.metal || it.assetClass == InstrumentDto.AssetClass.index },
            R.string.pair_crypto to shown.filter { it.assetClass == InstrumentDto.AssetClass.crypto },
            R.string.pair_other to shown.filter { it.assetClass !in setOf(InstrumentDto.AssetClass.fx, InstrumentDto.AssetClass.metal, InstrumentDto.AssetClass.index, InstrumentDto.AssetClass.crypto) },
        )
        groups.forEach { (title, list) ->
            if (list.isEmpty()) return@forEach
            SectionLabel(stringResource(title), Modifier.padding(start = 0.dp))
            Column {
                list.forEachIndexed { i, ins ->
                    OptionRow(
                        ins.symbol, ins.id == selectedId, { onPick(ins.id) }, first = i == 0,
                        sub = stringResource(R.string.pair_specs, ins.pipSize, Format.number(BigDecimal(ins.contractSize))),
                    )
                }
            }
        }
        if (shown.isEmpty()) Text(stringResource(R.string.pair_none), style = text(13, color = JbColors.dim))
    }
}

/** `Sheet — Setup & variant`: each setup's variants (key, name, main or testing), and No setup. */
@Composable
fun SetupSheet(setups: List<SetupDto>, selectedSetup: String?, selectedVariant: String?, onPick: (SetupDto?, VariantDto?) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    JbSheet(stringResource(R.string.log_setup), onDismiss) {
        if (setups.size > 4) SearchBox(query, { query = it }, stringResource(R.string.setup_search))
        setups.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }.forEach { s ->
            val variants = s.variants.filter { it.status != VariantDto.Status.retired }
            SectionLabel(if (variants.size > 1) stringResource(R.string.setup_variants_head, s.name, variants.size) else s.name, Modifier.padding(start = 0.dp))
            Column {
                variants.forEachIndexed { i, v ->
                    val main = v.status == VariantDto.Status.main
                    OptionRow(
                        title = if (variants.size == 1) stringResource(R.string.setup_use) else v.name,
                        selected = s.id == selectedSetup && v.id == selectedVariant,
                        onClick = { onPick(s, v) },
                        first = i == 0,
                        value = if (main) stringResource(R.string.variant_main) else stringResource(R.string.variant_testing, v.stats.trades.toInt(), v.decideAfterTrades.toInt()),
                        leading = {
                            val shape = RoundedCornerShape(6.dp)
                            Box(Modifier.size(22.dp).background(if (main) JbColors.black else JbColors.tint, shape).border(1.dp, JbColors.border, shape), contentAlignment = Alignment.Center) {
                                Text(v.key, style = text(11, FontWeight.Medium, if (main) JbColors.onBlack else JbColors.text))
                            }
                        },
                    )
                }
            }
        }
        if (setups.isEmpty()) Text(stringResource(R.string.setup_none_yet), style = text(13, color = JbColors.dim))
        Column {
            Divider()
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(null, null) }.padding(horizontal = 4.dp, vertical = 12.dp).testTag("setup-none"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LucideIcon(JbIcons.circleSlash, JbColors.sub, 17.dp)
                Text(stringResource(R.string.setup_no_setup), style = text(14, if (selectedSetup == null) FontWeight.Medium else FontWeight.Normal, JbColors.sub))
            }
        }
    }
}

/** `Sheet — Change risk`: size by risk %, risk money or lots; the result and "Use N lots". */
@Composable
fun ChangeRiskSheet(vm: LogTradeViewModel, onDismiss: () -> Unit) {
    val acc = vm.account() ?: return
    val equity = BigDecimal(acc.equity)
    var mode by remember { mutableStateOf(vm.sizing) }
    var value by remember { mutableStateOf(vm.sizeValue) }
    val ins = vm.instrument()
    val entry = vm.entry.decimalOrNull()
    val stop = vm.stop.decimalOrNull()
    // The same preview the sheet behind shows, for the value being typed here.
    var rate by remember { mutableStateOf<BigDecimal?>(null) }
    androidx.compose.runtime.LaunchedEffect(ins, acc) {
        rate = vm.rate()
    }
    val line = run {
        val v = value.decimalOrNull()
        if (ins == null || entry == null || stop == null || v == null || rate == null) null
        else Preview.line(equity, mode, v, vm.direction, entry, stop, vm.target.decimalOrNull(), Preview.Specs(BigDecimal(ins.contractSize), BigDecimal(ins.sizeStep), BigDecimal(ins.pipSize)), rate!!)
    }
    JbSheet(stringResource(R.string.risk_title), onDismiss) {
        Segmented(
            listOf(Preview.Sizing.Pct to stringResource(R.string.risk_pct), Preview.Sizing.Amount to stringResource(R.string.risk_money), Preview.Sizing.Lots to stringResource(R.string.risk_lots)),
            mode,
            { new ->
                // Carry the current size across, in the new unit.
                value = when {
                    line == null -> ""
                    new == Preview.Sizing.Lots -> Format.lots(line.size)
                    new == Preview.Sizing.Amount -> line.riskAmount.stripTrailingZeros().toPlainString()
                    else -> line.riskPct?.stripTrailingZeros()?.toPlainString() ?: ""
                }
                mode = new
            },
        )
        val companion = when (mode) {
            Preview.Sizing.Pct -> stringResource(R.string.log_pct_of, Format.money(equity, acc.accountCurrency, 0))
            Preview.Sizing.Amount -> line?.riskPct?.let { stringResource(R.string.risk_money_companion, acc.accountCurrency, Format.pct(it), Format.money(equity, acc.accountCurrency, 0)) } ?: acc.accountCurrency
            Preview.Sizing.Lots -> stringResource(R.string.risk_lots_unit)
        }
        InputField(value, { value = it }, big = true, suffix = companion, number = true, tag = "risk-value")
        if (mode != Preview.Sizing.Lots) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("0.25", "0.5", "1").forEach { pct ->
                    val p = BigDecimal(pct)
                    val preset = if (mode == Preview.Sizing.Pct) pct else equity.multiply(p).divide(BigDecimal(100), 2, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()
                    val label = if (mode == Preview.Sizing.Pct) "$pct%" else Format.moneyShort(BigDecimal(preset), acc.accountCurrency)
                    Chip(label, value.decimalOrNull()?.compareTo(BigDecimal(preset)) == 0, { value = preset })
                }
            }
        }
        GreyBox {
            if (line != null) {
                Text(stringResource(R.string.risk_result, Format.moneyShort(line.riskAmount, acc.accountCurrency), Format.lots(line.size)), style = text(15, FontWeight.Medium))
                vm.limitMoney()?.let { limit ->
                    val v = vm.variant()
                    Text(stringResource(R.string.risk_allows, v?.let { "${it.key} · ${it.name}" } ?: vm.setup()?.name ?: "", Format.moneyShort(limit, acc.accountCurrency)), style = text(12, color = if (line.riskAmount > limit) JbColors.loss else JbColors.sub))
                }
            } else Text(stringResource(R.string.log_risk_needs_prices), style = text(13, color = JbColors.dim))
        }
        PrimaryButton(
            line?.let { stringResource(R.string.risk_use, Format.lots(it.size)) } ?: stringResource(R.string.risk_use_none),
            onClick = { vm.useSize(mode, value); onDismiss() },
            enabled = line != null,
        )
    }
}

private val TIMEFRAMES = listOf("M1", "M5", "M15", "H1", "H4", "D1")

/** `Sheet — Screenshot tag`: timeframe and moment, kept as one label ("M15 · Entry"); and its place in the order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScreenshotTagSheet(shot: Shot, onSave: (String?) -> Unit, onMove: ((Int) -> Unit)?, onDismiss: () -> Unit) {
    val moments = listOf(stringResource(R.string.moment_before), stringResource(R.string.moment_entry), stringResource(R.string.moment_exit), stringResource(R.string.moment_review))
    val parts = shot.label?.split(" · ").orEmpty()
    var timeframe by remember { mutableStateOf(parts.firstOrNull { it in TIMEFRAMES }) }
    var moment by remember { mutableStateOf(parts.firstOrNull { it in moments }) }
    JbSheet(stringResource(R.string.tag_title), onDismiss) {
        Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(12.dp)).background(JbColors.rail).border(1.dp, JbColors.border, RoundedCornerShape(12.dp))) {
            AsyncImage(shotModel(shot.path, shot.url, shot.id), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(120.dp))
        }
        SectionLabel(stringResource(R.string.tag_timeframe), Modifier.padding(start = 0.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TIMEFRAMES.forEach { tf -> BoxChip(tf, timeframe == tf, { timeframe = if (timeframe == tf) null else tf }, Modifier.weight(1f)) }
        }
        SectionLabel(stringResource(R.string.tag_moment), Modifier.padding(start = 0.dp))
        moments.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { m -> BoxChip(m, moment == m, { moment = if (moment == m) null else m }, Modifier.weight(1f)) }
            }
        }
        if (onMove != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton(stringResource(R.string.tag_move_earlier), { onMove(-1) }, modifier = Modifier.weight(1f))
                SmallButton(stringResource(R.string.tag_move_later), { onMove(1) }, modifier = Modifier.weight(1f))
            }
        }
        PrimaryButton(stringResource(R.string.tag_save), onClick = { onSave(listOfNotNull(timeframe, moment).joinToString(" · ").ifEmpty { null }) })
    }
}

/** Amount entry used by the account sheets: big number with the currency after it. */
@Composable
fun AmountInput(value: String, onValue: (String) -> Unit, currency: String, label: String) =
    InputField(value, onValue, label = label, big = true, suffix = currency, number = true, tag = "amount")
