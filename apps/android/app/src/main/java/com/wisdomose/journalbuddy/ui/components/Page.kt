package com.wisdomose.journalbuddy.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.ui.theme.JbColors

/**
 * The sign-in frames' body: white, padding 24/24/32/24. The content scrolls; [footer] ("New here?
 * Create an account") stays at the bottom, as the frames' spacer puts it.
 */
@Composable
fun AuthPage(footer: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(JbColors.app).safeDrawingPadding().imePadding()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 24.dp),
            content = content,
        )
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp, top = 12.dp)) {
            footer?.invoke(this)
        }
    }
}

/** For the centred screens (Email link, Add passkey, Session ended): status in the middle, actions below. */
@Composable
fun CenteredPage(
    top: (@Composable ColumnScope.() -> Unit)? = null,
    actions: @Composable ColumnScope.() -> Unit = {},
    center: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(JbColors.app).safeDrawingPadding().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 32.dp),
    ) {
        top?.invoke(this)
        Spacer(Modifier.weight(1f))
        center()
        Spacer(Modifier.weight(1f))
        actions()
    }
}
