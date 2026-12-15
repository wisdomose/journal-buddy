package com.wisdomose.journalbuddy

import com.wisdomose.journalbuddy.links.EmailLink
import com.wisdomose.journalbuddy.links.EmailLinkKind
import com.wisdomose.journalbuddy.links.EmailLinkParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmailLinkParserTest {
    @Test fun `reads a verification link as the API writes it`() {
        assertEquals(
            EmailLink(EmailLinkKind.Verify, "alex@example.com", "482913"),
            EmailLinkParser.parse("https://journal.wisdomose.com/auth/verify?email=alex%40example.com&code=482913"),
        )
    }

    @Test fun `reads a reset link, in either parameter order, with a plus-addressed email`() {
        assertEquals(
            EmailLink(EmailLinkKind.Reset, "alex+fx@example.com", "736105"),
            EmailLinkParser.parse("https://journal.wisdomose.com/auth/reset?code=736105&email=alex%2Bfx%40example.com"),
        )
    }

    @Test fun `refuses other hosts, schemes, paths and malformed values`() {
        listOf(
            null,
            "",
            "https://evil.example/auth/verify?email=a%40b.c&code=123456",
            "http://journal.wisdomose.com/auth/verify?email=a%40b.c&code=123456",
            "https://journal.wisdomose.com/auth/other?email=a%40b.c&code=123456",
            "https://journal.wisdomose.com/auth/verify?email=a%40b.c&code=12345",
            "https://journal.wisdomose.com/auth/verify?email=a%40b.c&code=12345x",
            "https://journal.wisdomose.com/auth/verify?email=not-an-email&code=123456",
            "https://journal.wisdomose.com/auth/verify?code=123456",
            "https://journal.wisdomose.com/auth/verify",
            "not a url at all",
        ).forEach { assertNull(it, EmailLinkParser.parse(it)) }
    }

    @Test fun `each kind names Better Auth's email-OTP type and the API's link kind`() {
        assertEquals("email-verification", EmailLinkKind.Verify.otpType)
        assertEquals("forget-password", EmailLinkKind.Reset.otpType)
        assertEquals("verify", EmailLinkKind.Verify.wire)
        assertEquals("reset", EmailLinkKind.Reset.wire)
    }
}
