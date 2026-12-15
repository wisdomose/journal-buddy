package com.wisdomose.journalbuddy

import com.wisdomose.journalbuddy.data.auth.AuthError
import com.wisdomose.journalbuddy.ui.Forms
import com.wisdomose.journalbuddy.ui.components.sanitiseCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormsTest {
    @Test fun `password must be at least 10 characters, as the API requires`() {
        assertFalse(Forms.passwordLongEnough("123456789"))
        assertTrue(Forms.passwordLongEnough("1234567890"))
    }

    @Test fun `a full email has a dot in the domain`() {
        assertTrue(Forms.isFullEmail("you@example.com"))
        assertTrue(Forms.isFullEmail("  you@example.com "))
        assertFalse(Forms.isFullEmail("you@example"))
        assertFalse(Forms.isFullEmail("you example.com"))
    }

    @Test fun `countdown reads minutes and seconds`() {
        assertEquals("4:59", Forms.countdown(299))
        assertEquals("0:42", Forms.countdown(42))
        assertEquals("0:00", Forms.countdown(-3))
    }

    @Test fun `code input keeps six digits from typing or pasting`() {
        assertEquals("482913", sanitiseCode("482 913"))
        assertEquals("123456", sanitiseCode("1234567890"))
        assertEquals("12", sanitiseCode("a1b2"))
    }

    @Test fun `Better Auth error codes map to what the screens show`() {
        assertEquals(AuthError.WrongPassword, AuthError.from(401, "INVALID_EMAIL_OR_PASSWORD"))
        assertEquals(AuthError.EmailNotVerified, AuthError.from(403, "EMAIL_NOT_VERIFIED"))
        assertEquals(AuthError.EmailInUse, AuthError.from(422, "USER_ALREADY_EXISTS_USE_ANOTHER_EMAIL"))
        assertEquals(AuthError.PasswordTooShort, AuthError.from(400, "PASSWORD_TOO_SHORT"))
        assertEquals(AuthError.WrongCode, AuthError.from(400, "INVALID_OTP"))
        assertEquals(AuthError.CodeExpired, AuthError.from(400, "OTP_EXPIRED"))
        assertEquals(AuthError.TooManyCodeAttempts, AuthError.from(403, "TOO_MANY_ATTEMPTS"))
        assertEquals(AuthError.RateLimited(287), AuthError.from(429, null, "287"))
        assertEquals(AuthError.RateLimited(300), AuthError.from(429, null, null))
        assertEquals(AuthError.Unauthorized, AuthError.from(401, null))
        assertEquals(AuthError.Other(500, "X"), AuthError.from(500, "X"))
    }
}
