package com.wisdomose.journalbuddy.data

import java.security.SecureRandom

/**
 * UUIDv7 (RFC 9562 §5.7) for everything the phone creates: trades, exits, screenshots. The first 48 bits
 * are the Unix time in milliseconds, so ids sort by creation time as the server's do (`uuid` v7 on the
 * API). Within one millisecond the 12 bits after the version count up from a random start (the RFC's
 * "fixed bit-length dedicated counter", method 1), so ids made in a burst still sort in order; if they
 * run out, the time is moved on by a millisecond. The remaining 62 bits are random.
 *
 * java.util.UUID has no v7 generator on Android's API levels, and the format is 40 lines, so it is
 * written here rather than added as a dependency; [UuidV7Test] checks the layout against the RFC.
 */
class UuidV7(private val clock: () -> Long = System::currentTimeMillis, private val random: SecureRandom = SecureRandom()) {
    private var lastMillis = -1L
    private var counter = 0

    @Synchronized
    fun next(): String {
        var millis = clock()
        if (millis <= lastMillis) {
            millis = lastMillis
            counter += 1
            if (counter > 0xFFF) {
                millis += 1
                counter = random.nextInt(0x800)
            }
        } else {
            // A random start in the lower half leaves room to count up within the millisecond.
            counter = random.nextInt(0x800)
        }
        lastMillis = millis

        val msb = (millis and 0xFFFF_FFFF_FFFFL shl 16) or (0x7L shl 12) or counter.toLong()
        val lsb = (random.nextLong() and 0x3FFF_FFFF_FFFF_FFFFL) or (0x2L shl 62)
        return format(msb, lsb)
    }

    companion object {
        private val shared = UuidV7()

        /** A new id from the process-wide generator. */
        fun new(): String = shared.next()

        /** The Unix milliseconds an id was made at. */
        fun millisOf(id: String): Long = id.replace("-", "").substring(0, 12).toLong(16)

        private fun hex(value: Long, digits: Int): String = java.lang.Long.toHexString(value).padStart(16, '0').takeLast(digits)

        private fun format(msb: Long, lsb: Long): String =
            "${hex(msb ushr 32, 8)}-${hex(msb ushr 16, 4)}-${hex(msb, 4)}-${hex(lsb ushr 48, 4)}-${hex(lsb, 12)}"
    }
}
