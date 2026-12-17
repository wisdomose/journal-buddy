package com.wisdomose.journalbuddy.calc

import com.wisdomose.journalbuddy.calc.TradeMath.Direction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigDecimal

/**
 * Log trade's risk line against the shared position-size cases: the numbers the sheet shows before a trade
 * syncs are the numbers the server will work out for it.
 */
class PreviewTest {
    private val pip = BigDecimal("0.0001")  // EURUSD, for the hand-written case below

    private fun cases(): List<JsonObject> {
        val dir = File(System.getProperty("calcCasesDir") ?: throw AssertionError("calcCasesDir is not set; run through Gradle"))
        val doc = Json.parseToJsonElement(File(dir, "position-size.json").readText()).jsonObject
        return doc.getValue("cases").jsonArray.map { it.jsonObject }
    }

    private fun JsonObject.dec(key: String) = BigDecimal(getValue(key).jsonPrimitive.content)
    private fun JsonObject.decOrNull(key: String) = getValue(key).let { if (it is JsonNull) null else BigDecimal(it.jsonPrimitive.content) }

    /** Decimals compare by value; null only matches null. */
    private fun assertValue(label: String, want: BigDecimal?, got: BigDecimal?) {
        if (want == null) return assertNull(label, got)
        assertTrue("$label: got ${got?.toPlainString()}, expected ${want.toPlainString()}", got != null && want.compareTo(got) == 0)
    }

    @Test
    fun `the risk line matches every position-size case`() {
        val all = cases()
        check(all.isNotEmpty())
        for (case in all) {
            val name = case.getValue("name").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            val expected = case.getValue("expected").jsonObject
            val line = Preview.line(
                equity = input.dec("equity"),
                sizing = if (input.getValue("risk_mode").jsonPrimitive.content == "pct") Preview.Sizing.Pct else Preview.Sizing.Amount,
                value = input.dec("risk_value"),
                direction = if (input.getValue("direction").jsonPrimitive.content == "long") Direction.LONG else Direction.SHORT,
                entry = input.dec("entry"),
                stop = input.dec("stop"),
                target = input.decOrNull("target"),
                specs = Preview.Specs(input.dec("contract_size"), input.dec("size_step"), input.dec("pip_size")),
                rate = input.dec("rate"),
            )
            val size = expected["size"]
            if (size == null || size is JsonNull || BigDecimal(size.jsonPrimitive.content).signum() == 0) {
                assertNull("$name: no line when nothing can be sized", line)
                continue
            }
            requireNotNull(line) { "$name: no line" }
            assertEquals("$name: size", 0, BigDecimal(size.jsonPrimitive.content).compareTo(line.size))
            assertEquals("$name: risk", 0, expected.dec("risk_amount").compareTo(line.riskAmount))
            assertValue("$name: risk %", expected.decOrNull("risk_pct"), line.riskPct)
            assertValue("$name: planned R", expected.decOrNull("planned_r"), line.plannedR)
            assertValue("$name: stop pips", expected.decOrNull("stop_pips"), line.stopPips)
        }
    }

    @Test
    fun `lots given directly round down to the size step and show what they risk`() {
        val line = Preview.line(
            equity = BigDecimal("38400.00"),
            sizing = Preview.Sizing.Lots,
            value = BigDecimal("1.207"),
            direction = Direction.LONG,
            entry = BigDecimal("1.08450"),
            stop = BigDecimal("1.08290"),
            target = BigDecimal("1.08866"),
            specs = Preview.Specs(BigDecimal("100000"), BigDecimal("0.01"), pip),
            rate = BigDecimal.ONE,
        )!!
        assertEquals("1.2", line.size.toPlainString())
        assertEquals("192.00", line.riskAmount.toPlainString())
        assertEquals("0.50", line.riskPct!!.toPlainString())
        assertEquals(0, BigDecimal("2.6").compareTo(line.plannedR!!))
        assertEquals(0, BigDecimal("16").compareTo(line.stopPips))
    }
}
