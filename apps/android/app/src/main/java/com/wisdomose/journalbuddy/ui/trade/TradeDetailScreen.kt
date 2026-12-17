package com.wisdomose.journalbuddy.ui.trade

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TradeEventDto
import com.wisdomose.journalbuddy.data.UuidV7
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.ConflictNoteEntity
import com.wisdomose.journalbuddy.data.db.ScreenshotEntity
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.UploadState
import com.wisdomose.journalbuddy.data.journal.OfflineRules
import com.wisdomose.journalbuddy.data.journal.SaveRefused
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.appContainer
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.DangerButton
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.JbDialog
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.ListRow
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.NotSyncedMarker
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.log.ScreenshotTagSheet
import com.wisdomose.journalbuddy.ui.log.Shot
import com.wisdomose.journalbuddy.ui.log.shotModel
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.main.LogTradeRequest
import com.wisdomose.journalbuddy.ui.main.directionLabel
import com.wisdomose.journalbuddy.ui.main.resultSign
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonPrimitive

class TradeDetailViewModel(c: AppContainer, val id: String) : JournalViewModel(c) {
    val trade = dao.trade(id).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val shots = dao.screenshots(id).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val notes = dao.conflictNotes(id).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    var loaded by mutableStateOf(false); private set
    var refused by mutableStateOf(false)

    init {
        viewModelScope.launch { trade.collect { loaded = true } }
    }

    fun addShots(uris: List<android.net.Uri>) {
        viewModelScope.launch { c.journal.addScreenshots(id, c.screenshotFiles.import(uris)) }
    }

    fun label(shot: ScreenshotEntity, label: String?) = refusable { c.journal.labelScreenshot(shot, label, online.value) }
    fun move(shot: ScreenshotEntity, by: Int) = refusable { c.journal.moveScreenshot(shot, (shot.position + by).coerceAtLeast(0), online.value) }
    fun remove(shot: ScreenshotEntity) = refusable { c.journal.removeScreenshot(shot, online.value) }

    private fun refusable(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (_: SaveRefused) {
            refused = true
        }
    }
    fun dismiss(note: ConflictNoteEntity) = viewModelScope.launch { c.journal.dismissConflict(note) }

    /** Sends a trade made here that the server refused again, with its screenshots. */
    fun retry() = viewModelScope.launch { c.journal.retryTrade(id) }

    fun close(trade: TradeDto, price: String, at: String, onDone: () -> Unit) = viewModelScope.launch {
        try {
            c.journal.closeTrade(trade, UuidV7.new(), price, at, online.value)
            onDone()
        } catch (_: SaveRefused) {
            refused = true
        }
    }

    /** Why the last delete didn't go through; shown in the delete dialog. */
    var deleteProblem by mutableStateOf<Int?>(null)
    var deleting by mutableStateOf(false); private set

    fun delete(trade: TradeEntity, onDone: () -> Unit) = viewModelScope.launch {
        deleteProblem = null
        deleting = true
        try {
            c.journal.deleteTrade(trade, online.value)
            onDone()
        } catch (e: SaveRefused) {
            deleteProblem = when (e.reason) {
                SaveRefused.Reason.ReadOnlyOffline, SaveRefused.Reason.Offline -> R.string.offline_title
                SaveRefused.Reason.ChangedElsewhere -> R.string.trade_changed_elsewhere
                else -> R.string.action_failed
            }
        } finally {
            deleting = false
        }
    }
}

/** `Mobile — Trade detail`. */
@Composable
fun TradeDetailScreen(id: String, onBack: () -> Unit) {
    val vm = containerViewModel(key = "trade-$id") { TradeDetailViewModel(it, id) }
    val shell = LocalShell.current
    val entity by vm.trade.collectAsStateWithLifecycle()
    val shots by vm.shots.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    var actions by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf<ScreenshotEntity?>(null) }

    com.wisdomose.journalbuddy.ui.components.AppScreen(
        header = {
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clickable(role = Role.Button, onClick = onBack), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    LucideIcon(JbIcons.chevronLeft, JbColors.text, 20.dp)
                    Text(stringResource(R.string.back), style = text(15))
                }
                if (entity != null) LucideIcon(JbIcons.ellipsis, JbColors.text, 20.dp, stringResource(R.string.trade_actions), Modifier.clickable(role = Role.Button) { actions = true }.testTag("trade-actions"))
            }
        },
    ) {
        val e = entity
        if (e == null) {
            item { if (vm.loaded) EmptyNote(stringResource(R.string.trade_gone)) else LoadingNote() }
            return@AppScreen
        }
        val t = e.body
        val zone = vm.zone
        if (!online && !OfflineRules.canEdit(e, false)) item { OfflineNote(readOnly = true) }
        item {
            Column(Modifier.padding(horizontal = 2.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(listOfNotNull(Format.day(t.tradingDay), Format.time(t.openedAt, zone), t.setupName).joinToString(" · "), style = text(12, color = JbColors.sub))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    Text("${t.symbol} ${directionLabel(t.direction)}", style = text(24, FontWeight.Medium))
                    if (t.status == TradeDto.Status.open) Text(stringResource(R.string.trade_open), style = text(24, FontWeight.Medium, JbColors.sub))
                    else Text(Format.r(t.realizedR), style = text(24, FontWeight.Medium, resultColor(t.resultSign())), modifier = Modifier.testTag("trade-r"))
                }
                if (e.sync == SyncState.Failed && e.localOnly) {
                    // Made on this phone and refused by the server: send it again, or drop it.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        NotSyncedMarker(failed = true)
                        SmallButton(stringResource(R.string.retry), { vm.retry() }, modifier = Modifier.testTag("trade-retry"))
                        SmallButton(stringResource(R.string.discard), { deleting = true }, modifier = Modifier.testTag("trade-discard"))
                    }
                } else if (e.sync != SyncState.Synced) NotSyncedMarker(failed = e.sync == SyncState.Failed)
            }
        }
        notes.forEach { note -> item(key = "note-${note.id}") { ConflictNote(note, t) { vm.dismiss(note) } } }
        item { Screenshots(vm, shots, onTag = { tagging = it }) }
        item { Execution(t, zone) }
        if (t.status == TradeDto.Status.open) item {
            SecondaryButton(stringResource(R.string.close_trade), onClick = { closing = true }, modifier = Modifier.testTag("close-trade"))
        }
        if (t.ruleChecks.isNotEmpty()) item { Rules(t) }
        if (t.ruleBreaks.isNotEmpty()) item { Breaks(t) }
        if (!t.notes.isNullOrBlank()) item {
            Panel {
                Text(stringResource(R.string.trade_notes), style = text(14, FontWeight.Medium))
                Text(t.notes!!, style = text(13))
            }
        }
        if (t.events.isNotEmpty()) item { Events(t, zone) }
    }

    val e = entity ?: return
    if (actions) {
        TradeActionsSheet(
            e, online,
            onEdit = { actions = false; shell.logTrade(LogTradeRequest(editId = e.id)) },
            onCopy = { actions = false; shell.logTrade(LogTradeRequest(copyOf = e.id)) },
            onClose = { actions = false; closing = true },
            onDelete = { actions = false; deleting = true },
            onDismiss = { actions = false },
        )
    }
    if (closing) CloseTradeSheet(e.body, vm.zone, onClose = { price, at -> vm.close(e.body, price, at) { closing = false } }, onDismiss = { closing = false })
    if (deleting) {
        JbDialog(
            onDismiss = { deleting = false }, icon = JbIcons.trash2, iconTint = JbColors.loss, iconBackground = JbColors.errBg,
            title = stringResource(R.string.delete_trade_title), body = stringResource(R.string.delete_trade_body),
        ) {
            vm.deleteProblem?.let { Text(stringResource(it), style = text(13, color = JbColors.loss)) }
            DangerButton(stringResource(R.string.delete_trade), onClick = { vm.delete(e) { deleting = false; onBack() } }, busy = vm.deleting)
            SecondaryButton(stringResource(R.string.cancel), onClick = { deleting = false; vm.deleteProblem = null })
        }
    }
    tagging?.let { shot ->
        ScreenshotTagSheet(
            Shot(shot.id, shot.localPath, shot.remoteUrl, shot.timeframeLabel, existing = shot),
            onSave = if (OfflineRules.canEditScreenshot(e, shot, online)) ({ vm.label(shot, it); tagging = null }) else null,
            onMove = if (OfflineRules.canReorderScreenshots(e, online)) ({ by -> vm.move(shot, by) }) else null,
            onDismiss = { tagging = null },
        )
    }
}

/** A change made on this phone that the server refused because the trade had changed (409): kept here to read. */
@Composable
private fun ConflictNote(note: ConflictNoteEntity, current: TradeDto, onDismiss: () -> Unit) {
    val mine = runCatching { JbJson.decodeFromString(PutTradeDto.serializer(), note.local) }.getOrNull()
    Column(
        Modifier.fillMaxWidth().background(JbColors.warnBg, RoundedCornerShape(12.dp)).border(1.dp, JbColors.border, RoundedCornerShape(12.dp)).padding(12.dp).testTag("conflict-note"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LucideIcon(JbIcons.circleAlert, JbColors.warnInk, 18.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.conflict_title), style = text(14, FontWeight.Medium, JbColors.warnInk))
                Text(stringResource(R.string.conflict_body), style = text(13))
                if (mine != null) {
                    val changes = buildList {
                        if (mine.entryPrice != current.entryPrice) add(stringResource(R.string.conflict_entry, mine.entryPrice))
                        if (mine.stopPrice != current.stopPrice) add(stringResource(R.string.conflict_stop, mine.stopPrice))
                        if (mine.targetPrice != current.targetPrice) add(stringResource(R.string.conflict_target, mine.targetPrice ?: "—"))
                        if (mine.propertySize != current.propertySize) add(stringResource(R.string.conflict_size, mine.propertySize))
                        if (mine.exits.size != current.exits.size) add(stringResource(R.string.conflict_exits, mine.exits.size))
                        if ((mine.notes ?: "") != (current.notes ?: "")) add(stringResource(R.string.conflict_notes, mine.notes ?: ""))
                    }
                    changes.forEach { Text(it, style = text(12, color = JbColors.sub)) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SmallButton(stringResource(R.string.dismiss), onDismiss) }
    }
}

@Composable
private fun Screenshots(vm: TradeDetailViewModel, shots: List<ScreenshotEntity>, onTag: (ScreenshotEntity) -> Unit) {
    val container = appContainer()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris -> if (uris.isNotEmpty()) vm.addShots(uris) }
    val add = {
        val fake = container.pickImagesForTest
        if (fake != null) vm.addShots(fake()) else picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    if (shots.isEmpty()) {
        Panel {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = add).testTag("add-shots"), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                LucideIcon(JbIcons.imagePlus, JbColors.sub, 18.dp)
                Text(stringResource(R.string.add_screenshots), style = text(14), modifier = Modifier.weight(1f))
            }
        }
        return
    }
    val pager = rememberPagerState { shots.size }
    val scope = rememberCoroutineScope()
    Panel(padding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
        HorizontalPager(pager, Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(10.dp)).background(JbColors.rail)) { page ->
            val s = shots[page]
            Box(Modifier.fillMaxWidth().height(190.dp).clickable(role = Role.Button) { onTag(s) }.testTag("shot-${s.id}")) {
                AsyncImage(shotModel(s.localPath, s.remoteUrl, s.id), contentDescription = s.timeframeLabel, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(190.dp))
                Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        listOfNotNull(s.timeframeLabel, stringResource(R.string.x_of_y, page + 1, shots.size)).joinToString(" · "),
                        style = text(11, FontWeight.Medium),
                        modifier = Modifier.background(JbColors.app, RoundedCornerShape(5.dp)).border(1.dp, JbColors.border, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                    if (s.upload != UploadState.Ready) {
                        Box(Modifier.background(JbColors.app, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) { NotSyncedMarker(failed = s.upload == UploadState.Failed) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                repeat(shots.size) { i ->
                    Box(Modifier.size(6.dp).background(if (i == pager.currentPage) JbColors.black else JbColors.tint2, CircleShape).clickable { scope.launch { pager.animateScrollToPage(i) } })
                }
            }
            Box(Modifier.size(28.dp).clickable(role = Role.Button, onClick = add).testTag("add-shots"), contentAlignment = Alignment.Center) {
                LucideIcon(JbIcons.imagePlus, JbColors.sub, 17.dp, stringResource(R.string.add_screenshots))
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String, tag: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = text(13, color = JbColors.sub))
        Text(value, style = text(13, FontWeight.Medium), modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
    }
}

@Composable
private fun Execution(t: TradeDto, zone: java.time.ZoneId) {
    Panel(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp), spacing = 8.dp) {
        DetailLine(stringResource(R.string.exec_entry_exit), "${t.entryPrice} → ${t.exitPrice ?: "—"}")
        DetailLine(stringResource(R.string.exec_stop_target), "${t.stopPrice ?: "—"} / ${t.targetPrice ?: "—"}")
        val risk = when (t.riskMode) {
            TradeDto.RiskMode.pct -> t.riskValue?.let { Format.pct(Format.dec(it)) }
            else -> Format.dec(t.riskAmount)?.let { Format.moneyShort(it, t.accountCurrency) }
        }
        DetailLine(stringResource(R.string.exec_size_risk), listOfNotNull(stringResource(R.string.lots_value, Format.lots(java.math.BigDecimal(t.propertySize))), risk).joinToString(" · "), tag = "exec-size")
        if (t.riskAmount != null) DetailLine(stringResource(R.string.exec_at_risk), Format.money(t.riskAmount, t.accountCurrency), tag = "exec-risk")
        if (t.plannedR != null) DetailLine(stringResource(R.string.exec_planned), Format.r(t.plannedR, signed = false))
        if (t.netPnl != null) {
            val fees = Format.dec(t.commission)!!.add(Format.dec(t.swapFunding)!!).negate()
            val net = Format.money(t.netPnl, t.accountCurrency, signed = true)
            DetailLine(stringResource(R.string.exec_result), if (fees.signum() != 0) stringResource(R.string.exec_after_fees, net, Format.money(fees.abs(), t.accountCurrency)) else net, tag = "exec-result")
        }
        t.exits.sortedBy { it.at }.forEach { x ->
            DetailLine(stringResource(R.string.exec_exit_at, Format.time(x.at, zone)), stringResource(R.string.exec_exit_value, x.price, Format.lots(java.math.BigDecimal(x.propertySize))))
        }
        if (t.closedAt != null) DetailLine(stringResource(R.string.exec_held), Format.held(t.openedAt, t.closedAt!!))
    }
}

@Composable
private fun Rules(t: TradeDto) {
    Panel {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.trade_rules), style = text(14, FontWeight.Medium))
            val followed = t.ruleChecks.count { it.followed }
            Text(stringResource(R.string.rules_followed, followed, t.ruleChecks.size), style = text(12, color = if (followed < t.ruleChecks.size) JbColors.loss else JbColors.sub))
        }
        t.ruleChecks.forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LucideIcon(if (r.followed) JbIcons.circleCheck else JbIcons.circleX, if (r.followed) JbColors.gain else JbColors.loss, 15.dp)
                Text(r.text, style = text(13))
            }
        }
    }
}

@Composable
private fun Breaks(t: TradeDto) {
    Panel {
        Text(stringResource(R.string.trade_breaks), style = text(14, FontWeight.Medium))
        t.ruleBreaks.forEach { b ->
            val label = when (b) {
                TradeDto.RuleBreaks.unchecked_rule -> R.string.break_unchecked
                TradeDto.RuleBreaks.risk_above_limit -> R.string.break_risk
                TradeDto.RuleBreaks.after_daily_loss_stop -> R.string.break_daily_stop
                TradeDto.RuleBreaks.over_max_trades_per_day -> R.string.break_max_trades
                TradeDto.RuleBreaks.in_cooloff -> R.string.break_cooloff
                else -> R.string.break_other
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LucideIcon(JbIcons.circleAlert, JbColors.loss, 15.dp)
                Text(stringResource(label), style = text(13))
            }
        }
    }
}

@Composable
private fun Events(t: TradeDto, zone: java.time.ZoneId) {
    Panel {
        Text(stringResource(R.string.trade_events), style = text(14, FontWeight.Medium))
        t.events.sortedBy { it.at }.forEach { ev ->
            fun v(k: String) = ev.`data`[k]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() } ?: ""
            val what = when (ev.kind) {
                TradeEventDto.Kind.opened -> stringResource(R.string.event_opened, v("entryPrice"))
                TradeEventDto.Kind.stop_moved -> stringResource(R.string.event_stop_moved, v("from"), v("to"))
                TradeEventDto.Kind.partial -> stringResource(R.string.event_partial, v("size"), v("price"))
                TradeEventDto.Kind.closed -> stringResource(R.string.event_closed, v("exitPrice"))
                TradeEventDto.Kind.note -> v("text")
                else -> ""
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${Format.day(ev.at.take(10))} ${Format.time(ev.at, zone)}", style = text(12, color = JbColors.dim))
                Text(what, style = text(13), modifier = Modifier.weight(1f))
            }
        }
    }
}

/** `Sheet — Trade actions`: what the app can do with a trade today. Offline, a synced trade can only be closed. */
@Composable
private fun TradeActionsSheet(
    e: TradeEntity,
    online: Boolean,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onClose: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = e.body
    JbSheet("${t.symbol} ${directionLabel(t.direction)} · ${Format.monthDay(t.tradingDay)}", onDismiss) {
        Column {
            val canEdit = OfflineRules.canEdit(e, online)
            ListRow(stringResource(R.string.action_edit), first = true, icon = JbIcons.pencil, chevron = false, enabled = canEdit, onClick = onEdit, sub = if (!canEdit) stringResource(R.string.action_needs_connection) else null)
            ListRow(stringResource(R.string.action_copy), first = false, icon = JbIcons.copy, chevron = false, onClick = onCopy)
            if (OfflineRules.canClose(e)) ListRow(stringResource(R.string.close_trade), first = false, icon = JbIcons.circleCheck, chevron = false, onClick = onClose)
            val canDelete = OfflineRules.canDelete(e, online)
            ListRow(stringResource(R.string.delete_trade), first = false, icon = JbIcons.trash2, chevron = false, tint = JbColors.loss, enabled = canDelete, onClick = onDelete, sub = if (!canDelete) stringResource(R.string.action_needs_connection) else null)
        }
    }
}
