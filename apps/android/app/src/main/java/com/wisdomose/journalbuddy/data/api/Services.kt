package com.wisdomose.journalbuddy.data.api

import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path

/**
 * Better Auth's routes under /api/auth, written by hand: they are not in our OpenAPI document.
 * /api/v1 is the generated client (the :api-client module, `pnpm clients`).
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
    @GET("api/auth/passkey/list-user-passkeys") suspend fun passkeys(): Response<List<PasskeyBody>>
    @POST("api/auth/passkey/delete-passkey") suspend fun deletePasskey(@Body body: IdBody): Response<JsonObject>

    @POST("api/auth/change-password") suspend fun changePassword(@Body body: ChangePasswordBody): Response<JsonObject>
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
@Serializable data class PasskeyBody(val id: String, val name: String? = null, val createdAt: String? = null, val deviceType: String? = null)
@Serializable data class IdBody(val id: String)
@Serializable data class ChangePasswordBody(val currentPassword: String, val newPassword: String, val revokeOtherSessions: Boolean = false)

/** Better Auth's error body: `{ "code": "INVALID_OTP", "message": "Invalid OTP" }`. */
@Serializable data class BetterAuthErrorBody(val code: String? = null, val message: String? = null)

/**
 * The setup and variant PATCHes with a hand-built body. The generated models leave nulls out (the app's
 * JSON has `explicitNulls = false`), but a limit is cleared, or a variant's override handed back to the
 * setup, by sending `null` for it.
 */
interface PlaybookPatches {
    @PATCH("api/v1/setups/{id}")
    suspend fun updateSetup(@Path("id") id: String, @Body body: JsonObject, @Header("If-Match") ifMatch: String?): Response<SetupDto>

    @PATCH("api/v1/variants/{id}")
    suspend fun updateVariant(@Path("id") id: String, @Body body: JsonObject, @Header("If-Match") ifMatch: String?): Response<VariantDto>
}
