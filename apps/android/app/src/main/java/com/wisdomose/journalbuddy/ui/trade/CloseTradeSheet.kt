package com.wisdomose.journalbuddy.ui.trade

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.calc.TradeMath
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.GreyBox
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.theme.JbColors
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Closes what is left of an open trade with one exit (allowed offline for any open trade, PLAN.md §9). There
 * is no frame for it; it is built from the sheet parts the frames use.
 */
@Composable
fun CloseTradeSheet(t: TradeDto, zone: ZoneId, onClose: (price: String, at: String) -> Unit, onDismiss: () -> Unit) {
    val now = ZonedDateTime.now(zone)
    var price by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(now.toLocalDate().toString()) }
    var time by remember { mutableStateOf(now.toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString()) }
    val left = BigDecimal(t.propertySize).subtract(t.exits.fold(BigDecimal.ZERO) { s, e -> s.add(BigDecimal(e.propertySize)) })
    val p = price.trim().takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it) }.getOrNull() }
    val at = runCatching { LocalDate.parse(date.trim()).atTime(LocalTime.parse(time.trim())).atZone(zone).toInstant() }.getOrNull()
    val opened = runCatching { java.time.Instant.parse(t.openedAt) }.getOrNull()
    val valid = p != null && at != null && (opened == null || !at.isBefore(opened))

    JbSheet(stringResource(R.string.close_trade), onDismiss) {
        InputField(price, { price = it }, label = stringResource(R.string.close_exit_price), number = true, big = true, tag = "close-price")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InputField(date, { date = it }, Modifier.weight(1f), label = stringResource(R.string.close_date), placeholder = now.toLocalDate().toString(), error = at == null, size = 15)
            InputField(time, { time = it }, Modifier.width(110.dp), label = stringResource(R.string.log_at), placeholder = now.toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString(), error = at == null, size = 15)
        }
        GreyBox {
            Text(stringResource(R.string.close_closes, Format.lots(left)), style = text(14, FontWeight.Medium))
            if (p != null) {
                val stop = t.stopPriceInitial ?: t.stopPrice
                val r = stop?.let {
                    val exits = t.exits.map { e -> TradeMath.Exit(BigDecimal(e.price), BigDecimal(e.propertySize)) } + TradeMath.Exit(p, left)
                    TradeMath.realizedR(if (t.direction == TradeDto.Direction.short) TradeMath.Direction.SHORT else TradeMath.Direction.LONG, BigDecimal(t.entryPrice), BigDecimal(it), exits)
                }
                if (r != null) Text(Format.r(r), style = text(13, FontWeight.Medium, resultColor(r.signum())))
            }
        }
        PrimaryButton(stringResource(R.string.close_trade), onClick = { onClose(p!!.toPlainString(), at!!.truncatedTo(ChronoUnit.MILLIS).toString()) }, enabled = valid, modifier = Modifier.testTag("close-confirm"))
    }
}
