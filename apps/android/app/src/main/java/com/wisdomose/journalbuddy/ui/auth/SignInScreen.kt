package com.wisdomose.journalbuddy.ui.auth

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.data.auth.AuthError
import com.wisdomose.journalbuddy.data.auth.AuthRepository
import com.wisdomose.journalbuddy.data.auth.AuthResult
import com.wisdomose.journalbuddy.passkey.PasskeyManager
import com.wisdomose.journalbuddy.passkey.PasskeyOutcome
import com.wisdomose.journalbuddy.ui.Forms
import com.wisdomose.journalbuddy.ui.components.AuthPage
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.DividerWithText
import com.wisdomose.journalbuddy.ui.components.FieldKind
import com.wisdomose.journalbuddy.ui.components.FooterLink
import com.wisdomose.journalbuddy.ui.components.Gap
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LabeledField
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.ScreenTitle
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.Wordmark
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.secondsUntil
import com.wisdomose.journalbuddy.ui.theme.JbType
import kotlinx.coroutines.launch

enum class SignInBanner { None, WrongPassword, TooMany, PasskeyFailed, NoPasskey, Error }

class SignInViewModel(private val auth: AuthRepository, private val passkeys: PasskeyManager) : ViewModel() {
    var email by mutableStateOf("")
    var password by mutableStateOf("")
    var busyPassword by mutableStateOf(false); private set
    var busyPasskey by mutableStateOf(false); private set
    var banner by mutableStateOf(SignInBanner.None); private set
    var pausedUntil by mutableStateOf(0L); private set
    var secondsLeft by mutableIntStateOf(0)

    fun signIn(onSignedIn: (offerPasskey: Boolean) -> Unit, onUnverified: (String) -> Unit) {
        if (busyPassword || busyPasskey) return
        busyPassword = true
        viewModelScope.launch {
            val result = auth.signIn(email, password)
            busyPassword = false
            when (result) {
                is AuthResult.Ok -> onSignedIn(auth.takePasskeyOffer())
                is AuthResult.Failed -> when (val e = result.error) {
                    AuthError.EmailNotVerified -> onUnverified(email.trim()) // the server has sent a fresh code
                    is AuthError.RateLimited -> {
                        pausedUntil = System.currentTimeMillis() + e.retryAfterSeconds * 1000L
                        banner = SignInBanner.TooMany
                    }
                    AuthError.WrongPassword, AuthError.InvalidEmail -> {
                        password = ""
                        banner = SignInBanner.WrongPassword
                    }
                    else -> banner = SignInBanner.Error
                }
            }
        }
    }

    fun signInWithPasskey(activity: android.app.Activity, onSignedIn: () -> Unit) {
        if (busyPassword || busyPasskey) return
        busyPasskey = true
        viewModelScope.launch {
            val outcome = passkeys.signIn(activity)
            busyPasskey = false
            when (outcome) {
                PasskeyOutcome.Done -> onSignedIn()
                PasskeyOutcome.NoPasskey -> banner = SignInBanner.NoPasskey
                PasskeyOutcome.Offline -> Unit // the offline banner already shows
                PasskeyOutcome.Cancelled, PasskeyOutcome.Failed -> banner = SignInBanner.PasskeyFailed
            }
        }
    }
}

@Composable
fun SignInScreen(
    onSignedIn: (offerPasskey: Boolean) -> Unit,
    onUnverified: (email: String) -> Unit,
    onForgot: (email: String) -> Unit,
    onCreateAccount: () -> Unit,
) {
    val vm = containerViewModel { SignInViewModel(it.auth, it.passkeys) }
    val online by com.wisdomose.journalbuddy.ui.appContainer().network.online.collectAsState()
    val activity = LocalActivity.current

    LaunchedEffect(vm.pausedUntil) {
        if (vm.pausedUntil > 0) secondsUntil(vm.pausedUntil).collect { vm.secondsLeft = it }
    }
    val paused = vm.banner == SignInBanner.TooMany && vm.secondsLeft > 0

    AuthPage(footer = {
        FooterLink(stringResource(R.string.sign_in_new_here), stringResource(R.string.sign_in_create_account), onCreateAccount)
    }) {
        Wordmark()
        Gap(72.dp)
        ScreenTitle(stringResource(R.string.sign_in_title), stringResource(R.string.sign_in_sub), display = true)
        Gap(28.dp)

        when {
            !online -> Banner(BannerKind.Info, JbIcons.wifiOff, stringResource(R.string.sign_in_offline_title), stringResource(R.string.sign_in_offline_body))
            vm.banner == SignInBanner.WrongPassword ->
                Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(R.string.sign_in_wrong_title), stringResource(R.string.sign_in_wrong_body))
            paused -> Banner(BannerKind.Warn, JbIcons.timer, stringResource(R.string.sign_in_too_many_title), stringResource(R.string.sign_in_too_many_body))
            vm.banner == SignInBanner.PasskeyFailed ->
                Banner(BannerKind.Error, JbIcons.keyRound, stringResource(R.string.sign_in_passkey_failed_title), stringResource(R.string.sign_in_passkey_failed_body))
            vm.banner == SignInBanner.NoPasskey ->
                Banner(BannerKind.Info, JbIcons.smartphone, stringResource(R.string.sign_in_no_passkey_title), stringResource(R.string.sign_in_no_passkey_body))
            vm.banner == SignInBanner.Error ->
                Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(R.string.error_generic_title), stringResource(R.string.error_generic_body))
            else -> null
        }?.also { Gap(16.dp) }

        PrimaryButton(
            text = stringResource(if (vm.banner == SignInBanner.PasskeyFailed) R.string.sign_in_try_passkey_again else R.string.sign_in_passkey),
            icon = JbIcons.keyRound,
            enabled = online && !vm.busyPassword,
            busy = vm.busyPasskey,
            onClick = { activity?.let { vm.signInWithPasskey(it) { onSignedIn(false) } } },
        )
        Gap(22.dp)
        DividerWithText(stringResource(R.string.sign_in_or_email))
        Gap(22.dp)
        LabeledField(
            label = stringResource(R.string.field_email),
            value = vm.email,
            onValueChange = { vm.email = it },
            kind = FieldKind.Email,
            placeholder = stringResource(R.string.placeholder_email),
            enabled = !vm.busyPassword,
        )
        LabeledField(
            label = stringResource(R.string.field_password),
            value = vm.password,
            onValueChange = { vm.password = it },
            kind = FieldKind.Password,
            placeholder = stringResource(R.string.field_password),
            highlightError = vm.banner == SignInBanner.WrongPassword && vm.password.isEmpty(),
            enabled = !vm.busyPassword,
            imeAction = ImeAction.Done,
            trailingLabel = {
                Text(
                    stringResource(R.string.sign_in_forgot),
                    style = JbType.label.copy(color = com.wisdomose.journalbuddy.ui.theme.JbColors.text),
                    modifier = Modifier.clickable(role = Role.Button) { onForgot(vm.email.trim()) },
                )
            },
        )
        Gap(6.dp)
        when {
            vm.busyPassword -> PrimaryButton(stringResource(R.string.sign_in_signing_in), onClick = {}, busy = true)
            paused -> SecondaryButton(stringResource(R.string.sign_in_try_again_in, Forms.countdown(vm.secondsLeft)), onClick = {}, enabled = false)
            else -> SecondaryButton(stringResource(R.string.sign_in_button), enabled = online && !vm.busyPasskey, onClick = {
                if (vm.email.isNotBlank() && vm.password.isNotEmpty()) vm.signIn(onSignedIn, onUnverified)
            })
        }
    }
}
