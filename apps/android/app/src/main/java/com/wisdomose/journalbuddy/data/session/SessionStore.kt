package com.wisdomose.journalbuddy.data.session

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** What the auth code needs from session storage; [SessionStore] on the phone, a fake in tests. */
interface TokenStore {
    suspend fun token(): String?
    suspend fun save(token: String)
    suspend fun clear()
    suspend fun takePasskeyOffer(): Boolean
}

/** What the HTTP interceptors need: the token without suspending, and a way to end the session. */
interface SessionGate {
    fun tokenBlocking(): String?
    fun markEnded()
}

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "session")

/**
 * The Better Auth session token (from the `set-auth-token` header), sealed with a Keystore key and kept
 * in DataStore. A copy sits in memory so OkHttp's interceptors can read it without suspending.
 */
class SessionStore(private val context: Context, private val sealer: TokenSealer) : TokenStore, SessionGate {
    private val tokenKey = stringPreferencesKey("token_sealed")
    private val passkeyOfferedKey = booleanPreferencesKey("passkey_offered")

    @Volatile private var cached: String? = null
    @Volatile private var loaded = false

    private val _ended = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Emits when the server stops accepting the token: the app shows "Session ended". */
    val ended: SharedFlow<Unit> = _ended

    /** Blocking read for interceptors (never called on the main thread). */
    override fun tokenBlocking(): String? = if (loaded) cached else runBlocking { token() }

    override suspend fun token(): String? {
        if (!loaded) {
            val sealed = context.sessionDataStore.data.first()[tokenKey]
            cached = sealed?.let(sealer::open)
            loaded = true
        }
        return cached
    }

    suspend fun hasToken(): Boolean = token() != null

    override suspend fun save(token: String) {
        context.sessionDataStore.edit { it[tokenKey] = sealer.seal(token) }
        cached = token
        loaded = true
    }

    override suspend fun clear() {
        context.sessionDataStore.edit { it.remove(tokenKey) }
        cached = null
        loaded = true
    }

    override fun markEnded() {
        runBlocking { clear() }
        _ended.tryEmit(Unit)
    }

    /** "After the first sign-in the app offers Add passkey" (plan §4): offered once per install. */
    override suspend fun takePasskeyOffer(): Boolean {
        var first = false
        context.sessionDataStore.edit {
            first = it[passkeyOfferedKey] != true
            it[passkeyOfferedKey] = true
        }
        return first
    }
}
