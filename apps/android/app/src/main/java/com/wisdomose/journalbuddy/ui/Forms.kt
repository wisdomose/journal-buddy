package com.wisdomose.journalbuddy.ui

/** Client-side checks that mirror the server's, so the form can say what's wrong before sending. */
object Forms {
    /** Better Auth's `minPasswordLength` on the API. */
    const val MIN_PASSWORD_LENGTH = 10
    private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

    fun isFullEmail(value: String) = EMAIL.matches(value.trim())
    fun passwordLongEnough(value: String) = value.length >= MIN_PASSWORD_LENGTH

    /** 300 → "5:00", 42 → "0:42". */
    fun countdown(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }
}
