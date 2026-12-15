package com.wisdomose.journalbuddy.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.ui.theme.JbColors

/**
 * The sign-in frames' body: white, padding 24/24/32/24, then the content, a spacer that fills what is left,
 * and [footer] ("New here? Create an account") — the frames' own order. All of it is one scrolling column,
 * so the footer belongs to the form and is never pinned above the keyboard.
 *
 * The column is at least as tall as the screen with the keyboard closed, which is what lets the spacer put
 * the footer at the bottom at rest. The keyboard only shortens the scroll viewport ([imePadding]); the
 * content keeps its height, so the focused field and the button scroll up into view and the footer stays
 * below the button, reached by scrolling, instead of riding up onto the keyboard.
 */
@Composable
fun AuthPage(footer: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxSize().background(JbColors.app).windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime)),
    ) {
        val restingHeight = maxHeight
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().heightIn(min = restingHeight).padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 32.dp)) {
                content()
                Spacer(Modifier.weight(1f))
                if (footer != null) {
                    Gap(12.dp)
                    footer()
                }
            }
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
