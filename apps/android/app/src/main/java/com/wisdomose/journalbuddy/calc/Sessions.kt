package com.wisdomose.journalbuddy.calc

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Built-in sessions (PLAN.md §5), the app's copy of the API's `sessionAt`. Each is read on its own
 * city's wall clock, so it follows that city's clock changes. Start included, end excluded.
 */
object Sessions {
    enum class Session(val wire: String) { ASIA("asia"), LONDON("london"), NEW_YORK("new_york"), OVERLAP("overlap") }

    data class Hours(val zone: ZoneId, val start: LocalTime, val end: LocalTime)

    val ASIA = Hours(ZoneId.of("Asia/Tokyo"), LocalTime.of(9, 0), LocalTime.of(18, 0))
    val LONDON = Hours(ZoneId.of("Europe/London"), LocalTime.of(8, 0), LocalTime.of(17, 0))
    val NEW_YORK = Hours(ZoneId.of("America/New_York"), LocalTime.of(8, 0), LocalTime.of(17, 0))

    private fun inside(at: Instant, hours: Hours): Boolean {
        val time = at.atZone(hours.zone).toLocalTime()
        return !time.isBefore(hours.start) && time.isBefore(hours.end)
    }

    /** London and New York together are Overlap; Asia and London together are London; else none. */
    fun sessionAt(at: Instant): Session? {
        val london = inside(at, LONDON)
        val newYork = inside(at, NEW_YORK)
        return when {
            london && newYork -> Session.OVERLAP
            london -> Session.LONDON
            newYork -> Session.NEW_YORK
            inside(at, ASIA) -> Session.ASIA
            else -> null
        }
    }
}
