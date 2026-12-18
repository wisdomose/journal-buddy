package com.wisdomose.journalbuddy.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.FolderDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.TagDto
import com.wisdomose.journalbuddy.api.models.TradeFilterDto
import com.wisdomose.journalbuddy.data.db.JournalDao
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.main.sessionLabel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.trades.ChipSection
import com.wisdomose.journalbuddy.ui.trades.FILTER_SESSIONS
import com.wisdomose.journalbuddy.ui.trades.toggle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

/** What a folder's filter can pick from: the journal on the phone, and its trades for the count. */
data class FolderChoices(
    val setups: List<SetupDto> = emptyList(),
    val accounts: List<AccountDto> = emptyList(),
    val tags: List<TagDto> = emptyList(),
    val trades: List<TradeEntity> = emptyList(),
) {
    /** The pairs traded, by symbol: the reference list is far longer than anyone's journal. */
    val pairs: List<Pair<String, String>> = trades.map { it.instrumentId to it.body.symbol }.distinctBy { it.first }.sortedBy { it.second }

    companion object {
        fun flow(dao: JournalDao, scope: CoroutineScope): StateFlow<FolderChoices> =
            combine(dao.setups(), dao.accounts(), dao.tags(), dao.trades()) { s, a, t, tr ->
                FolderChoices(s.map { it.body }, a.map { it.body }, t.map { it.body }, tr)
            }.stateIn(scope, SharingStarted.Eagerly, FolderChoices())
    }
}

/**
 * Creating a folder (More's "Create folder") or editing one (the folder's filter button): its name and
 * `Sheet — Filter trades` widened to everything a folder saves. A folder keeps "last N days" rather than
 * fixed dates, so the date row is a choice of periods. Editing adds moving it in the list and deleting it.
 */
@Composable
fun FolderSheet(
    folder: FolderDto?,
    choices: FolderChoices,
    today: LocalDate,
    busy: Boolean,
    problem: Int?,
    onSave: (String, FolderFilter) -> Unit,
    onDismiss: () -> Unit,
    onMove: ((up: Boolean) -> Unit)? = null,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onDelete: (() -> Unit)? = null,
) {
    val initial = remember(folder?.id) { FolderFilter.of(folder?.filter) }
    var name by remember(folder?.id) { mutableStateOf(folder?.name.orEmpty()) }
    var f by remember(folder?.id) { mutableStateOf(initial) }
    JbSheet(
        stringResource(if (folder == null) R.string.folder_create else R.string.folder_edit),
        onDismiss,
        headerAction = {
            Text(stringResource(R.string.reset), style = text(14, FontWeight.Medium, JbColors.sub), modifier = Modifier.clickable(role = Role.Button) { f = FolderFilter() })
        },
    ) {
        problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        InputField(name, { name = it }, label = stringResource(R.string.folder_name), placeholder = stringResource(R.string.folder_name_placeholder), tag = "folder-name")

        SectionLabel(stringResource(R.string.filter_result), indent = 0.dp)
        Segmented(
            listOf(
                null to stringResource(R.string.filter_all),
                TradeFilterDto.Result.win to stringResource(R.string.filter_wins),
                TradeFilterDto.Result.loss to stringResource(R.string.filter_losses),
                TradeFilterDto.Result.breakeven to stringResource(R.string.filter_breakeven),
                TradeFilterDto.Result.open to stringResource(R.string.filter_open),
            ),
            f.result, { f = f.copy(result = it) }, size = 12,
        )
        SectionLabel(stringResource(R.string.filter_rules), indent = 0.dp)
        Segmented(
            listOf(
                RuleFilter.Any to stringResource(R.string.filter_any),
                RuleFilter.Broken to stringResource(R.string.filter_broken),
                RuleFilter.Followed to stringResource(R.string.filter_followed),
            ),
            f.rules, { f = f.copy(rules = it) },
        )
        ChipSection(stringResource(R.string.filter_session), FILTER_SESSIONS.map { it to sessionLabel(it)!! }, f.sessions, "folder-session") { f = f.copy(sessions = f.sessions.toggle(it)) }
        val setups = choices.setups.filter { !it.archived || it.id in f.setupIds }
        ChipSection(stringResource(R.string.filter_setup), setups.map { it.id to it.name }, f.setupIds, "folder-setup") { f = f.toggleSetup(it, choices.setups) }
        val chosen = choices.setups.filter { it.id in f.setupIds }
        val variants = chosen.flatMap { s -> s.variants.map { v -> v.id to (if (chosen.size > 1) "${s.name} ${v.key}" else "${v.key} · ${v.name}") } }
        if (variants.size > chosen.size) {
            ChipSection(stringResource(R.string.filter_variant), variants, f.variantIds, "folder-variant") { f = f.copy(variantIds = f.variantIds.toggle(it)) }
        }
        ChipSection(stringResource(R.string.filter_pair), choices.pairs, f.instrumentIds, "folder-pair") { f = f.copy(instrumentIds = f.instrumentIds.toggle(it)) }
        ChipSection(stringResource(R.string.filter_tag), choices.tags.map { it.id to it.name }, f.tagIds, "folder-tag") { f = f.copy(tagIds = f.tagIds.toggle(it)) }
        val accounts = choices.accounts.filter { !it.archived || it.id in f.accountIds }
        if (accounts.size > 1 || f.accountIds.isNotEmpty()) {
            ChipSection(stringResource(R.string.filter_account), accounts.map { it.id to it.name }, f.accountIds, "folder-account") { f = f.copy(accountIds = f.accountIds.toggle(it)) }
        }
        val periods = (listOf<Int?>(null) + (FolderFilter.LAST_DAYS + listOfNotNull(f.lastDays, initial.lastDays)).distinct().sorted())
        ChipSection(
            stringResource(R.string.filter_date),
            periods.map { it to (if (it == null) stringResource(R.string.range_all_time) else pluralStringResource(R.plurals.last_days, it, it)) },
            setOf(f.lastDays),
            "folder-days",
        ) { f = f.copy(lastDays = it) }

        val n = choices.trades.count { f.matches(it, today) }
        Text(pluralStringResource(R.plurals.trades_count, n, n), style = text(13, color = JbColors.sub), modifier = Modifier.testTag("folder-count"))
        PrimaryButton(
            stringResource(if (folder == null) R.string.folder_create else R.string.save),
            onClick = { onSave(name, f) },
            enabled = name.isNotBlank() && (folder == null || name.trim() != folder.name || f != initial),
            busy = busy,
            modifier = Modifier.testTag("folder-save"),
        )
        if (onMove != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton(stringResource(R.string.rule_move_up), { onMove(true) }, enabled = !busy && canMoveUp, icon = JbIcons.arrowUp, modifier = Modifier.weight(1f).testTag("folder-up"))
                SmallButton(stringResource(R.string.rule_move_down), { onMove(false) }, enabled = !busy && canMoveDown, icon = JbIcons.arrowDown, modifier = Modifier.weight(1f).testTag("folder-down"))
            }
        }
        if (onDelete != null) SecondaryButton(stringResource(R.string.folder_delete), onClick = onDelete, enabled = !busy, modifier = Modifier.testTag("folder-delete"))
    }
}
