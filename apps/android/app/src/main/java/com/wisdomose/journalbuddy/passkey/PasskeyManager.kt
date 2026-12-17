package com.wisdomose.journalbuddy.passkey

import android.app.Activity
import android.os.Build
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.data.auth.AuthError
import com.wisdomose.journalbuddy.data.auth.AuthRepository
import com.wisdomose.journalbuddy.data.auth.AuthResult

enum class PasskeyOutcome { Done, Cancelled, NoPasskey, Offline, Failed }

/**
 * Passkeys through androidx Credential Manager against Better Auth's passkey plugin.
 *
 * Better Auth's options JSON (from SimpleWebAuthn) is the WebAuthn JSON Credential Manager takes, so it
 * is passed through untouched, and Credential Manager's response JSON goes back to the verify endpoint
 * untouched. Credential Manager signs with the origin `android:apk-key-hash:<signing cert SHA-256>`,
 * which the API lists as an expected origin; it only creates or offers passkeys for the rpID if
 * https://journal.wisdomose.com/.well-known/assetlinks.json names this app and signing key.
 */
class PasskeyManager(private val auth: AuthRepository) {

    suspend fun register(activity: Activity): PasskeyOutcome {
        val options = when (val r = auth.passkeyRegistrationOptions()) {
            is AuthResult.Failed -> return r.error.toOutcome()
            is AuthResult.Ok -> r.value
        }
        val response = try {
            CredentialManager.create(activity).createCredential(activity, CreatePublicKeyCredentialRequest(options))
        } catch (_: CreateCredentialCancellationException) {
            return PasskeyOutcome.Cancelled
        } catch (_: CreateCredentialException) {
            return PasskeyOutcome.Failed
        }
        val json = (response as? CreatePublicKeyCredentialResponse)?.registrationResponseJson ?: return PasskeyOutcome.Failed
        return when (val r = auth.passkeyVerifyRegistration(json, deviceName(activity))) {
            is AuthResult.Failed -> r.error.toOutcome()
            is AuthResult.Ok -> PasskeyOutcome.Done
        }
    }

    suspend fun signIn(activity: Activity): PasskeyOutcome {
        val options = when (val r = auth.passkeyAuthenticationOptions()) {
            is AuthResult.Failed -> return r.error.toOutcome()
            is AuthResult.Ok -> r.value
        }
        val result = try {
            CredentialManager.create(activity).getCredential(
                activity,
                GetCredentialRequest(listOf(GetPublicKeyCredentialOption(options))),
            )
        } catch (_: GetCredentialCancellationException) {
            return PasskeyOutcome.Cancelled
        } catch (_: NoCredentialException) {
            return PasskeyOutcome.NoPasskey
        } catch (_: GetCredentialException) {
            return PasskeyOutcome.Failed
        }
        val json = (result.credential as? PublicKeyCredential)?.authenticationResponseJson ?: return PasskeyOutcome.Failed
        return when (val r = auth.passkeyVerifyAuthentication(json)) {
            is AuthResult.Failed -> r.error.toOutcome()
            is AuthResult.Ok -> PasskeyOutcome.Done
        }
    }

    private fun AuthError.toOutcome() = if (this == AuthError.Offline) PasskeyOutcome.Offline else PasskeyOutcome.Failed

    /** Shown in Account & security's passkey list ("Pixel 8"). */
    private fun deviceName(activity: Activity): String =
        Build.MODEL?.takeIf { it.isNotBlank() } ?: activity.getString(R.string.passkey_device_fallback)
}
