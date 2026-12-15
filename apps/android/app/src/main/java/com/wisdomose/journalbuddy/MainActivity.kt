package com.wisdomose.journalbuddy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.navigation.compose.rememberNavController
import com.wisdomose.journalbuddy.links.EmailLink
import com.wisdomose.journalbuddy.links.EmailLinkParser
import com.wisdomose.journalbuddy.ui.navigation.AppNavHost
import com.wisdomose.journalbuddy.ui.navigation.EmailLinkRoute
import com.wisdomose.journalbuddy.ui.navigation.SessionEndedRoute
import com.wisdomose.journalbuddy.ui.theme.JournalBuddyTheme

class MainActivity : ComponentActivity() {
    /** An email link (App Link) waiting to be opened, from launch or from [onNewIntent]. */
    private var pendingLink by mutableStateOf<EmailLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) pendingLink = EmailLinkParser.parse(intent?.dataString)
        val container = (application as JournalBuddyApp).container

        setContent {
            JournalBuddyTheme {
                val signedIn by produceState<Boolean?>(null) { value = container.auth.hasSession() }
                val ready = signedIn ?: return@JournalBuddyTheme
                val nav = rememberNavController()
                AppNavHost(nav, signedIn = ready)

                LaunchedEffect(pendingLink) {
                    pendingLink?.let { nav.navigate(EmailLinkRoute(it.kind, it.email, it.code)) }
                    pendingLink = null
                }
                LaunchedEffect(Unit) {
                    container.session.ended.collect {
                        nav.navigate(SessionEndedRoute) { popUpTo(0) { inclusive = true } }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        EmailLinkParser.parse(intent.dataString)?.let { pendingLink = it }
    }
}
