package com.wisdomose.journalbuddy.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.MeDto
import com.wisdomose.journalbuddy.api.models.PutSettingsDto
import com.wisdomose.journalbuddy.api.models.SessionTimesDto
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.calc.Sessions
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.api.PasskeyBody
import com.wisdomose.journalbuddy.data.auth.AuthError
import com.wisdomose.journalbuddy.data.auth.AuthResult
import com.wisdomose.journalbuddy.data.db.Meta
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.BoxChip
import com.wisdomose.journalbuddy.ui.components.DangerButton
import com.wisdomose.journalbuddy.ui.components.FieldKind
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbDialog
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.LabeledField
import com.wisdomose.journalbuddy.ui.components.ListPanel
import com.wisdomose.journalbuddy.ui.components.ListRow
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.OptionRow
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.SearchBox
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.SwitchMark
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

class SettingsViewModel(c: AppContainer) : JournalViewModel(c) {
    val me = dao.metaFlow(Meta.ME).map { s -> s?.let { runCatching { JbJson.decodeFromString(MeDto.serializer(), it) }.getOrNull() } }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val unsynced = dao.unsyncedTradeCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    var passkeys by mutableStateOf<List<PasskeyBody>?>(null); private set
    var busy by mutableStateOf(false); private set
    var problem by mutableStateOf<Int?>(null)

    fun put(timezone: String? = null, unit: PutSettingsDto.DisplayUnit? = null, base: String? = null, monthlyReports: Boolean? = null, onDone: () -> Unit) {
        val current = settings.value ?: return
        busy = true
        problem = null
        viewModelScope.launch {
            when (val r = c.online.putSettings(current, timezone ?: current.timezone, unit, base ?: current.baseCurrency, monthlyReports ?: current.monthlyReports)) {
                is ActionResult.Ok -> onDone()
                ActionResult.Offline -> problem = R.string.offline_title
                is ActionResult.Failed -> problem = if (r.code == "version_conflict") R.string.changed_elsewhere else R.string.action_failed
            }
            busy = false
        }
    }

    fun loadPasskeys() {
        viewModelScope.launch { (c.auth.passkeys() as? AuthResult.Ok)?.let { passkeys = it.value } }
    }

    fun removePasskey(id: String) {
        viewModelScope.launch {
            if (c.auth.deletePasskey(id) is AuthResult.Ok) passkeys = passkeys?.filterNot { it.id == id }
            else problem = R.string.action_failed
        }
    }

    suspend fun unsyncedTrades(): List<TradeEntity> = c.journal.unsyncedTrades()

    /** Signs out and deletes everything of this user's on the phone, unsynced trades included. */
    fun signOut(onDone: () -> Unit) {
        viewModelScope.launch {
            c.auth.signOut()
            c.wipeJournal()
            onDone()
        }
    }

    var deleteNeedsPassword by mutableStateOf(false); private set
    var deleteProblem by mutableStateOf<Int?>(null); private set

    fun deleteAccount(password: String, onDone: () -> Unit) {
        busy = true
        deleteProblem = null
        viewModelScope.launch {
            when (val r = c.online.deleteAccount(password.takeIf { deleteNeedsPassword })) {
                is ActionResult.Ok -> {
                    c.session.clear()
                    c.wipeJournal()
                    onDone()
                }
                ActionResult.Offline -> deleteProblem = R.string.offline_title
                is ActionResult.Failed -> when (r.code) {
                    "session_not_fresh" -> deleteNeedsPassword = true
                    "wrong_password" -> { deleteNeedsPassword = true; deleteProblem = R.string.sign_in_wrong_title }
                    else -> deleteProblem = R.string.action_failed
                }
            }
            busy = false
        }
    }
}

private fun zoneCity(id: String) = id.substringAfterLast('/').replace('_', ' ')

/** `Mobile — Settings`. Display settings change online only (PLAN.md §9). */
@Composable
fun SettingsScreen(onBack: () -> Unit, onSecurity: () -> Unit, onChangePassword: () -> Unit) {
    val vm = containerViewModel { SettingsViewModel(it) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<String?>(null) }
    var signingOut by remember { mutableStateOf(false) }
    val s = settings
    AppScreen(header = { BackHeader(stringResource(R.string.more_settings), onBack) }) {
        if (!online) item { OfflineNote(readOnly = true) }
        item { SectionLabel(stringResource(R.string.settings_display)) }
        item {
            ListPanel {
                ListRow(stringResource(R.string.settings_time_zone), first = true, icon = JbIcons.globe, value = s?.timezone?.let(::zoneCity), enabled = online && s != null, onClick = { sheet = "zone" })
                ListRow(stringResource(R.string.settings_session_times), first = false, icon = JbIcons.clock, value = stringResource(R.string.settings_sessions_value), enabled = s != null, onClick = { sheet = "sessions" })
                ListRow(stringResource(R.string.settings_show_results), first = false, icon = JbIcons.ruler, value = s?.let { unitLabel(it.displayUnit) }, enabled = online && s != null, onClick = { sheet = "units" })
                ListRow(stringResource(R.string.settings_base_currency), first = false, icon = JbIcons.dollarSign, value = s?.baseCurrency, enabled = online && s != null, onClick = { sheet = "units" })
                // The monthly job's reports (PLAN.md §7, `monthlyReports`); no frame has it, so it is a row like the others.
                Box(Modifier.testTag("settings-monthly-reports")) {
                    ListRow(
                        stringResource(R.string.settings_monthly_reports), first = false, icon = JbIcons.fileChart, chevron = false,
                        enabled = online && s != null && !vm.busy,
                        onClick = { s?.let { vm.put(monthlyReports = !it.monthlyReports) { } } },
                        trailing = { SwitchMark(s?.monthlyReports == true) },
                    )
                }
            }
        }
        vm.problem?.let { p -> if (sheet == null) item { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(p)) } }
        item { SectionLabel(stringResource(R.string.settings_security)) }
        item {
            ListPanel {
                ListRow(stringResource(R.string.field_email), first = true, icon = JbIcons.mail, value = me?.email, onClick = onSecurity)
                ListRow(stringResource(R.string.settings_passkeys), first = false, icon = JbIcons.keyRound, onClick = onSecurity)
                ListRow(stringResource(R.string.change_password), first = false, icon = JbIcons.lock, enabled = online, onClick = onChangePassword)
                ListRow(stringResource(R.string.sign_out), first = false, icon = JbIcons.logOut, tint = JbColors.loss, chevron = false, onClick = { signingOut = true })
            }
        }
    }
    if (signingOut) SignOutFlow(vm, onDismiss = { signingOut = false })
    if (s == null) return
    when (sheet) {
        "zone" -> TimeZoneSheet(vm, s, onDismiss = { sheet = null })
        "sessions" -> SessionTimesSheet(s, onDismiss = { sheet = null })
        "units" -> UnitsSheet(vm, s, onDismiss = { sheet = null })
    }
}

@Composable
private fun unitLabel(u: SettingsDto.DisplayUnit) = stringResource(
    when (u) {
        SettingsDto.DisplayUnit.money -> R.string.unit_money_short
        SettingsDto.DisplayUnit.pips -> R.string.unit_pips_short
        else -> R.string.unit_r_short
    },
)

private val COMMON_ZONES = listOf("Africa/Lagos", "Europe/London", "America/New_York", "Asia/Tokyo", "UTC")

/** `Sheet — Time zone`. */
@Composable
private fun TimeZoneSheet(vm: SettingsViewModel, s: SettingsDto, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val zones = remember(query) {
        if (query.isBlank()) (listOf(s.timezone) + COMMON_ZONES).distinct()
        else ZoneId.getAvailableZoneIds().filter { it.contains(query.trim().replace(' ', '_'), ignoreCase = true) }.sorted().take(40)
    }
    JbSheet(stringResource(R.string.settings_time_zone), onDismiss) {
        SearchBox(query, { query = it }, stringResource(R.string.zone_search))
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        Column {
            zones.forEachIndexed { i, z ->
                val zone = ZoneId.of(z)
                val now = Instant.now()
                val name = zone.getDisplayName(TextStyle.SHORT, Locale.UK)
                val offset = zone.rules.getOffset(now).id.let { if (it == "Z") "UTC" else "UTC$it" }
                OptionRow(z, z == s.timezone, { vm.put(timezone = z, onDone = onDismiss) }, first = i == 0, sub = if (name == z) offset else "$name · $offset", radio = true)
            }
        }
        Text(stringResource(R.string.zone_note), style = text(12, color = JbColors.sub))
    }
}

/** `Sheet — Session times`: read-only; each session on its own city's clock, shown in the user's zone today. */
@Composable
private fun SessionTimesSheet(s: SettingsDto, onDismiss: () -> Unit) {
    JbSheet(stringResource(R.string.settings_session_times), onDismiss) {
        Text(stringResource(R.string.sessions_sub, s.timezone), style = text(13, color = JbColors.sub))
        Column {
            val home = mapOf(
                SessionTimesDto.Session.asia to Sessions.ASIA,
                SessionTimesDto.Session.london to Sessions.LONDON,
                SessionTimesDto.Session.new_york to Sessions.NEW_YORK,
            )
            s.sessionTimes.forEachIndexed { i, t ->
                if (i > 0) com.wisdomose.journalbuddy.ui.components.Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(when (t.session) {
                            SessionTimesDto.Session.asia -> R.string.session_asia
                            SessionTimesDto.Session.london -> R.string.session_london
                            SessionTimesDto.Session.new_york -> R.string.session_new_york
                            else -> R.string.session_overlap
                        }), style = text(15, FontWeight.Medium))
                        val h = home[t.session]
                        Text(
                            if (h != null) "${h.start}–${h.end} ${zoneCity(h.zone.id)}" else stringResource(R.string.session_overlap_sub),
                            style = text(12, color = JbColors.dim),
                        )
                    }
                    Text("${t.start} – ${t.end}", style = text(15, FontWeight.Medium))
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(JbColors.infoBg, RoundedCornerShape(10.dp)).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LucideIcon(JbIcons.clock, JbColors.sub, 16.dp)
            Text(stringResource(R.string.sessions_note), style = text(13, color = JbColors.sub), modifier = Modifier.weight(1f))
        }
    }
}

private val BASES = listOf("USD", "GBP", "EUR", "NGN")

/** `Sheet — Show results in`, with the base currency under it. */
@Composable
private fun UnitsSheet(vm: SettingsViewModel, s: SettingsDto, onDismiss: () -> Unit) {
    JbSheet(stringResource(R.string.settings_show_results), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        Column {
            listOf(
                Triple(PutSettingsDto.DisplayUnit.r, R.string.unit_r, R.string.unit_r_sub),
                Triple(PutSettingsDto.DisplayUnit.money, R.string.unit_money, R.string.unit_money_sub),
                Triple(PutSettingsDto.DisplayUnit.pips, R.string.unit_pips, R.string.unit_pips_sub),
            ).forEachIndexed { i, (u, title, sub) ->
                OptionRow(stringResource(title), s.displayUnit.value == u.value, { vm.put(unit = u, onDone = {}) }, first = i == 0, sub = stringResource(sub), radio = true)
            }
        }
        SectionLabel(stringResource(R.string.settings_base_currency), indent = 0.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BASES.forEach { b -> BoxChip(b, s.baseCurrency == b, { vm.put(base = b, onDone = {}) }, Modifier.weight(1f)) }
        }
    }
}

/** `Mobile — Account & security`. */
@Composable
fun SecurityScreen(onBack: () -> Unit, onChangePassword: () -> Unit) {
    val vm = containerViewModel { SettingsViewModel(it) }
    val shell = LocalShell.current
    val me by vm.me.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val unsynced by vm.unsynced.collectAsStateWithLifecycle()
    var signingOut by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(online) { if (online) vm.loadPasskeys() }
    AppScreen(header = { BackHeader(stringResource(R.string.security_title), onBack) }) {
        if (!online) item { OfflineNote(readOnly = true) }
        vm.problem?.let { p -> item { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(p)) } }
        item { SectionLabel(stringResource(R.string.security_sign_in)) }
        item {
            ListPanel {
                ListRow(stringResource(R.string.field_email), first = true, icon = JbIcons.mail, sub = me?.email, chevron = false, trailing = {
                    if (me?.emailVerified == true) {
                        Text(
                            stringResource(R.string.verified), style = text(11, FontWeight.Medium, JbColors.gain),
                            modifier = Modifier.background(JbColors.okBg, RoundedCornerShape(99.dp)).border(1.dp, JbColors.border, RoundedCornerShape(99.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                })
                ListRow(stringResource(R.string.change_password), first = false, icon = JbIcons.lock, enabled = online, onClick = onChangePassword)
            }
        }
        val keys = vm.passkeys
        item { SectionLabel(if (keys != null) stringResource(R.string.passkeys_count, keys.size) else stringResource(R.string.settings_passkeys)) }
        item {
            ListPanel {
                keys.orEmpty().forEachIndexed { i, k ->
                    ListRow(
                        k.name ?: stringResource(R.string.passkey_unnamed), first = i == 0, icon = JbIcons.smartphone,
                        sub = k.createdAt?.let { stringResource(R.string.passkey_added_on, Format.date(it, vm.zone)) }, chevron = false,
                        trailing = { SmallButton(stringResource(R.string.remove), { vm.removePasskey(k.id) }, enabled = online) },
                    )
                }
                ListRow(stringResource(R.string.passkey_add_button), first = keys.isNullOrEmpty(), icon = JbIcons.plus, chevron = false, enabled = online, onClick = shell.addPasskey)
            }
        }
        item { SectionLabel(stringResource(R.string.security_session)) }
        item {
            ListPanel {
                ListRow(
                    stringResource(R.string.sign_out), first = true, icon = JbIcons.logOut, chevron = false,
                    sub = if (unsynced > 0) pluralStringResource(R.plurals.not_synced_yet, unsynced, unsynced) else null,
                    onClick = { signingOut = true },
                )
            }
        }
        item {
            ListPanel {
                ListRow(stringResource(R.string.delete_account), first = true, icon = JbIcons.trash2, tint = JbColors.loss, sub = stringResource(R.string.delete_account_sub), chevron = false, enabled = online, onClick = { deleting = true })
            }
        }
    }
    if (signingOut) SignOutFlow(vm, onDismiss = { signingOut = false })
    if (deleting) DeleteAccountDialog(vm, onDismiss = { deleting = false })
}

/** Sign out; with trades only on this phone, `Mobile — Sign out · Unsynced trades` first. */
@Composable
private fun SignOutFlow(vm: SettingsViewModel, onDismiss: () -> Unit) {
    val shell = LocalShell.current
    var unsynced by remember { mutableStateOf<List<TradeEntity>?>(null) }
    LaunchedEffect(Unit) {
        val list = vm.unsyncedTrades()
        if (list.isEmpty()) vm.signOut(shell.signedOut) else unsynced = list
    }
    val list = unsynced ?: return
    JbDialog(
        onDismiss = onDismiss, icon = JbIcons.cloudOff, iconTint = JbColors.warnInk, iconBackground = JbColors.warnBg,
        title = pluralStringResource(R.plurals.unsynced_title, list.size, list.size), body = stringResource(R.string.unsynced_body),
    ) {
        Column(Modifier.fillMaxWidth().background(JbColors.rail, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            list.take(6).forEach { t ->
                Text("${t.body.symbol} ${com.wisdomose.journalbuddy.ui.main.directionLabel(t.body.direction)} · ${Format.day(t.tradingDay)} ${Format.time(t.body.openedAt, vm.zone)}", style = text(13))
            }
        }
        PrimaryButton(stringResource(R.string.keep_signed_in), onClick = onDismiss)
        DangerButton(stringResource(R.string.sign_out_delete), onClick = { vm.signOut(shell.signedOut) })
    }
}

/** `Mobile — Delete account · Confirm`. Asks for the password when the session is too old to delete without it. */
@Composable
private fun DeleteAccountDialog(vm: SettingsViewModel, onDismiss: () -> Unit) {
    val shell = LocalShell.current
    var typed by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val word = stringResource(R.string.delete_word)
    JbDialog(
        onDismiss = onDismiss, icon = JbIcons.trash2, iconTint = JbColors.loss, iconBackground = JbColors.errBg,
        title = stringResource(R.string.delete_account_title), body = stringResource(R.string.delete_account_body),
    ) {
        InputField(typed, { typed = it }, label = stringResource(R.string.delete_type, word), tag = "delete-confirm", size = 15)
        if (vm.deleteNeedsPassword) LabeledField(stringResource(R.string.field_password), password, { password = it }, kind = FieldKind.Password)
        vm.deleteProblem?.let { Text(stringResource(it), style = text(13, color = JbColors.loss)) }
        DangerButton(stringResource(R.string.delete_account), onClick = { vm.deleteAccount(password) { shell.signedOut() } }, enabled = typed.trim() == word && (!vm.deleteNeedsPassword || password.isNotEmpty()), busy = vm.busy)
        SecondaryButton(stringResource(R.string.cancel), onClick = onDismiss)
    }
}

class ChangePasswordViewModel(c: AppContainer) : JournalViewModel(c) {
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<AuthError?>(null); private set
    var done by mutableStateOf(false); private set

    fun save(current: String, new: String) {
        busy = true
        error = null
        viewModelScope.launch {
            when (val r = c.auth.changePassword(current, new)) {
                is AuthResult.Ok -> done = true
                is AuthResult.Failed -> error = r.error
            }
            busy = false
        }
    }
}

/** Change password: no frame of its own; the sign-in screens' fields on a settings page. */
@Composable
fun ChangePasswordScreen(onBack: () -> Unit) {
    val vm = containerViewModel { ChangePasswordViewModel(it) }
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    AppScreen(header = { BackHeader(stringResource(R.string.change_password), onBack) }) {
        item {
            Column(Modifier.fillMaxWidth().background(JbColors.app, RoundedCornerShape(14.dp)).border(1.dp, JbColors.border, RoundedCornerShape(14.dp)).padding(14.dp)) {
                if (vm.done) {
                    Banner(BannerKind.Ok, JbIcons.circleCheck, stringResource(R.string.new_password_done_title))
                    return@Column
                }
                vm.error?.let {
                    Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(when (it) {
                        AuthError.WrongPassword -> R.string.password_wrong_current
                        AuthError.Offline -> R.string.offline_title
                        AuthError.PasswordTooShort -> R.string.error_password_too_short
                        else -> R.string.action_failed
                    }))
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 12.dp))
                }
                LabeledField(stringResource(R.string.field_current_password), current, { current = it }, kind = FieldKind.Password)
                LabeledField(stringResource(R.string.field_new_password), new, { new = it }, kind = FieldKind.Password, error = if (new.isNotEmpty() && new.length < 10) stringResource(R.string.error_password_too_short) else null)
                LabeledField(stringResource(R.string.field_confirm_password), confirm, { confirm = it }, kind = FieldKind.Password, error = if (confirm.isNotEmpty() && confirm != new) stringResource(R.string.new_password_mismatch) else null)
                PrimaryButton(stringResource(R.string.new_password_save), onClick = { vm.save(current, new) }, enabled = current.isNotEmpty() && new.length >= 10 && confirm == new, busy = vm.busy, modifier = Modifier.testTag("password-save"))
            }
        }
    }
}
