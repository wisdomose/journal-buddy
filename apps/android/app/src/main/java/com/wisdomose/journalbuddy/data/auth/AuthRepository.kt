package com.wisdomose.journalbuddy.data.auth

import com.wisdomose.journalbuddy.api.apis.AuthApi
import com.wisdomose.journalbuddy.api.apis.MeApi
import com.wisdomose.journalbuddy.api.models.CheckEmailLinkDto
import com.wisdomose.journalbuddy.api.models.EmailLinkStatusDto
import com.wisdomose.journalbuddy.api.models.MeDto
import com.wisdomose.journalbuddy.data.api.BetterAuthErrorBody
import com.wisdomose.journalbuddy.data.api.BetterAuthService
import com.wisdomose.journalbuddy.data.api.ChangePasswordBody
import com.wisdomose.journalbuddy.data.api.CheckCodeBody
import com.wisdomose.journalbuddy.data.api.IdBody
import com.wisdomose.journalbuddy.data.api.PasskeyBody
import com.wisdomose.journalbuddy.data.api.EmailBody
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.api.PasskeyAuthenticationBody
import com.wisdomose.journalbuddy.data.api.PasskeyRegistrationBody
import com.wisdomose.journalbuddy.data.api.ResetPasswordBody
import com.wisdomose.journalbuddy.data.api.SendCodeBody
import com.wisdomose.journalbuddy.data.api.SignInBody
import com.wisdomose.journalbuddy.data.api.SignUpBody
import com.wisdomose.journalbuddy.data.api.VerifyEmailBody
import com.wisdomose.journalbuddy.data.session.TokenStore
import com.wisdomose.journalbuddy.links.EmailLinkKind
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import retrofit2.Response
import java.io.IOException

enum class LinkStatus { Valid, Expired, Used }

/** Every sign-in call the app makes, against Better Auth (/api/auth) and /api/v1. */
class AuthRepository(
    private val betterAuth: BetterAuthService,
    private val me: MeApi,
    private val emailLinks: AuthApi,
    private val session: TokenStore,
) {
    suspend fun hasSession(): Boolean = session.token() != null

    suspend fun signIn(email: String, password: String): AuthResult<Unit> =
        call { betterAuth.signIn(SignInBody(email.trim(), password)) }.keepSession()

    suspend fun signUp(name: String, email: String, password: String): AuthResult<Unit> =
        call { betterAuth.signUp(SignUpBody(name.trim(), email.trim(), password)) }.map { }

    suspend fun verifyEmail(email: String, code: String): AuthResult<Unit> =
        call { betterAuth.verifyEmail(VerifyEmailBody(email.trim(), code)) }.keepSession()

    suspend fun resendVerification(email: String): AuthResult<Unit> =
        call { betterAuth.sendCode(SendCodeBody(email.trim(), EmailLinkKind.Verify.otpType)) }.map { }

    suspend fun requestReset(email: String): AuthResult<Unit> =
        call { betterAuth.requestReset(EmailBody(email.trim())) }.map { }

    /** Checks a typed reset code without using it up, before asking for the new password. */
    suspend fun checkResetCode(email: String, code: String): AuthResult<Unit> =
        call { betterAuth.checkCode(CheckCodeBody(email.trim(), EmailLinkKind.Reset.otpType, code)) }.map { }

    /** Sets the new password, then signs in with it. */
    suspend fun resetPassword(email: String, code: String, password: String): AuthResult<Unit> =
        when (val reset = call { betterAuth.resetPassword(ResetPasswordBody(email.trim(), code, password)) }) {
            is AuthResult.Failed -> reset
            is AuthResult.Ok -> signIn(email, password)
        }

    suspend fun checkLink(kind: EmailLinkKind, email: String, code: String): AuthResult<LinkStatus> =
        call { emailLinks.emailLinkCheck(CheckEmailLinkDto(CheckEmailLinkDto.Kind.entries.first { it.value == kind.wire }, email, code)) }.map {
            when (it.status) {
                EmailLinkStatusDto.Status.valid -> LinkStatus.Valid
                EmailLinkStatusDto.Status.used -> LinkStatus.Used
                EmailLinkStatusDto.Status.expired -> LinkStatus.Expired
                // A status a newer API added: the link can't be used as it is, so offer a fresh one.
                EmailLinkStatusDto.Status.unknown_default_open_api -> LinkStatus.Expired
            }
        }

    /** Sends a fresh code and link of the same kind (Expired / Already used screens). */
    suspend fun resend(kind: EmailLinkKind, email: String): AuthResult<Unit> = when (kind) {
        EmailLinkKind.Verify -> resendVerification(email)
        EmailLinkKind.Reset -> requestReset(email)
    }

    suspend fun me(): AuthResult<MeDto> = call { me.meMe() }.map { it }

    suspend fun signOut() {
        // Best effort: the token is forgotten on the phone either way.
        try { betterAuth.signOut() } catch (_: java.io.IOException) { }
        session.clear()
    }

    suspend fun takePasskeyOffer(): Boolean = session.takePasskeyOffer()

    // Passkeys: the options are handed to Credential Manager as they come; its result goes back as-is.

    suspend fun passkeyRegistrationOptions(): AuthResult<String> =
        call { betterAuth.passkeyRegisterOptions() }.map { it.toString() }

    suspend fun passkeyVerifyRegistration(responseJson: String, name: String): AuthResult<Unit> =
        call { betterAuth.passkeyVerifyRegistration(PasskeyRegistrationBody(parse(responseJson), name)) }.map { }

    suspend fun passkeyAuthenticationOptions(): AuthResult<String> =
        call { betterAuth.passkeyAuthenticateOptions() }.map { it.toString() }

    suspend fun passkeyVerifyAuthentication(responseJson: String): AuthResult<Unit> =
        call { betterAuth.passkeyVerifyAuthentication(PasskeyAuthenticationBody(parse(responseJson))) }.keepSession()

    suspend fun passkeys(): AuthResult<List<PasskeyBody>> = call { betterAuth.passkeys() }.map { it }

    suspend fun deletePasskey(id: String): AuthResult<Unit> = call { betterAuth.deletePasskey(IdBody(id)) }.map { }

    /** Other sessions stay signed in; this one keeps its token. */
    suspend fun changePassword(current: String, new: String): AuthResult<Unit> =
        call { betterAuth.changePassword(ChangePasswordBody(current, new)) }.map { }

    private fun parse(json: String): JsonObject = JbJson.parseToJsonElement(json).jsonObject

    /** Stores the token Better Auth returns in `set-auth-token` after a successful sign-in. */
    private suspend fun AuthResult<Headed<*>>.keepSession(): AuthResult<Unit> = when (this) {
        is AuthResult.Failed -> this
        is AuthResult.Ok -> {
            val token = value.authToken
            if (token == null) AuthResult.Failed(AuthError.Other(200, "NO_SESSION_TOKEN"))
            else { session.save(token); AuthResult.Ok(Unit) }
        }
    }

    private suspend fun <T> call(block: suspend () -> Response<T>): AuthResult<Headed<T>> = try {
        val response = block()
        val body = response.body()
        if (response.isSuccessful && body != null) {
            AuthResult.Ok(Headed(body, response.headers()["set-auth-token"]))
        } else {
            val error = response.errorBody()?.string()?.let {
                runCatching { JbJson.decodeFromString<BetterAuthErrorBody>(it) }.getOrNull()
            }
            AuthResult.Failed(AuthError.from(response.code(), error?.code, response.headers()["x-retry-after"]))
        }
    } catch (_: IOException) {
        AuthResult.Failed(AuthError.Offline)
    }

    private inline fun <T, R> AuthResult<Headed<T>>.map(transform: (T) -> R): AuthResult<R> = when (this) {
        is AuthResult.Failed -> this
        is AuthResult.Ok -> AuthResult.Ok(transform(value.body))
    }
}

/** A response body with the session token header, when the call returned one. */
class Headed<T>(val body: T, val authToken: String?)
