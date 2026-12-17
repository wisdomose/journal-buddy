package com.wisdomose.journalbuddy.ui

import androidx.annotation.Keep
import androidx.annotation.StringRes
import com.wisdomose.journalbuddy.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * The preset periods of `Sheet — Date range`, each up to [today] (the user's trading day). [key] names the
 * preset in stored keys; kept so a minified build names it the same.
 */
@Keep
enum class RangePreset(val key: String, @StringRes val label: Int) {
    ThisWeek("week", R.string.range_this_week),
    ThisMonth("month", R.string.range_this_month),
    Last90Days("last90", R.string.range_last_90),
    ThisYear("year", R.string.range_this_year);

    fun from(today: LocalDate): LocalDate = when (this) {
        ThisWeek -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        ThisMonth -> today.withDayOfMonth(1)
        Last90Days -> today.minusDays(89)
        ThisYear -> today.withDayOfYear(1)
    }

    fun matches(from: LocalDate?, to: LocalDate?, today: LocalDate) = from == from(today) && to == today
}
