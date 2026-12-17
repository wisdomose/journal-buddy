package com.wisdomose.journalbuddy.ui

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale

/**
 * How numbers and dates read on screen. Amounts arrive as decimal strings and stay [BigDecimal]; nothing
 * here does arithmetic beyond rounding for display. Signs use the true minus (−), as the frames do.
 */
object Format {
    const val MINUS = "−"
    private val symbols = DecimalFormatSymbols(Locale.UK)

    private fun grouped(decimals: Int) = DecimalFormat(if (decimals == 0) "#,##0" else "#,##0." + "0".repeat(decimals), symbols)

    fun dec(value: String?): BigDecimal? = value?.let { runCatching { BigDecimal(it) }.getOrNull() }

    private fun sign(v: BigDecimal, signed: Boolean) = when {
        v.signum() < 0 -> MINUS
        signed && v.signum() > 0 -> "+"
        else -> ""
    }

    /** "+2.6R", "−0.31R": up to two decimals, at least one. */
    fun r(value: BigDecimal?, signed: Boolean = true): String {
        if (value == null) return "—"
        val v = value.setScale(2, RoundingMode.HALF_EVEN)
        val plain = v.abs().stripTrailingZeros().let { if (it.scale() < 1) it.setScale(1) else it }.toPlainString()
        return sign(v, signed) + plain + "R"
    }

    fun r(value: String?, signed: Boolean = true) = r(dec(value), signed)

    private val SYMBOLS = mapOf("USD" to "$", "EUR" to "€", "GBP" to "£", "JPY" to "¥", "NGN" to "₦", "AUD" to "A$", "CAD" to "C$", "CHF" to "CHF ")

    /** "$1,286", "+$312.40", "−€72.00"; a currency without a symbol is written after the amount. */
    fun money(value: BigDecimal?, currency: String, decimals: Int = 2, signed: Boolean = false): String {
        if (value == null) return "—"
        val v = value.setScale(decimals, RoundingMode.HALF_EVEN)
        val body = grouped(decimals).format(v.abs())
        val symbol = SYMBOLS[currency]
        return sign(v, signed) + if (symbol != null) symbol + body else "$body $currency"
    }

    fun money(value: String?, currency: String, decimals: Int = 2, signed: Boolean = false) = money(dec(value), currency, decimals, signed)

    /** Whole amounts without decimals ("$192"), others with two ("$98.90"). */
    fun moneyShort(value: BigDecimal?, currency: String, signed: Boolean = false): String =
        money(value, currency, if (value != null && value.stripTrailingZeros().scale() <= 0) 0 else 2, signed)

    /** A plain number with grouping, for inputs' companions: "38,410". */
    fun number(value: BigDecimal, decimals: Int = 0): String = grouped(decimals).format(value.setScale(decimals, RoundingMode.HALF_EVEN))

    /** Percent to at most two decimals: "0.39%". */
    fun pct(value: BigDecimal?): String = value?.setScale(2, RoundingMode.HALF_EVEN)?.stripTrailingZeros()?.toPlainString()?.plus("%") ?: "—"

    fun lots(value: BigDecimal): String = value.stripTrailingZeros().let { if (it.scale() < 2) it.setScale(2) else it }.toPlainString()

    private val dayShort = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    private val dayLong = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    private val monthDay = DateTimeFormatter.ofPattern("MMM d", Locale.UK)
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
    private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
    private val month = DateTimeFormatter.ofPattern("MMMM", Locale.UK)
    private val weekdayDate = DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.UK)

    /** "Fri 11 Dec". */
    fun day(date: LocalDate): String = dayShort.format(date)
    fun day(date: String): String = runCatching { day(LocalDate.parse(date)) }.getOrDefault(date)

    /** "Wednesday, 9 Dec". */
    fun weekdayDate(date: LocalDate): String = weekdayDate.format(date)

    /** "2 Dec 2026". */
    fun date(date: LocalDate): String = dayLong.format(date)
    fun date(at: String, zone: ZoneId): String = runCatching { date(Instant.parse(at).atZone(zone).toLocalDate()) }.getOrDefault(at)

    /** "Dec 11". */
    fun monthDay(date: String): String = runCatching { monthDay.format(LocalDate.parse(date)) }.getOrDefault(date)

    fun time(at: String, zone: ZoneId): String = runCatching { time.format(Instant.parse(at).atZone(zone)) }.getOrDefault("")

    fun monthYear(date: LocalDate): String = monthYear.format(date)
    fun month(date: LocalDate): String = month.format(date)

    fun weekNumber(date: LocalDate): Int = date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

    /** "7–11 Dec"; across months "30 Nov – 4 Dec". */
    fun range(from: LocalDate, to: LocalDate): String =
        if (from.month == to.month) "${from.dayOfMonth}–${to.dayOfMonth} ${DateTimeFormatter.ofPattern("MMM", Locale.UK).format(to)}"
        else "${DateTimeFormatter.ofPattern("d MMM", Locale.UK).format(from)} – ${DateTimeFormatter.ofPattern("d MMM", Locale.UK).format(to)}"

    /** "1h 38m", "3d 2h", "12m". */
    fun held(from: String, to: String): String = runCatching {
        val d = Duration.between(Instant.parse(from), Instant.parse(to))
        when {
            d.toDays() > 0 -> "${d.toDays()}d ${d.toHoursPart()}h"
            d.toHours() > 0 -> "${d.toHours()}h ${d.toMinutesPart()}m"
            else -> "${d.toMinutes()}m"
        }
    }.getOrDefault("")
}
