package com.wisdomose.journalbuddy.ui.more

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import com.wisdomose.journalbuddy.api.models.FolderDto
import com.wisdomose.journalbuddy.ui.accounts.OnlineFormViewModel
import com.wisdomose.journalbuddy.ui.components.RoundIconButton
import com.wisdomose.journalbuddy.ui.playbook.DeleteSheet
import java.time.LocalDate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TradeFilterDto
import com.wisdomose.journalbuddy.api.models.TradePageDto
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.ErrorNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.ListPanel
import com.wisdomose.journalbuddy.ui.components.ListRow
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.Stat
import com.wisdomose.journalbuddy.ui.components.StatStrip
import com.wisdomose.journalbuddy.ui.components.TabHeader
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.main.directionLabel
import com.wisdomose.journalbuddy.ui.main.resultSign
import com.wisdomose.journalbuddy.ui.main.sessionLabel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MoreViewModel(c: AppContainer) : OnlineFormViewModel(c) {
    val folders = dao.folders().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val accounts = dao.accounts().map { it.size }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val setups = dao.setups().map { rows -> rows.count { !it.archived } }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val choices = FolderChoices.flow(dao, viewModelScope)

    fun create(name: String, filter: FolderFilter, onDone: (String) -> Unit) = run({ c.folders.create(name, filter.toDto()) }, onDone)
}

/** `Mobile — More`: only what exists in the app so far (analytics, playbook, compare, reports, search, saved folders, accounts, settings). */
@Composable
fun MoreScreen(
    onAccounts: () -> Unit,
    onSettings: () -> Unit,
    onFolder: (String) -> Unit,
    onAnalytics: () -> Unit,
    onPlaybook: () -> Unit,
    onCompare: () -> Unit,
    onSearch: () -> Unit,
    onReports: () -> Unit,
) {
    val vm = containerViewModel { MoreViewModel(it) }
    val folders by vm.folders.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val setups by vm.setups.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    AppScreen(header = { TabHeader(stringResource(R.string.tab_more)) }) {
        item {
            ListPanel {
                ListRow(stringResource(R.string.more_analytics), first = true, icon = JbIcons.chartNoAxesColumn, titleSize = 15, onClick = onAnalytics)
                ListRow(
                    stringResource(R.string.more_playbook), first = false, icon = JbIcons.bookOpen, titleSize = 15, onClick = onPlaybook,
                    value = setups.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.setups_count, it, it) },
                )
                ListRow(stringResource(R.string.more_compare), first = false, icon = JbIcons.columns3, titleSize = 15, onClick = onCompare)
                ListRow(stringResource(R.string.more_reports), first = false, icon = JbIcons.fileChart, titleSize = 15, onClick = onReports)
                ListRow(stringResource(R.string.search), first = false, icon = JbIcons.search, titleSize = 15, onClick = onSearch)
            }
        }
        item { SectionLabel(stringResource(R.string.more_folders)) }
        item {
            ListPanel {
                folders.forEachIndexed { i, f ->
                    Box(Modifier.testTag("folder-${f.name}")) {
                        ListRow(f.name, first = i == 0, icon = JbIcons.folder, value = f.trades.toString(), titleSize = 15, onClick = { onFolder(f.id) })
                    }
                }
                Box(Modifier.testTag("folder-create")) {
                    ListRow(
                        stringResource(R.string.folder_create), first = folders.isEmpty(), icon = JbIcons.folderPlus, titleSize = 15, enabled = online,
                        onClick = { vm.problem = null; creating = true },
                    )
                }
            }
        }
        item {
            ListPanel {
                ListRow(stringResource(R.string.more_accounts), first = true, icon = JbIcons.wallet, value = accounts.takeIf { it > 0 }?.toString(), titleSize = 15, onClick = onAccounts)
                ListRow(stringResource(R.string.more_settings), first = false, icon = JbIcons.settings2, titleSize = 15, onClick = onSettings)
            }
        }
    }
    if (creating) {
        val choices by vm.choices.collectAsStateWithLifecycle()
        FolderSheet(
            folder = null,
            choices = choices,
            today = LocalDate.now(vm.zone),
            busy = vm.busy,
            problem = vm.problem,
            onSave = { name, filter -> vm.create(name, filter) { id -> creating = false; onFolder(id) } },
            onDismiss = { creating = false },
        )
    }
}

/** What the folder screen has open: its sheet, or the delete question. */
private enum class FolderSheetKind { Edit, Delete }

class FolderViewModel(c: AppContainer, private val id: String) : OnlineFormViewModel(c) {
    val folder = dao.folder(id).map { it?.body }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val folderIds = dao.folders().map { rows -> rows.map { it.id } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val choices = FolderChoices.flow(dao, viewModelScope)
    var page by mutableStateOf<TradePageDto?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set
    val trades = dao.trades().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch { sync.map { it.running }.distinctUntilChanged().collect { if (!it) load() } }
    }

    fun load() {
        viewModelScope.launch {
            loading = true
            c.online.cachedFolderTrades(id)?.let { page = it }
            when (val r = c.online.folderTrades(id)) {
                is ActionResult.Ok -> { page = r.value; failed = false }
                ActionResult.Offline -> failed = false
                is ActionResult.Failed -> failed = page == null
            }
            loading = false
        }
    }

    /** Saved: the folder's trades are asked for again under the new filter. */
    fun save(folder: FolderDto, name: String, filter: FolderFilter, onDone: () -> Unit) =
        run({ c.folders.update(folder, name, filter.toDto()) }) { onDone(); load() }

    fun move(up: Boolean) {
        val ids = moveFolder(folderIds.value, id, up) ?: return
        run({ c.folders.reorder(ids) }) { }
    }

    fun delete(onDone: () -> Unit) = run({ c.folders.delete(id) }) { onDone() }
}

/** `Mobile — Folder`: a saved filter's trades and their summary, as the server applies the filter. */
@Composable
fun FolderScreen(id: String, onBack: () -> Unit) {
    val vm = containerViewModel(key = "folder-$id") { FolderViewModel(it, id) }
    val shell = LocalShell.current
    val folder by vm.folder.collectAsStateWithLifecycle()
    val local by vm.trades.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val choices by vm.choices.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<FolderSheetKind?>(null) }
    AppScreen(
        header = {
            BackHeader(folder?.name ?: "", onBack, action = {
                Box(Modifier.testTag("folder-edit")) {
                    RoundIconButton(JbIcons.slidersHorizontal, stringResource(R.string.folder_edit), { vm.problem = null; sheet = FolderSheetKind.Edit }, size = 36.dp, enabled = online && folder != null)
                }
            })
        },
        onRefresh = vm::refresh,
    ) {
        if (!online) item { OfflineNote(readOnly = true) }
        folder?.filter?.let { f -> item { FilterChips(f, choices) } }
        val page = vm.page
        when {
            page == null && vm.loading -> item { LoadingNote() }
            page == null && vm.failed -> item { ErrorNote(vm::load) }
            page == null -> item { EmptyNote(stringResource(R.string.folder_offline_empty)) }
            else -> {
                val s = page.summary
                item {
                    StatStrip(
                        listOf(
                            Stat(stringResource(R.string.stat_trades), s.trades.toString(), tag = "folder-trades"),
                            Stat(stringResource(R.string.stat_win), s.winRate?.let { Format.pct(Format.dec(it)) } ?: "—"),
                            Stat(stringResource(R.string.stat_avg_r), Format.r(s.avgR), resultColor(Format.dec(s.avgR)?.signum())),
                            Stat(stringResource(R.string.stat_net), Format.r(s.netR), resultColor(Format.dec(s.netR)?.signum())),
                        ),
                    )
                }
                if (page.items.isEmpty()) item { EmptyNote(stringResource(R.string.trades_none_match)) }
                else item {
                    val byId = local.associateBy { it.id }
                    ListPanel {
                        page.items.forEachIndexed { i, t ->
                            // The phone's copy when it has one: it may be newer than the folder's last answer.
                            val trade = byId[t.id]?.body ?: t
                            if (i > 0) Divider()
                            Row(
                                Modifier.fillMaxWidth().clickable(role = Role.Button) { shell.openTrade(t.id) }.padding(vertical = 11.dp).testTag("folder-trade-${t.id}"),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("${trade.symbol} ${directionLabel(trade.direction)}", style = text(14, FontWeight.Medium))
                                    Text(listOfNotNull(Format.monthDay(trade.tradingDay), trade.setupName, trade.variantKey).joinToString(" · "), style = text(12, color = JbColors.sub))
                                }
                                if (trade.status == TradeDto.Status.open) Text(stringResource(R.string.trade_open), style = text(14, FontWeight.Medium, JbColors.sub))
                                else Text(Format.r(trade.realizedR), style = text(14, FontWeight.Medium, resultColor(trade.resultSign())))
                            }
                        }
                    }
                }
            }
        }
    }

    val f = folder
    val close = { sheet = null }
    when (sheet) {
        FolderSheetKind.Edit -> if (f != null) {
            val ids by vm.folderIds.collectAsStateWithLifecycle()
            FolderSheet(
                folder = f,
                choices = choices,
                today = LocalDate.now(vm.zone),
                busy = vm.busy,
                problem = vm.problem,
                onSave = { name, filter -> vm.save(f, name, filter, close) },
                onDismiss = close,
                onMove = vm::move,
                canMoveUp = moveFolder(ids, f.id, up = true) != null,
                canMoveDown = moveFolder(ids, f.id, up = false) != null,
                onDelete = { vm.problem = null; sheet = FolderSheetKind.Delete },
            )
        }
        FolderSheetKind.Delete -> if (f != null) {
            DeleteSheet(stringResource(R.string.folder_delete_title, f.name), vm.problem, vm.busy, onDelete = { vm.delete { close(); onBack() } }, onDismiss = close)
        }
        null -> {}
    }
}

/** The folder's saved filter in words: "Session: London", "All accounts", "Last 90 days". */
@Composable
private fun FilterChips(f: TradeFilterDto, choices: FolderChoices) {
    fun names(ids: List<String>?, lookup: Map<String, String>) = ids.orEmpty().map { lookup[it] ?: "—" }.joinToString(", ")
    val setupNames = choices.setups.associate { it.id to it.name }
    val variantNames = choices.setups.flatMap { s -> s.variants.map { it.id to "${s.name} ${it.key}" } }.toMap()
    val pairNames = choices.pairs.toMap()
    val chips = buildList {
        f.sessions?.takeIf { it.isNotEmpty() }?.let { s ->
            add(stringResource(R.string.folder_sessions, s.mapNotNull { sessionLabel(TradeDto.Session.entries.firstOrNull { e -> e.value == it.value }) }.joinToString(", ")))
        }
        f.setupIds?.takeIf { it.isNotEmpty() }?.let { add(stringResource(R.string.folder_setups, names(it, setupNames))) }
        f.variantIds?.takeIf { it.isNotEmpty() }?.let { add(stringResource(R.string.folder_variants, names(it, variantNames))) }
        f.instrumentIds?.takeIf { it.isNotEmpty() }?.let { add(stringResource(R.string.folder_pairs, names(it, pairNames))) }
        f.tagIds?.takeIf { it.isNotEmpty() }?.let { add(stringResource(R.string.folder_tags, names(it, choices.tags.associate { t -> t.id to t.name }))) }
        when (f.result) {
            TradeFilterDto.Result.win -> add(stringResource(R.string.filter_wins))
            TradeFilterDto.Result.loss -> add(stringResource(R.string.filter_losses))
            TradeFilterDto.Result.breakeven -> add(stringResource(R.string.filter_breakeven))
            TradeFilterDto.Result.open -> add(stringResource(R.string.filter_open))
            else -> {}
        }
        when (f.ruleBroken) {
            true -> add(stringResource(R.string.filter_rule_broken))
            false -> add(stringResource(R.string.folder_rules_followed))
            null -> {}
        }
        if (f.accountIds.isNullOrEmpty()) add(stringResource(R.string.all_accounts))
        else add(stringResource(R.string.folder_accounts, names(f.accountIds, choices.accounts.associate { it.id to it.name })))
        f.lastDays?.let { add(pluralStringResource(R.plurals.last_days, it.toInt(), it.toInt())) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        chips.forEach {
            Text(it, style = text(12), modifier = Modifier.background(JbColors.app, RoundedCornerShape(99.dp)).border(1.dp, JbColors.border, RoundedCornerShape(99.dp)).padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}
