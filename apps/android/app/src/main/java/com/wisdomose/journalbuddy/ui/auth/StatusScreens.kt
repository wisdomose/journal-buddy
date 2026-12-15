package com.wisdomose.journalbuddy.ui.auth

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.data.auth.AuthRepository
import com.wisdomose.journalbuddy.data.auth.AuthResult
import com.wisdomose.journalbuddy.data.auth.LinkStatus
import com.wisdomose.journalbuddy.links.EmailLink
import com.wisdomose.journalbuddy.passkey.PasskeyManager
import com.wisdomose.journalbuddy.passkey.PasskeyOutcome
import com.wisdomose.journalbuddy.ui.components.CenteredPage
import com.wisdomose.journalbuddy.ui.components.CenteredStatus
import com.wisdomose.journalbuddy.ui.components.Gap
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.Wordmark
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.theme.JbShapes
import com.wisdomose.journalbuddy.ui.theme.JbType
import kotlinx.coroutines.launch

// ---- Email link · Checking / Expired / Already used ----

enum class LinkScreenState { Checking, Expired, Used, Offline }

class EmailLinkViewModel(private val auth: AuthRepository) : ViewModel() {
    var state by mutableStateOf(LinkScreenState.Checking); private set
    var resending by mutableStateOf(false); private set

    fun check(link: EmailLink, onValid: () -> Unit) {
        state = LinkScreenState.Checking
        viewModelScope.launch {
            when (val r = auth.checkLink(link.kind, link.email, link.code)) {
                is AuthResult.Ok -> when (r.value) {
                    LinkStatus.Valid -> onValid()
                    LinkStatus.Used -> state = LinkScreenState.Used
                    LinkStatus.Expired -> state = LinkScreenState.Expired
                }
                is AuthResult.Failed -> state = LinkScreenState.Offline
            }
        }
    }

    fun resend(link: EmailLink, onSent: () -> Unit) {
        if (resending) return
        resending = true
        viewModelScope.launch {
            val r = auth.resend(link.kind, link.email)
            resending = false
            if (r is AuthResult.Ok) onSent()
        }
    }
}

/**
 * Where an App Link lands. A working link moves on: a verify link to Check your email with the code
 * filled in (which confirms and signs in), a reset link to Choose a new password.
 */
@Composable
fun EmailLinkScreen(link: EmailLink, onValid: () -> Unit, onResent: () -> Unit, onSignIn: () -> Unit) {
    val vm = containerViewModel(key = "link:${link.kind}:${link.email}:${link.code}") { EmailLinkViewModel(it.auth) }
    LaunchedEffect(link) { vm.check(link, onValid) }
    when (vm.state) {
        LinkScreenState.Checking, LinkScreenState.Offline -> CenteredPage {
            if (vm.state == LinkScreenState.Checking) {
                CenteredStatus(JbIcons.loaderCircle, JbColors.text, JbColors.tint, stringResource(R.string.link_checking_title), stringResource(R.string.link_checking_sub), circle = 64.dp, spinning = true)
            } else {
                CenteredStatus(JbIcons.wifiOff, JbColors.text, JbColors.tint, stringResource(R.string.sign_in_offline_title), stringResource(R.string.sign_in_offline_body), circle = 64.dp)
                Gap(24.dp)
                PrimaryButton(stringResource(R.string.passkey_try_again), onClick = { vm.check(link, onValid) })
            }
        }
        LinkScreenState.Expired -> CenteredPage(actions = {
            PrimaryButton(stringResource(R.string.link_send_new_one), busy = vm.resending, onClick = { vm.resend(link, onResent) })
            Gap(10.dp)
            SecondaryButton(stringResource(R.string.link_back_to_sign_in), onClick = onSignIn)
        }) {
            CenteredStatus(JbIcons.clockAlert, JbColors.warnInk, JbColors.warnBg, stringResource(R.string.link_expired_title), stringResource(R.string.link_expired_sub, link.email), circle = 64.dp)
        }
        LinkScreenState.Used -> CenteredPage(actions = {
            PrimaryButton(stringResource(R.string.link_sign_in), onClick = onSignIn)
            Gap(10.dp)
            SecondaryButton(stringResource(R.string.link_send_new_link), onClick = { vm.resend(link, onResent) })
        }) {
            CenteredStatus(JbIcons.link2Off, JbColors.text, JbColors.tint, stringResource(R.string.link_used_title), stringResource(R.string.link_used_sub), circle = 64.dp)
        }
    }
}

// ---- Add passkey ----

enum class AddPasskeyState { Offer, Adding, Added, Failed }

class AddPasskeyViewModel(private val passkeys: PasskeyManager) : ViewModel() {
    var state by mutableStateOf(AddPasskeyState.Offer); private set

    fun add(activity: android.app.Activity) {
        if (state == AddPasskeyState.Adding) return
        state = AddPasskeyState.Adding
        viewModelScope.launch {
            state = if (passkeys.register(activity) == PasskeyOutcome.Done) AddPasskeyState.Added else AddPasskeyState.Failed
        }
    }
}

@Composable
fun AddPasskeyScreen(onFinished: () -> Unit) {
    val vm = containerViewModel { AddPasskeyViewModel(it.passkeys) }
    val activity = LocalActivity.current
    when (vm.state) {
        AddPasskeyState.Offer, AddPasskeyState.Adding -> CenteredPage(actions = {
            PrimaryButton(stringResource(R.string.passkey_add_button), icon = JbIcons.keyRound, busy = vm.state == AddPasskeyState.Adding, onClick = { activity?.let(vm::add) })
            Gap(10.dp)
            SecondaryButton(stringResource(R.string.passkey_not_now), onClick = onFinished, bordered = false)
        }) {
            CenteredStatus(JbIcons.fingerprint, JbColors.text, JbColors.tint, stringResource(R.string.passkey_add_title), stringResource(R.string.passkey_add_sub)) {
                Column(Modifier.width(320.dp).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Point(JbIcons.shieldCheck, stringResource(R.string.passkey_point_phishing))
                    Point(JbIcons.smartphone, stringResource(R.string.passkey_point_synced))
                }
            }
        }
        AddPasskeyState.Added -> CenteredPage(actions = {
            PrimaryButton(stringResource(R.string.continue_), icon = JbIcons.arrowRight, onClick = onFinished)
        }) {
            CenteredStatus(JbIcons.circleCheck, JbColors.gain, JbColors.okBg, stringResource(R.string.passkey_added_title), stringResource(R.string.passkey_added_sub))
        }
        AddPasskeyState.Failed -> CenteredPage(actions = {
            PrimaryButton(stringResource(R.string.passkey_try_again), onClick = { activity?.let(vm::add) })
            Gap(10.dp)
            SecondaryButton(stringResource(R.string.passkey_skip), onClick = onFinished, bordered = false)
        }) {
            CenteredStatus(JbIcons.keyRound, JbColors.loss, JbColors.errBg, stringResource(R.string.passkey_failed_title), stringResource(R.string.passkey_failed_sub))
        }
    }
}

@Composable
private fun Point(icon: Int, text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        LucideIcon(icon, JbColors.sub, 16.dp)
        Text(text, style = JbType.note)
    }
}

// ---- Session ended ----

class SessionEndedViewModel(private val passkeys: PasskeyManager) : ViewModel() {
    var busy by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set

    fun passkey(activity: android.app.Activity, onSignedIn: () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val outcome = passkeys.signIn(activity)
            busy = false
            if (outcome == PasskeyOutcome.Done) onSignedIn() else failed = true
        }
    }
}

/** Shown when the server stops accepting the token. [unsyncedTrades] is 0 until the offline queue (M3). */
@Composable
fun SessionEndedScreen(unsyncedTrades: Int, onSignedIn: () -> Unit, onUseEmail: () -> Unit) {
    val vm = containerViewModel { SessionEndedViewModel(it.passkeys) }
    val activity = LocalActivity.current
    CenteredPage(top = { Wordmark() }, actions = {
        PrimaryButton(stringResource(R.string.sign_in_passkey), icon = JbIcons.keyRound, busy = vm.busy, onClick = { activity?.let { vm.passkey(it, onSignedIn) } })
        Gap(10.dp)
        // Passkey sign-in failing here falls back to the email form, which shows the reason.
        SecondaryButton(stringResource(R.string.session_ended_use_email), onClick = onUseEmail, bordered = false)
    }) {
        LaunchedEffect(vm.failed) { if (vm.failed) onUseEmail() }
        CenteredStatus(JbIcons.logIn, JbColors.text, JbColors.tint, stringResource(R.string.session_ended_title), stringResource(R.string.session_ended_sub)) {
            if (unsyncedTrades > 0) {
                Row(
                    Modifier.width(340.dp).background(JbColors.okBg, JbShapes.panel).border(1.dp, JbColors.border, JbShapes.panel).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LucideIcon(JbIcons.cloudUpload, JbColors.gain, 18.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(pluralStringResource(R.plurals.session_ended_waiting, unsyncedTrades, unsyncedTrades), style = JbType.bannerTitle.copy(color = JbColors.gain))
                        Text(stringResource(R.string.session_ended_waiting_body), style = JbType.bannerBody)
                    }
                }
            }
        }
    }
}

