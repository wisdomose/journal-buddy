package com.wisdomose.journalbuddy.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.data.api.MeDto
import com.wisdomose.journalbuddy.data.auth.AuthError
import com.wisdomose.journalbuddy.data.auth.AuthRepository
import com.wisdomose.journalbuddy.data.auth.AuthResult
import com.wisdomose.journalbuddy.ui.auth.ProblemBanner
import com.wisdomose.journalbuddy.ui.components.AuthPage
import com.wisdomose.journalbuddy.ui.components.Gap
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.ScreenTitle
import com.wisdomose.journalbuddy.ui.components.SecondaryButton
import com.wisdomose.journalbuddy.ui.components.Wordmark
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.theme.JbShapes
import com.wisdomose.journalbuddy.ui.theme.JbType
import kotlinx.coroutines.launch

class SignedInViewModel(private val auth: AuthRepository) : ViewModel() {
    var me by mutableStateOf<MeDto?>(null); private set
    var problem by mutableStateOf<AuthError?>(null); private set

    fun load() {
        viewModelScope.launch {
            // A 401 here ends the session through the HTTP layer, which shows Session ended.
            when (val r = auth.me()) {
                is AuthResult.Ok -> { me = r.value; problem = null }
                is AuthResult.Failed -> if (r.error != AuthError.Unauthorized) problem = r.error
            }
        }
    }

    fun signOut(onDone: () -> Unit) {
        viewModelScope.launch { auth.signOut(); onDone() }
    }
}

/** M0's stand-in for the Dashboard (M3): proves the session by showing `/api/v1/me`. */
@Composable
fun SignedInScreen(onAddPasskey: () -> Unit, onSignedOut: () -> Unit) {
    val vm = containerViewModel { SignedInViewModel(it.auth) }
    LaunchedEffect(Unit) { vm.load() }
    AuthPage(footer = { SecondaryButton(stringResource(R.string.home_sign_out), onClick = { vm.signOut(onSignedOut) }) }) {
        Wordmark()
        Gap(48.dp)
        ScreenTitle(stringResource(R.string.home_title), stringResource(R.string.home_sub))
        Gap(28.dp)
        ProblemBanner(vm.problem)
        Panel {
            val me = vm.me
            val loading = stringResource(R.string.home_loading)
            Field(stringResource(R.string.home_name), me?.name ?: loading, first = true)
            Field(stringResource(R.string.home_email), me?.email ?: loading)
            Field(stringResource(R.string.home_verified), me?.let { stringResource(if (it.emailVerified) R.string.home_yes else R.string.home_no) } ?: loading)
            Field(stringResource(R.string.home_id), me?.id ?: loading)
        }
        Gap(12.dp)
        Panel {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onAddPasskey).padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LucideIcon(JbIcons.plus, JbColors.text, 18.dp)
                Text(stringResource(R.string.home_add_passkey), style = JbType.bodyStrong)
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(JbColors.app, JbShapes.panel).border(1.dp, JbColors.border, JbShapes.panel).padding(horizontal = 14.dp)) {
        content()
    }
}

@Composable
private fun Field(label: String, value: String, first: Boolean = false) {
    if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(JbColors.border))
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = JbType.small.copy(color = JbColors.dim))
        Text(value, style = JbType.bodyStrong.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal))
    }
}
