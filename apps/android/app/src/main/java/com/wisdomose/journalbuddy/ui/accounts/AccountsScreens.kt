package com.wisdomose.journalbuddy.ui.accounts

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
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.TransactionDto
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.BoxChip
import com.wisdomose.journalbuddy.ui.components.DangerButton
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.GreyBox
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.ListPanel
import com.wisdomose.journalbuddy.ui.components.ListRow
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.PickerField
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.log.AmountInput
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** An online-only change in flight: busy, then done or a message. */
abstract class OnlineFormViewModel(c: AppContainer) : JournalViewModel(c) {
    var busy by mutableStateOf(false); protected set
    var problem by mutableStateOf<Int?>(null)

    protected fun <T> run(action: suspend () -> ActionResult<T>, onOk: (T) -> Unit) {
        busy = true
        problem = null
        viewModelScope.launch {
            when (val r = action()) {
                is ActionResult.Ok -> onOk(r.value)
                ActionResult.Offline -> problem = R.string.offline_title
                is ActionResult.Failed -> problem = if (r.code == "version_conflict") R.string.changed_elsewhere else R.string.action_failed
            }
            busy = false
        }
    }
}

class AccountsViewModel(c: AppContainer) : OnlineFormViewModel(c) {
    val accounts = dao.accounts().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun create(name: String, currency: String, balance: String, onDone: (String) -> Unit) = run({ c.online.createAccount(name, currency, balance) }, onDone)
}

private val CURRENCIES = listOf("USD", "EUR", "GBP", "NGN")

private fun String.decimal(): BigDecimal? = trim().replace(",", "").takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it) }.getOrNull() }

/** `Mobile — Accounts`. */
@Composable
fun AccountsScreen(onBack: () -> Unit, onAccount: (String) -> Unit) {
    val vm = containerViewModel { AccountsViewModel(it) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    AppScreen(header = { BackHeader(stringResource(R.string.more_accounts), onBack) }, onRefresh = vm::refresh) {
        if (!online) item { OfflineNote(readOnly = true) }
        val list = accounts
        when {
            list == null -> item { LoadingNote() }
            list.isEmpty() -> item { EmptyNote(stringResource(R.string.accounts_empty)) }
            else -> list.forEach { a -> item(key = a.id) { AccountCard(a) { onAccount(a.id) } } }
        }
        item { SectionLabel(stringResource(R.string.accounts_add_from)) }
        item {
            ListPanel {
                ListRow(
                    stringResource(R.string.accounts_new_manual), first = true, icon = JbIcons.plus, sub = stringResource(R.string.accounts_new_manual_sub),
                    enabled = online, onClick = { creating = true },
                )
            }
        }
    }
    if (creating) NewAccountSheet(vm, onDone = { creating = false; onAccount(it) }, onDismiss = { creating = false })
}

@Composable
private fun AccountCard(a: AccountDto, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().background(JbColors.app, shape).border(1.dp, JbColors.border, shape).clickable(role = Role.Button, onClick = onClick).padding(14.dp).testTag("account-${a.name}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).background(JbColors.tint, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { LucideIcon(JbIcons.wallet, JbColors.text, 18.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(a.name, style = text(14, FontWeight.Medium))
            Text(accountSub(a), style = text(12, color = JbColors.sub))
        }
        Text(Format.money(a.equity, a.accountCurrency, 0), style = text(14, FontWeight.Medium))
    }
}

@Composable
private fun accountSub(a: AccountDto) = listOfNotNull(a.platform, a.accountCurrency, stringResource(if (a.source == AccountDto.Source.manual) R.string.source_manual else R.string.source_import)).joinToString(" · ")

/** A new manual account: name, currency, starting balance (no frame; built from the sheet parts). */
@Composable
private fun NewAccountSheet(vm: AccountsViewModel, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("USD") }
    var balance by remember { mutableStateOf("") }
    JbSheet(stringResource(R.string.accounts_new_manual), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        InputField(name, { name = it }, label = stringResource(R.string.account_name), placeholder = stringResource(R.string.account_name_placeholder), tag = "account-name")
        SectionLabel(stringResource(R.string.account_currency), Modifier.padding(start = 0.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CURRENCIES.forEach { c -> BoxChip(c, currency == c, { currency = c }, Modifier.weight(1f)) }
        }
        AmountInput(balance, { balance = it }, currency, stringResource(R.string.starting_balance))
        PrimaryButton(
            stringResource(R.string.account_create), onClick = { vm.create(name, currency, balance.decimal()!!.toPlainString(), onDone) },
            enabled = name.isNotBlank() && balance.decimal()?.let { it.signum() >= 0 } == true, busy = vm.busy, modifier = Modifier.testTag("account-create"),
        )
    }
}

class AccountDetailViewModel(c: AppContainer, id: String) : OnlineFormViewModel(c) {
    val account = dao.account(id).map { it?.body }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val transactions = dao.transactions(id).map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setStart(a: AccountDto, amount: String, onDone: () -> Unit) = run({ c.online.setStartingBalance(a.id, amount, a.version) }) { onDone() }
    fun add(a: AccountDto, deposit: Boolean, amount: String, at: String, note: String, onDone: () -> Unit) = run({ c.online.addTransaction(a.id, deposit, amount, at, note) }) { onDone() }
    fun remove(a: AccountDto, tx: TransactionDto, onDone: () -> Unit) = run({ c.online.removeTransaction(a.id, tx.id) }) { onDone() }
}

/** `Mobile — Account`: equity and how it is made up, deposits and withdrawals. Changes need a connection. */
@Composable
fun AccountDetailScreen(id: String, onBack: () -> Unit) {
    val vm = containerViewModel(key = "account-$id") { AccountDetailViewModel(it, id) }
    val account by vm.account.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    var editStart by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<TransactionDto?>(null) }
    val a = account
    AppScreen(header = { BackHeader(a?.name ?: "", onBack, sub = a?.let { accountSub(it) }) }, onRefresh = vm::refresh) {
        if (a == null) { item { LoadingNote() }; return@AppScreen }
        if (!online) item { OfflineNote(readOnly = true) }
        val ccy = a.accountCurrency
        item {
            Panel(padding = androidx.compose.foundation.layout.PaddingValues(18.dp), spacing = 14.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.equity), style = text(13, color = JbColors.sub))
                    Text(Format.money(a.equity, ccy), style = text(32, FontWeight.Medium), modifier = Modifier.testTag("account-equity"))
                }
                Column {
                    Divider()
                    BreakdownLine(stringResource(R.string.starting_balance), Format.money(a.startingBalance, ccy), JbColors.text, first = true) {
                        SmallButton(stringResource(R.string.edit), { editStart = true }, enabled = online)
                    }
                    BreakdownLine(stringResource(R.string.closed_net), Format.money(a.closedNet, ccy, signed = true), com.wisdomose.journalbuddy.ui.components.resultColor(Format.dec(a.closedNet)?.signum()))
                    BreakdownLine(stringResource(R.string.deposits), Format.money(a.deposits, ccy, signed = true), if (Format.dec(a.deposits)?.signum() == 1) JbColors.gain else JbColors.text)
                    BreakdownLine(stringResource(R.string.withdrawals), Format.money(Format.dec(a.withdrawals)?.negate(), ccy, signed = true), if (Format.dec(a.withdrawals)?.signum() == 1) JbColors.loss else JbColors.text)
                }
                Text(stringResource(R.string.equity_formula), style = text(12, color = JbColors.dim))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.deposits_withdrawals).uppercase(), style = text(11, FontWeight.Medium, JbColors.dim), modifier = Modifier.weight(1f))
                SmallButton(stringResource(R.string.add), { adding = true }, enabled = online, filled = true, icon = JbIcons.plus, modifier = Modifier.testTag("tx-add"))
            }
        }
        item {
            if (txs.isEmpty()) Panel { Text(stringResource(R.string.no_transactions), style = text(13, color = JbColors.dim)) }
            else ListPanel {
                txs.forEachIndexed { i, tx ->
                    if (i > 0) Divider()
                    val deposit = tx.kind == TransactionDto.Kind.deposit
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).background(if (deposit) JbColors.okBg else JbColors.infoBg, CircleShape), contentAlignment = Alignment.Center) {
                            LucideIcon(if (deposit) JbIcons.arrowDownLeft else JbIcons.arrowUpRight, if (deposit) JbColors.gain else JbColors.sub, 16.dp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${stringResource(if (deposit) R.string.deposit else R.string.withdrawal)} · ${Format.date(tx.at, vm.zone)}", style = text(14, FontWeight.Medium))
                            if (!tx.note.isNullOrBlank()) Text(tx.note!!, style = text(12, color = JbColors.dim))
                        }
                        Text(Format.money(BigDecimal(tx.amount).let { if (deposit) it else it.negate() }, ccy, signed = true), style = text(14, FontWeight.Medium, if (deposit) JbColors.gain else JbColors.loss))
                        LucideIcon(JbIcons.trash2, JbColors.dim, 18.dp, stringResource(R.string.remove), Modifier.clickable(enabled = online, role = Role.Button) { removing = tx })
                    }
                }
            }
        }
        item { Text(stringResource(R.string.transactions_note), style = text(12, color = JbColors.dim), modifier = Modifier.padding(horizontal = 4.dp)) }
    }
    if (a == null) return
    if (editStart) StartingBalanceSheet(vm, a, onDismiss = { editStart = false })
    if (adding) AddTransactionSheet(vm, a, onDismiss = { adding = false })
    removing?.let { tx -> RemoveTransactionSheet(vm, a, tx, onDismiss = { removing = null }) }
}

@Composable
private fun BreakdownLine(label: String, value: String, color: androidx.compose.ui.graphics.Color, first: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    if (!first) Divider()
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = text(14, color = JbColors.sub), modifier = Modifier.weight(1f))
        Text(value, style = text(14, FontWeight.Medium, color))
        trailing?.invoke()
    }
}

/** `Sheet — Starting balance`. */
@Composable
private fun StartingBalanceSheet(vm: AccountDetailViewModel, a: AccountDto, onDismiss: () -> Unit) {
    var amount by remember { mutableStateOf(BigDecimal(a.startingBalance).setScale(2).toPlainString()) }
    JbSheet(stringResource(R.string.starting_balance), onDismiss) {
        Text(stringResource(R.string.starting_balance_note), style = text(13, color = JbColors.sub))
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        AmountInput(amount, { amount = it }, a.accountCurrency, stringResource(R.string.amount))
        Text(stringResource(R.string.starting_balance_effect), style = text(13, color = JbColors.sub))
        PrimaryButton(stringResource(R.string.save), onClick = { vm.setStart(a, amount.decimal()!!.toPlainString(), onDismiss) }, enabled = amount.decimal()?.let { it.signum() >= 0 } == true, busy = vm.busy)
    }
}

/** `Sheet — Add deposit or withdrawal`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddTransactionSheet(vm: AccountDetailViewModel, a: AccountDto, onDismiss: () -> Unit) {
    var deposit by remember { mutableStateOf(true) }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now(vm.zone)) }
    var note by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    val value = amount.decimal()?.takeIf { it.signum() > 0 }
    JbSheet(stringResource(R.string.add_to_account, a.name), onDismiss) {
        Segmented(listOf(true to stringResource(R.string.deposit), false to stringResource(R.string.withdrawal)), deposit, { deposit = it })
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        AmountInput(amount, { amount = it }, a.accountCurrency, stringResource(R.string.amount))
        PickerField(Format.date(date), { picking = true }, label = stringResource(R.string.date), icon = JbIcons.calendar)
        InputField(note, { note = it }, label = stringResource(R.string.note_optional), placeholder = stringResource(if (deposit) R.string.deposit_note_placeholder else R.string.withdrawal_note_placeholder), size = 15)
        if (value != null) {
            val equity = BigDecimal(a.equity)
            val after = if (deposit) equity.add(value) else equity.subtract(value)
            Text(stringResource(R.string.equity_goes, Format.money(equity, a.accountCurrency), Format.money(after, a.accountCurrency)), style = text(13, color = JbColors.sub))
        }
        PrimaryButton(
            stringResource(if (deposit) R.string.add_deposit else R.string.add_withdrawal),
            onClick = {
                val at = date.atTime(if (date == LocalDate.now(vm.zone)) LocalTime.now(vm.zone) else LocalTime.NOON).atZone(vm.zone).toInstant().truncatedTo(ChronoUnit.MILLIS)
                vm.add(a, deposit, value!!.toPlainString(), at.toString(), note, onDismiss)
            },
            enabled = value != null, busy = vm.busy, modifier = Modifier.testTag("tx-save"),
        )
    }
    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }; picking = false }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
}

/** `Sheet — Remove withdrawal` (and deposit). */
@Composable
private fun RemoveTransactionSheet(vm: AccountDetailViewModel, a: AccountDto, tx: TransactionDto, onDismiss: () -> Unit) {
    val deposit = tx.kind == TransactionDto.Kind.deposit
    val amount = BigDecimal(tx.amount)
    JbSheet(stringResource(if (deposit) R.string.remove_deposit_title else R.string.remove_withdrawal_title), onDismiss) {
        GreyBox {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${stringResource(if (deposit) R.string.deposit else R.string.withdrawal)} · ${Format.date(tx.at, vm.zone)}", style = text(14, FontWeight.Medium), modifier = Modifier.weight(1f))
                Text(Format.money(if (deposit) amount else amount.negate(), a.accountCurrency, signed = true), style = text(14, FontWeight.Medium, if (deposit) JbColors.gain else JbColors.loss))
            }
        }
        val after = BigDecimal(a.equity).let { if (deposit) it.subtract(amount) else it.add(amount) }
        Text(stringResource(R.string.remove_tx_effect, Format.money(after, a.accountCurrency)), style = text(13, color = JbColors.sub))
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        DangerButton(stringResource(R.string.remove), onClick = { vm.remove(a, tx, onDismiss) }, busy = vm.busy)
        SecondaryButton(stringResource(R.string.keep_it), onClick = onDismiss)
    }
}
