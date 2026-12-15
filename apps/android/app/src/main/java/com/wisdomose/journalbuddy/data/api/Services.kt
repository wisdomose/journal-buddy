package com.wisdomose.journalbuddy.data.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

/**
 * Better Auth's routes under /api/auth, written by hand: they are not in our OpenAPI document. The
 * generated Kotlin client for /api/v1 replaces [JournalService] in M2.
 */
interface BetterAuthService {
    @POST("api/auth/sign-up/email") suspend fun signUp(@Body body: SignUpBody): Response<JsonObject>
    @POST("api/auth/sign-in/email") suspend fun signIn(@Body body: SignInBody): Response<JsonObject>
    @POST("api/auth/sign-out") suspend fun signOut(@Body body: JsonObject = JsonObject(emptyMap())): Response<JsonObject>

    @POST("api/auth/email-otp/send-verification-otp") suspend fun sendCode(@Body body: SendCodeBody): Response<JsonObject>
    @POST("api/auth/email-otp/verify-email") suspend fun verifyEmail(@Body body: VerifyEmailBody): Response<JsonObject>
    @POST("api/auth/email-otp/request-password-reset") suspend fun requestReset(@Body body: EmailBody): Response<JsonObject>
    @POST("api/auth/email-otp/check-verification-otp") suspend fun checkCode(@Body body: CheckCodeBody): Response<JsonObject>
    @POST("api/auth/email-otp/reset-password") suspend fun resetPassword(@Body body: ResetPasswordBody): Response<JsonObject>

    @GET("api/auth/passkey/generate-register-options") suspend fun passkeyRegisterOptions(): Response<JsonObject>
    @POST("api/auth/passkey/verify-registration") suspend fun passkeyVerifyRegistration(@Body body: PasskeyRegistrationBody): Response<JsonObject>
    @GET("api/auth/passkey/generate-authenticate-options") suspend fun passkeyAuthenticateOptions(): Response<JsonObject>
    @POST("api/auth/passkey/verify-authentication") suspend fun passkeyVerifyAuthentication(@Body body: PasskeyAuthenticationBody): Response<JsonObject>
}

/** /api/v1, by hand until the generated client (M2). */
interface JournalService {
    @GET("api/v1/me") suspend fun me(): Response<MeDto>
    @POST("api/v1/auth/email-links/check") suspend fun checkEmailLink(@Body body: CheckEmailLinkBody): Response<EmailLinkStatusDto>
}

@Serializable data class SignUpBody(val name: String, val email: String, val password: String)
@Serializable data class SignInBody(val email: String, val password: String)
@Serializable data class EmailBody(val email: String)
@Serializable data class SendCodeBody(val email: String, val type: String)
@Serializable data class VerifyEmailBody(val email: String, val otp: String)
@Serializable data class CheckCodeBody(val email: String, val type: String, val otp: String)
@Serializable data class ResetPasswordBody(val email: String, val otp: String, val password: String)
@Serializable data class PasskeyRegistrationBody(val response: JsonObject, val name: String)
@Serializable data class PasskeyAuthenticationBody(val response: JsonObject)
@Serializable data class CheckEmailLinkBody(val kind: String, val email: String, val code: String)

@Serializable data class MeDto(val id: String, val email: String, val name: String, val emailVerified: Boolean)
@Serializable data class EmailLinkStatusDto(val status: String, val expiresAt: String? = null)

/** Better Auth's error body: `{ "code": "INVALID_OTP", "message": "Invalid OTP" }`. */
@Serializable data class BetterAuthErrorBody(val code: String? = null, val message: String? = null)
