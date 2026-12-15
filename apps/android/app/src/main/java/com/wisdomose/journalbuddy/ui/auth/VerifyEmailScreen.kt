package com.wisdomose.journalbuddy.ui.auth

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
import com.wisdomose.journalbuddy.ui.components.Banner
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
import com.wisdomose.journalbuddy.ui.components.ScreenTitle
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.secondsUntil
import com.wisdomose.journalbuddy.ui.theme.JbColors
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
    val verified = vm.state == VerifyState.Verified

    AuthPage(footer = {
        if (!verified) FooterLink(stringResource(R.string.verify_wrong_address), stringResource(R.string.verify_change_email), onChangeEmail)
    }) {
        BackRow(onBack)
        Gap(20.dp)
        if (verified) ScreenTitle(stringResource(R.string.verified_title), stringResource(R.string.verified_sub, email))
        else ScreenTitle(stringResource(R.string.verify_title), stringResource(R.string.verify_sub, email))
        Gap(28.dp)
        if (vm.state == VerifyState.Expired) {
            Banner(BannerKind.Warn, JbIcons.clockAlert, stringResource(R.string.verify_expired_title), stringResource(R.string.verify_expired_body))
            Gap(16.dp)
        }
        if (vm.state == VerifyState.Error) {
            Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(R.string.error_generic_title), stringResource(R.string.error_generic_body))
            Gap(16.dp)
        }
        CodeInput(
            code = vm.code,
            onCodeChange = { vm.onCode(email, it) },
            state = when (vm.state) {
                VerifyState.WrongCode, VerifyState.TooManyTries -> CodeState.Error
                VerifyState.Verified -> CodeState.Success
                else -> CodeState.Normal
            },
            enabled = !verified && vm.state != VerifyState.Checking,
        )
        Gap(14.dp)
        when (vm.state) {
            VerifyState.WrongCode -> { InlineMessage(stringResource(R.string.verify_wrong_code)); Gap(14.dp) }
            VerifyState.TooManyTries -> { InlineMessage(stringResource(R.string.verify_too_many)); Gap(14.dp) }
            VerifyState.Verified -> { InlineMessage(stringResource(R.string.verified_msg), JbColors.gain, JbIcons.circleCheck); Gap(14.dp) }
            else -> Unit
        }
        when {
            verified -> PrimaryButton(stringResource(R.string.continue_), icon = JbIcons.arrowRight, onClick = { onVerified(vm.offerPasskey) })
            vm.state == VerifyState.Expired || vm.state == VerifyState.TooManyTries -> {
                PrimaryButton(stringResource(R.string.verify_send_new), onClick = { vm.resend(email) })
                Gap(14.dp)
                LinkNote(stringResource(R.string.verify_link_note))
            }
            else -> {
                LinkNote(stringResource(R.string.verify_link_note))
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
