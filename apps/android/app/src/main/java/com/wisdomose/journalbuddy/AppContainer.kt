package com.wisdomose.journalbuddy

import android.content.Context
import com.wisdomose.journalbuddy.data.api.Http
import com.wisdomose.journalbuddy.data.auth.AuthRepository
import com.wisdomose.journalbuddy.data.session.KeystoreKey
import com.wisdomose.journalbuddy.data.session.SessionStore
import com.wisdomose.journalbuddy.data.session.TokenSealer
import com.wisdomose.journalbuddy.passkey.PasskeyManager

/** The app's single set of long-lived objects, built once by [JournalBuddyApp]. */
class AppContainer(context: Context) {
    val session = SessionStore(context, TokenSealer(KeystoreKey::get))
    private val http = Http(BuildConfig.BASE_URL, session)
    val auth = AuthRepository(http.betterAuth, http.me, http.emailLinks, session)
    val passkeys = PasskeyManager(auth)
    val network = NetworkMonitor(context)
}
