package com.wisdomose.journalbuddy.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
import com.wisdomose.journalbuddy.ui.components.FieldKind
import com.wisdomose.journalbuddy.ui.components.FooterLink
import com.wisdomose.journalbuddy.ui.components.Gap
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LabeledField
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.RevealBanner
import com.wisdomose.journalbuddy.ui.components.RuleRow
import com.wisdomose.journalbuddy.ui.components.ScreenTitle
import com.wisdomose.journalbuddy.ui.containerViewModel
import kotlinx.coroutines.launch

enum class CreateProblem { None, InvalidEmail, TooShort, EmailInUse, Offline, Error }

class CreateAccountViewModel(private val auth: AuthRepository) : ViewModel() {
    var name by mutableStateOf("")
    var email by mutableStateOf("")
    var password by mutableStateOf("")
    var creating by mutableStateOf(false); private set
    var problem by mutableStateOf(CreateProblem.None); private set

    fun create(onCreated: (String) -> Unit) {
        if (creating) return
        problem = when {
            !Forms.isFullEmail(email) -> CreateProblem.InvalidEmail
            !Forms.passwordLongEnough(password) -> CreateProblem.TooShort
            else -> CreateProblem.None
        }
        if (problem != CreateProblem.None) return
        creating = true
        viewModelScope.launch {
            val result = auth.signUp(name.ifBlank { email.substringBefore('@') }, email, password)
            creating = false
            when (result) {
                is AuthResult.Ok -> onCreated(email.trim())
                is AuthResult.Failed -> problem = when (result.error) {
                    AuthError.EmailInUse -> CreateProblem.EmailInUse
                    AuthError.InvalidEmail -> CreateProblem.InvalidEmail
                    AuthError.PasswordTooShort -> CreateProblem.TooShort
                    AuthError.Offline -> CreateProblem.Offline
                    else -> CreateProblem.Error
                }
            }
        }
    }
}

@Composable
fun CreateAccountScreen(onBack: () -> Unit, onCreated: (email: String) -> Unit, onSignIn: () -> Unit) {
    val vm = containerViewModel { CreateAccountViewModel(it.auth) }
    val tooShort = vm.problem == CreateProblem.TooShort

    AuthPage(footer = { FooterLink(stringResource(R.string.create_have_account), stringResource(R.string.create_sign_in), onSignIn) }) {
        BackRow(onBack)
        Gap(20.dp)
        ScreenTitle(stringResource(R.string.create_title), null)
        Gap(28.dp)
        RevealBanner(
            when (vm.problem) {
                CreateProblem.EmailInUse ->
                    BannerContent(BannerKind.Error, JbIcons.userRoundX, stringResource(R.string.create_in_use_title))
                CreateProblem.Offline ->
                    BannerContent(BannerKind.Info, JbIcons.wifiOff, stringResource(R.string.sign_in_offline_title))
                CreateProblem.Error ->
                    BannerContent(BannerKind.Error, JbIcons.circleAlert, stringResource(R.string.error_generic_title))
                else -> null
            },
        )

        LabeledField(stringResource(R.string.field_name), vm.name, { vm.name = it }, placeholder = stringResource(R.string.placeholder_name), enabled = !vm.creating, tag = "create-name")
        LabeledField(
            stringResource(R.string.field_email), vm.email, { vm.email = it },
            kind = FieldKind.Email,
            placeholder = stringResource(R.string.placeholder_email),
            error = if (vm.problem == CreateProblem.InvalidEmail) stringResource(R.string.error_invalid_email) else null,
            highlightError = vm.problem == CreateProblem.InvalidEmail || vm.problem == CreateProblem.EmailInUse,
            enabled = !vm.creating,
            tag = "create-email",
        )
        LabeledField(
            stringResource(R.string.field_password), vm.password, { vm.password = it },
            kind = FieldKind.Password,
            error = if (tooShort) stringResource(R.string.error_password_too_short) else null,
            imeAction = ImeAction.Done,
            tag = "create-password",
        )
        // The design also lists "Not a common password"; the API doesn't check that (no breached-password
        // plugin is in the plan), so the app doesn't claim it.
        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RuleRow(stringResource(R.string.rule_min_length), met = !tooShort && (vm.password.isEmpty() || Forms.passwordLongEnough(vm.password)))
        }
        PrimaryButton(
            text = stringResource(if (vm.creating) R.string.create_creating else R.string.create_button),
            busy = vm.creating,
            enabled = !tooShort || Forms.passwordLongEnough(vm.password),
            onClick = { vm.create(onCreated) },
            modifier = Modifier.testTag("create-submit"),
        )
    }
}
