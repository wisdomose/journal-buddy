package com.wisdomose.journalbuddy.ui.main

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.sync.SyncStatus
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.NotSyncedMarker
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZoneId

/** What every signed-in screen's model has: the connection, the sync, the user's settings and zone. */
abstract class JournalViewModel(protected val c: AppContainer) : ViewModel() {
    protected val dao = c.database.dao()
    val online: StateFlow<Boolean> = c.network.online
    val sync: StateFlow<SyncStatus> = c.syncer.status
    val settings: StateFlow<SettingsDto?> = dao.settings().map { it?.body }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val zone: ZoneId get() = settings.value?.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.of("Africa/Lagos")

    /** Pull to refresh: a sync, and whatever the screen loads from the server. */
    open fun refresh() {
        viewModelScope.launch {
            c.syncer.syncNow()
            c.syncer.kick()
        }
    }
}

@Composable
fun sessionLabel(session: TradeDto.Session?): String? = when (session) {
    TradeDto.Session.asia -> stringResource(R.string.session_asia)
    TradeDto.Session.london -> stringResource(R.string.session_london)
    TradeDto.Session.new_york -> stringResource(R.string.session_new_york)
    TradeDto.Session.overlap -> stringResource(R.string.session_overlap)
    else -> null
}

@Composable
fun directionLabel(direction: TradeDto.Direction): String =
    stringResource(if (direction == TradeDto.Direction.short) R.string.direction_short else R.string.direction_long)

/** "London · Breakout". */
@Composable
fun tradeContext(trade: TradeDto): String =
    listOfNotNull(sessionLabel(trade.session), trade.setupName ?: stringResource(R.string.no_setup)).joinToString(" · ")

fun TradeDto.resultSign(): Int? = Format.dec(realizedR)?.signum() ?: Format.dec(netPnl)?.signum()

/**
 * A trade in a list (`Trade EURUSD` in the Trades frame): direction box 32, symbol 14/500 with the rule-broken
 * mark, session · setup 12 dim, and on the right R 14/500 and money 12 dim. Open trades say so.
 */
@Composable
fun TradeRow(trade: TradeEntity, first: Boolean, onClick: () -> Unit) {
    val t = trade.body
    if (!first) Divider()
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp).testTag("trade-${t.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).background(JbColors.tint, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            LucideIcon(if (t.direction == TradeDto.Direction.short) JbIcons.arrowDownRight else JbIcons.arrowUpRight, JbColors.text, 15.dp, directionLabel(t.direction))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t.symbol, style = text(14, FontWeight.Medium))
                if (trade.ruleBroken) LucideIcon(JbIcons.circleAlert, JbColors.loss, 13.dp, stringResource(R.string.rule_broken))
            }
            Text(tradeContext(t), style = text(12, color = JbColors.dim))
            if (trade.sync != SyncState.Synced) NotSyncedMarker(failed = trade.sync == SyncState.Failed)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            if (t.status == TradeDto.Status.open) {
                Text(stringResource(R.string.trade_open), style = text(14, FontWeight.Medium, JbColors.sub))
            } else {
                Text(Format.r(t.realizedR), style = text(14, FontWeight.Medium, resultColor(t.resultSign())))
                if (t.netPnl != null) Text(Format.money(t.netPnl, t.accountCurrency, 0, signed = true), style = text(12, color = JbColors.dim))
            }
        }
    }
}

/** The account chooser's pill on Home and in Log trade. */
@Composable
fun AccountPill(name: String, onClick: () -> Unit, size: Int = 13, modifier: Modifier = Modifier) {
    Row(
        modifier.background(if (size < 13) JbColors.tint else JbColors.app, RoundedCornerShape(999.dp))
            .border(1.dp, JbColors.border, RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (size < 13) 9.dp else 12.dp, vertical = if (size < 13) 5.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(if (size < 13) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = text(size, if (size < 13) FontWeight.Normal else FontWeight.Medium))
        LucideIcon(JbIcons.chevronDown, JbColors.dim, if (size < 13) 12.dp else 13.dp)
    }
}
