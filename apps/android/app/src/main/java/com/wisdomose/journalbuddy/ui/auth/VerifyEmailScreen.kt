package com.wisdomose.journalbuddy.ui.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.data.auth.AuthError
import com.wisdomose.journalbuddy.data.auth.AuthRepository
import com.wisdomose.journalbuddy.data.auth.AuthResult
import com.wisdomose.journalbuddy.ui.Forms
import com.wisdomose.journalbuddy.ui.components.AuthPage
import com.wisdomose.journalbuddy.ui.components.BackRow
import com.wisdomose.journalbuddy.ui.components.BannerContent
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.CODE_LENGTH
import com.wisdomose.journalbuddy.ui.components.CodeInput
import com.wisdomose.journalbuddy.ui.components.CodeState
import com.wisdomose.journalbuddy.ui.components.FooterLink
import com.wisdomose.journalbuddy.ui.components.Gap
import com.wisdomose.journalbuddy.ui.components.InlineMessage
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LinkNote
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.Reveal
import com.wisdomose.journalbuddy.ui.components.RevealBanner
import com.wisdomose.journalbuddy.ui.components.ScreenTitle
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.secondsUntil
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.theme.JbMotion
import com.wisdomose.journalbuddy.ui.theme.JbType
import kotlinx.coroutines.launch

/** Seconds before "Resend code" becomes tappable; Better Auth allows 3 sends a minute. */
const val RESEND_AFTER_SECONDS = 60

enum class VerifyState { Entering, Checking, WrongCode, TooManyTries, Expired, Verified, Error }

class VerifyEmailViewModel(private val auth: AuthRepository) : ViewModel() {
    var code by mutableStateOf("")
    var state by mutableStateOf(VerifyState.Entering); private set
    var resendAt by mutableLongStateOf(System.currentTimeMillis() + RESEND_AFTER_SECONDS * 1000L); private set
    var resendIn by mutableIntStateOf(RESEND_AFTER_SECONDS)
    var offerPasskey = false; private set

    fun onCode(email: String, value: String) {
        code = value
        if (state != VerifyState.Checking && state != VerifyState.Verified) {
            if (state == VerifyState.WrongCode) state = VerifyState.Entering
            if (value.length == CODE_LENGTH) submit(email)
        }
    }

    fun submit(email: String) {
        if (code.length != CODE_LENGTH || state == VerifyState.Checking) return
        state = VerifyState.Checking
        viewModelScope.launch {
            state = when (val r = auth.verifyEmail(email, code)) {
                is AuthResult.Ok -> { offerPasskey = auth.takePasskeyOffer(); VerifyState.Verified }
                is AuthResult.Failed -> when (r.error) {
                    AuthError.WrongCode -> VerifyState.WrongCode
                    AuthError.CodeExpired -> { code = ""; VerifyState.Expired }
                    AuthError.TooManyCodeAttempts -> VerifyState.TooManyTries
                    else -> VerifyState.Error
                }
            }
        }
    }

    fun resend(email: String) {
        viewModelScope.launch {
            if (auth.resendVerification(email) is AuthResult.Ok) {
                code = ""
                state = VerifyState.Entering
                resendAt = System.currentTimeMillis() + RESEND_AFTER_SECONDS * 1000L
            }
        }
    }
}

@Composable
fun VerifyEmailScreen(
    email: String,
    prefilledCode: String?,
    onBack: () -> Unit,
    onChangeEmail: () -> Unit,
    onVerified: (offerPasskey: Boolean) -> Unit,
) {
    val vm = containerViewModel(key = "verify:$email") { VerifyEmailViewModel(it.auth) }
    LaunchedEffect(prefilledCode) { if (prefilledCode != null && vm.code.isEmpty()) vm.onCode(email, prefilledCode) }
    LaunchedEffect(vm.resendAt) { secondsUntil(vm.resendAt).collect { vm.resendIn = it } }
    // Confirmed replaces the whole screen (title, code, actions), so it fades through like a screen change.
    AnimatedContent(vm.state == VerifyState.Verified, transitionSpec = { JbMotion.fadeThrough() }, label = "verified") { verified ->
        if (verified) VerifiedPage(vm, onBack, onVerified) else EnterCodePage(vm, email, onBack, onChangeEmail)
    }
}

@Composable
private fun VerifiedPage(vm: VerifyEmailViewModel, onBack: () -> Unit, onVerified: (offerPasskey: Boolean) -> Unit) {
    AuthPage {
        BackRow(onBack)
        Gap(20.dp)
        ScreenTitle(stringResource(R.string.verified_title), null)
        Gap(28.dp)
        CodeInput(code = vm.code, onCodeChange = {}, state = CodeState.Success, enabled = false, autoFocus = false)
        Gap(14.dp)
        InlineMessage(stringResource(R.string.verified_msg), JbColors.gain, JbIcons.circleCheck)
        Gap(14.dp)
        PrimaryButton(stringResource(R.string.continue_), icon = JbIcons.arrowRight, onClick = { onVerified(vm.offerPasskey) })
    }
}

@Composable
private fun EnterCodePage(vm: VerifyEmailViewModel, email: String, onBack: () -> Unit, onChangeEmail: () -> Unit) {
    AuthPage(footer = { FooterLink(stringResource(R.string.verify_wrong_address), stringResource(R.string.verify_change_email), onChangeEmail) }) {
        BackRow(onBack)
        Gap(20.dp)
        ScreenTitle(stringResource(R.string.verify_title), stringResource(R.string.verify_sub, email))
        Gap(28.dp)
        RevealBanner(
            when (vm.state) {
                VerifyState.Expired -> BannerContent(BannerKind.Warn, JbIcons.clockAlert, stringResource(R.string.verify_expired_title))
                VerifyState.Error -> BannerContent(BannerKind.Error, JbIcons.circleAlert, stringResource(R.string.error_generic_title))
                else -> null
            },
        )
        CodeInput(
            code = vm.code,
            onCodeChange = { vm.onCode(email, it) },
            state = if (vm.state == VerifyState.WrongCode || vm.state == VerifyState.TooManyTries) CodeState.Error else CodeState.Normal,
            enabled = vm.state != VerifyState.Checking,
            modifier = Modifier.testTag("verify-code"),
        )
        Gap(14.dp)
        Reveal(vm.state.takeIf { it == VerifyState.WrongCode || it == VerifyState.TooManyTries }) {
            InlineMessage(stringResource(if (it == VerifyState.WrongCode) R.string.verify_wrong_code else R.string.verify_too_many))
            Gap(14.dp)
        }
        if (vm.state == VerifyState.Expired || vm.state == VerifyState.TooManyTries) {
            PrimaryButton(stringResource(R.string.verify_send_new), onClick = { vm.resend(email) })
            Gap(14.dp)
            LinkNote(stringResource(R.string.email_link_note))
        } else {
            LinkNote(stringResource(R.string.email_link_note))
            Gap(18.dp)
            ResendRow(
                lead = stringResource(R.string.verify_didnt_get),
                waiting = stringResource(R.string.verify_resend_in, Forms.countdown(vm.resendIn)),
                ready = stringResource(R.string.verify_resend),
                secondsLeft = vm.resendIn,
                onResend = { vm.resend(email) },
            )
        }
    }
}

/** "Didn't get it? Resend code in 0:42", which becomes a tappable "Resend code" at zero. */
@Composable
fun ResendRow(lead: String, waiting: String, ready: String, secondsLeft: Int, onResend: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, androidx.compose.ui.Alignment.CenterHorizontally)) {
        Text(lead, style = JbType.body)
        if (secondsLeft > 0) Text(waiting, style = JbType.bodyStrong.copy(color = JbColors.dim))
        else Text(ready, style = JbType.bodyStrong, modifier = Modifier.clickable(role = Role.Button, onClick = onResend))
    }
}
