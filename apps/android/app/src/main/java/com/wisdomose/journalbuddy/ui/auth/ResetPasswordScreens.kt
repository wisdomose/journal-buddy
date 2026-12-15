package com.wisdomose.journalbuddy.ui.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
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
import com.wisdomose.journalbuddy.ui.components.FieldKind
import com.wisdomose.journalbuddy.ui.components.FooterLink
import com.wisdomose.journalbuddy.ui.components.Gap
import com.wisdomose.journalbuddy.ui.components.InlineMessage
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LabeledField
import com.wisdomose.journalbuddy.ui.components.LinkNote
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.Reveal
import com.wisdomose.journalbuddy.ui.components.RevealBanner
import com.wisdomose.journalbuddy.ui.components.RuleRow
import com.wisdomose.journalbuddy.ui.components.ScreenTitle
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.secondsUntil
import com.wisdomose.journalbuddy.ui.theme.JbMotion
import kotlinx.coroutines.launch

// ---- Forgot password ----

class ForgotPasswordViewModel(private val auth: AuthRepository) : ViewModel() {
    var email by mutableStateOf("")
    var sending by mutableStateOf(false); private set
    var invalidEmail by mutableStateOf(false); private set
    var failed by mutableStateOf<AuthError?>(null); private set

    fun send(onSent: (String) -> Unit) {
        if (sending) return
        invalidEmail = !Forms.isFullEmail(email)
        if (invalidEmail) return
        sending = true
        viewModelScope.launch {
            val r = auth.requestReset(email)
            sending = false
            // The answer is the same whether or not the account exists, so "Sent" reveals nothing.
            if (r is AuthResult.Ok) onSent(email.trim()) else failed = (r as AuthResult.Failed).error
        }
    }
}

@Composable
fun ForgotPasswordScreen(initialEmail: String, onBack: () -> Unit, onSent: (String) -> Unit, onSignIn: () -> Unit) {
    val vm = containerViewModel { ForgotPasswordViewModel(it.auth).also { m -> m.email = initialEmail } }
    AuthPage(footer = { FooterLink(stringResource(R.string.forgot_remembered), stringResource(R.string.forgot_sign_in), onSignIn) }) {
        BackRow(onBack)
        Gap(20.dp)
        ScreenTitle(stringResource(R.string.forgot_title), null)
        Gap(28.dp)
        ProblemBanner(vm.failed)
        LabeledField(
            stringResource(R.string.field_email), vm.email, { vm.email = it },
            kind = FieldKind.Email,
            placeholder = stringResource(R.string.placeholder_email),
            error = if (vm.invalidEmail) stringResource(R.string.error_invalid_email) else null,
            imeAction = ImeAction.Done,
        )
        PrimaryButton(stringResource(R.string.forgot_send), busy = vm.sending, onClick = { vm.send(onSent) })
    }
}

// ---- Forgot password · Sent (enter the code) ----

class ForgotSentViewModel(private val auth: AuthRepository) : ViewModel() {
    var code by mutableStateOf("")
    var checking by mutableStateOf(false); private set
    var problem by mutableStateOf<AuthError?>(null); private set
    var resendAt by mutableLongStateOf(System.currentTimeMillis() + RESEND_AFTER_SECONDS * 1000L); private set
    var resendIn by mutableIntStateOf(RESEND_AFTER_SECONDS)

    fun onCode(value: String) {
        code = value
        if (problem == AuthError.WrongCode) problem = null
    }

    fun next(email: String, onValid: (String) -> Unit) {
        if (code.length != CODE_LENGTH || checking) return
        checking = true
        viewModelScope.launch {
            val r = auth.checkResetCode(email, code)
            checking = false
            if (r is AuthResult.Ok) onValid(code) else problem = (r as AuthResult.Failed).error
        }
    }

    fun resend(email: String) {
        viewModelScope.launch {
            if (auth.requestReset(email) is AuthResult.Ok) {
                code = ""
                problem = null
                resendAt = System.currentTimeMillis() + RESEND_AFTER_SECONDS * 1000L
            }
        }
    }
}

@Composable
fun ForgotSentScreen(email: String, onBack: () -> Unit, onChangeEmail: () -> Unit, onCodeAccepted: (String) -> Unit) {
    val vm = containerViewModel(key = "sent:$email") { ForgotSentViewModel(it.auth) }
    LaunchedEffect(vm.resendAt) { secondsUntil(vm.resendAt).collect { vm.resendIn = it } }
    val codeProblem = vm.problem in listOf(AuthError.WrongCode, AuthError.TooManyCodeAttempts, AuthError.CodeExpired)

    AuthPage(footer = { FooterLink(stringResource(R.string.verify_wrong_address), stringResource(R.string.verify_change_email), onChangeEmail) }) {
        BackRow(onBack)
        Gap(20.dp)
        ScreenTitle(stringResource(R.string.verify_title), stringResource(R.string.forgot_sent_sub, email))
        Gap(28.dp)
        RevealBanner(
            when {
                vm.problem == AuthError.CodeExpired ->
                    BannerContent(BannerKind.Warn, JbIcons.clockAlert, stringResource(R.string.verify_expired_title))
                codeProblem -> null
                else -> problemBannerContent(vm.problem)
            },
        )
        CodeInput(vm.code, vm::onCode, state = if (codeProblem) CodeState.Error else CodeState.Normal, enabled = !vm.checking)
        Gap(14.dp)
        Reveal(vm.problem?.takeIf { it == AuthError.WrongCode || it == AuthError.TooManyCodeAttempts }) {
            InlineMessage(stringResource(if (it == AuthError.WrongCode) R.string.verify_wrong_code else R.string.verify_too_many))
            Gap(14.dp)
        }
        PrimaryButton(
            stringResource(R.string.continue_),
            enabled = vm.code.length == CODE_LENGTH,
            busy = vm.checking,
            onClick = { vm.next(email, onCodeAccepted) },
        )
        Gap(14.dp)
        LinkNote(stringResource(R.string.email_link_note))
        Gap(18.dp)
        ResendRow(
            lead = stringResource(R.string.verify_didnt_get),
            waiting = stringResource(R.string.forgot_resend_in, Forms.countdown(vm.resendIn)),
            ready = stringResource(R.string.forgot_resend),
            secondsLeft = vm.resendIn,
            onResend = { vm.resend(email) },
        )
    }
}

// ---- Set new password ----

class SetNewPasswordViewModel(private val auth: AuthRepository) : ViewModel() {
    var password by mutableStateOf("")
    var confirm by mutableStateOf("")
    var saving by mutableStateOf(false); private set
    var done by mutableStateOf(false); private set
    var tooShort by mutableStateOf(false); private set
    var mismatch by mutableStateOf(false); private set
    var failed by mutableStateOf<AuthError?>(null); private set

    fun save(email: String, code: String) {
        if (saving) return
        tooShort = !Forms.passwordLongEnough(password)
        mismatch = !tooShort && password != confirm
        if (tooShort || mismatch) return
        saving = true
        viewModelScope.launch {
            val r = auth.resetPassword(email, code, password)
            saving = false
            if (r is AuthResult.Ok) done = true else failed = (r as AuthResult.Failed).error
        }
    }
}

@Composable
fun SetNewPasswordScreen(email: String, code: String, onBack: () -> Unit, onDone: () -> Unit) {
    val vm = containerViewModel(key = "reset:$email:$code") { SetNewPasswordViewModel(it.auth) }
    // The form turning into "Password changed" replaces the whole screen, so it fades through.
    AnimatedContent(vm.done, transitionSpec = { JbMotion.fadeThrough() }, label = "password saved") { done ->
        if (done) SetNewPasswordDone(onDone) else SetNewPasswordForm(vm, email, code, onBack)
    }
}

@Composable
private fun SetNewPasswordDone(onDone: () -> Unit) {
    AuthPage {
        ScreenTitle(stringResource(R.string.new_password_done_title), null)
        Gap(28.dp)
        PrimaryButton(stringResource(R.string.continue_), icon = JbIcons.arrowRight, onClick = onDone)
    }
}

@Composable
private fun SetNewPasswordForm(vm: SetNewPasswordViewModel, email: String, code: String, onBack: () -> Unit) {
    AuthPage {
        BackRow(onBack)
        Gap(20.dp)
        ScreenTitle(stringResource(R.string.new_password_title), stringResource(R.string.new_password_sub, email))
        Gap(28.dp)
        ProblemBanner(vm.failed)
        LabeledField(
            stringResource(R.string.field_new_password), vm.password, { vm.password = it },
            kind = FieldKind.Password,
            error = if (vm.tooShort) stringResource(R.string.error_password_too_short) else null,
        )
        LabeledField(
            stringResource(R.string.field_confirm_password), vm.confirm, { vm.confirm = it },
            kind = FieldKind.Password,
            placeholder = stringResource(R.string.field_confirm_password),
            error = if (vm.mismatch) stringResource(R.string.new_password_mismatch) else null,
            imeAction = ImeAction.Done,
        )
        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RuleRow(stringResource(R.string.rule_min_length), met = !vm.tooShort && (vm.password.isEmpty() || Forms.passwordLongEnough(vm.password)))
        }
        PrimaryButton(
            stringResource(R.string.new_password_save),
            busy = vm.saving,
            enabled = !(vm.tooShort || vm.mismatch) || (Forms.passwordLongEnough(vm.password) && vm.password == vm.confirm),
            onClick = { vm.save(email, code) },
        )
    }
}

/** The banner for a failure that isn't about a field: offline, too many requests, anything else. */
@Composable
internal fun ProblemBanner(error: AuthError?) = RevealBanner(problemBannerContent(error))

@Composable
internal fun problemBannerContent(error: AuthError?): BannerContent? = when (error) {
    null -> null
    AuthError.Offline -> BannerContent(BannerKind.Info, JbIcons.wifiOff, stringResource(R.string.sign_in_offline_title))
    is AuthError.RateLimited -> BannerContent(BannerKind.Warn, JbIcons.timer, stringResource(R.string.sign_in_too_many_title))
    else -> BannerContent(BannerKind.Error, JbIcons.circleAlert, stringResource(R.string.error_generic_title))
}
