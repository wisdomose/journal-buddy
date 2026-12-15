package com.wisdomose.journalbuddy.links

import androidx.annotation.Keep
import java.net.URI
import java.net.URLDecoder

/**
 * The two emails with a code and a link (plan §4). `otpType` is Better Auth's email-OTP type.
 *
 * Kept by R8 because it is a navigation route argument (`EmailLinkRoute`): type-safe Navigation finds
 * an enum argument's class at runtime by its fully-qualified name, so a renamed or unboxed enum
 * crashes the release build on its first frame. Every enum used in a route needs `@Keep`.
 */
@Keep
enum class EmailLinkKind(val wire: String, val otpType: String, val path: String) {
    Verify("verify", "email-verification", "/auth/verify"),
    Reset("reset", "forget-password", "/auth/reset"),
}

data class EmailLink(val kind: EmailLinkKind, val email: String, val code: String)

object EmailLinkParser {
    const val HOST = "journal.wisdomose.com"
    private val CODE = Regex("^\\d{6}$")

    /**
     * Reads `https://journal.wisdomose.com/auth/verify?email=…&code=…` (or `/auth/reset`), as the App
     * Link delivers it. Anything else (other host, missing or malformed values) is null.
     */
    fun parse(link: String?): EmailLink? {
        if (link.isNullOrBlank()) return null
        val uri = runCatching { URI(link) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host != HOST) return null
        val kind = EmailLinkKind.entries.firstOrNull { it.path == uri.rawPath } ?: return null
        val query = parseQuery(uri.rawQuery ?: return null)
        val email = query["email"]?.trim()?.takeIf { it.contains('@') } ?: return null
        val code = query["code"]?.trim()?.takeIf { CODE.matches(it) } ?: return null
        return EmailLink(kind, email, code)
    }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) null
            else URLDecoder.decode(part.substring(0, i), "UTF-8") to URLDecoder.decode(part.substring(i + 1), "UTF-8")
        }.toMap()
}
