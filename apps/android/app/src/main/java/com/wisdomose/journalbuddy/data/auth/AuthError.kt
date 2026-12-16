package com.wisdomose.journalbuddy.data.auth

/** What a failed auth call means to the screens. */
sealed interface AuthError {
    data object Offline : AuthError
    /** Better Auth's limiter said no; `X-Retry-After` gives the seconds left. */
    data class RateLimited(val retryAfterSeconds: Int) : AuthError
    data object WrongPassword : AuthError
    data object EmailNotVerified : AuthError
    data object EmailInUse : AuthError
    data object InvalidEmail : AuthError
    data object PasswordTooShort : AuthError
    data object WrongCode : AuthError
    data object CodeExpired : AuthError
    data object TooManyCodeAttempts : AuthError
    data object Unauthorized : AuthError
    data class Other(val status: Int, val code: String?) : AuthError

    companion object {
        /** Maps an HTTP status and Better Auth error code (`body.code`) to the case the UI shows. */
        fun from(status: Int, code: String?, retryAfter: String? = null): AuthError = when {
            status == 429 -> RateLimited(retryAfter?.toIntOrNull()?.coerceAtLeast(1) ?: 300)
            code == "INVALID_EMAIL_OR_PASSWORD" || code == "INVALID_PASSWORD" -> WrongPassword
            code == "EMAIL_NOT_VERIFIED" -> EmailNotVerified
            code != null && code.startsWith("USER_ALREADY_EXISTS") -> EmailInUse
            code == "INVALID_EMAIL" -> InvalidEmail
            code == "PASSWORD_TOO_SHORT" -> PasswordTooShort
            code == "INVALID_OTP" -> WrongCode
            code == "OTP_EXPIRED" -> CodeExpired
            code == "TOO_MANY_ATTEMPTS" -> TooManyCodeAttempts
            status == 401 -> Unauthorized
            else -> Other(status, code)
        }
    }
}

sealed interface AuthResult<out T> {
    data class Ok<T>(val value: T) : AuthResult<T>
    data class Failed(val error: AuthError) : AuthResult<Nothing>
}
