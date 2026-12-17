package com.wisdomose.journalbuddy.calc

import com.wisdomose.journalbuddy.calc.TradeMath.Direction
import com.wisdomose.journalbuddy.calc.TradeMath.Exit
import com.wisdomose.journalbuddy.calc.TradeMath.RiskMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.math.BigDecimal
import java.time.Instant

/**
 * Runs the shared cases in spec/calc-cases (read in place; Gradle passes the directory as the
 * `calcCasesDir` system property) for every file whose `platforms` include "android". The expected
 * values live only in those files; the API's tests read the same ones.
 */
@RunWith(Parameterized::class)
class CalcCasesTest(private val label: String, private val area: String, private val input: JsonObject, private val expected: JsonObject) {

    companion object {
        /** The areas whose formulas the app has. A file marked for android with another area fails. */
        private val AREAS = setOf("position-size", "r-multiples", "pips", "pnl", "sessions", "fx-rates")

        private fun casesDir(): File {
            val path = System.getProperty("calcCasesDir") ?: throw AssertionError("calcCasesDir is not set; run through Gradle")
            return File(path).also { assertTrue("$it is missing", it.isDirectory) }
        }

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> {
            val files = casesDir().listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
            assertTrue("no case files", files.isNotEmpty())
            return files.flatMap { file ->
                val doc = Json.parseToJsonElement(file.readText()).jsonObject
                val platforms = doc.getValue("platforms").jsonArray.map { it.jsonPrimitive.content }
                if ("android" !in platforms) return@flatMap emptyList()
                val area = doc.getValue("area").jsonPrimitive.content
                assertTrue("${file.name}: the app has no formula for area \"$area\"", area in AREAS)
                assertTrue("${file.name}: no rounding header", doc["rounding"] is JsonObject)
                doc.getValue("cases").jsonArray.map { c ->
                    val case = c.jsonObject
                    arrayOf<Any>("${file.name}: ${case.getValue("name").jsonPrimitive.content}", area, case.getValue("input").jsonObject, case.getValue("expected").jsonObject)
                }
            }
        }
    }

    private fun JsonObject.dec(key: String): BigDecimal? = this[key].let { if (it == null || it is JsonNull) null else BigDecimal(it.jsonPrimitive.content) }
    private fun JsonObject.req(key: String): BigDecimal = dec(key) ?: throw AssertionError("$label: $key is missing")
    private fun JsonObject.str(key: String): String? = this[key].let { if (it == null || it is JsonNull) null else it.jsonPrimitive.content }
    private fun direction() = if (input.str("direction") == "long") Direction.LONG else Direction.SHORT
    private fun exits(element: JsonElement?) = (element as JsonArray).map { e -> Exit(e.jsonObject.req("price"), e.jsonObject.req("size")) }

    /** Compared by value, so "1.085" equals "1.0850"; the cases pin the rounding. */
    private fun check(field: String, actual: BigDecimal?) {
        val want = expected.dec(field)
        if (want == null) {
            assertNull("$label: $field", actual)
            return
        }
        assertNotNull("$label: $field", actual)
        assertTrue("$label: $field: got ${actual!!.toPlainString()}, expected ${want.toPlainString()}", actual.compareTo(want) == 0)
    }

    @Test
    fun matches() {
        when (area) {
            "position-size" -> {
                val money = TradeMath.riskMoney(input.req("equity"), if (input.str("risk_mode") == "pct") RiskMode.PCT else RiskMode.AMOUNT, input.req("risk_value"))
                check("risk_money", TradeMath.money(money))
                val size = TradeMath.positionSize(money, input.req("entry"), input.req("stop"), input.req("contract_size"), input.req("rate"), input.req("size_step"))
                check("size", size)
                check("risk_amount", size?.let { TradeMath.riskAmount(input.req("entry"), input.req("stop"), it, input.req("contract_size"), input.req("rate")) })
                check("stop_pips", TradeMath.pipsBetween(input.req("entry"), input.req("stop"), input.req("pip_size")))
                check("planned_r", TradeMath.plannedR(direction(), input.req("entry"), input.req("stop"), input.dec("target")))
            }
            "r-multiples" -> {
                check("stop_distance", TradeMath.stopDistance(input.req("entry"), input.req("stop_initial")))
                check("planned_r", TradeMath.plannedR(direction(), input.req("entry"), input.req("stop_initial"), input.dec("target")))
                check("realized_r", TradeMath.realizedR(direction(), input.req("entry"), input.req("stop_initial"), exits(input["exits"])))
            }
            "pips" -> {
                val entry = input.req("entry")
                val pip = input.req("pip_size")
                check("stop_pips", input.dec("stop")?.let { TradeMath.pipsBetween(entry, it, pip) })
                check("target_pips", input.dec("target")?.let { TradeMath.pipsBetween(entry, it, pip) })
                check("result_pips", input.dec("exit")?.let { TradeMath.resultPips(direction(), entry, it, pip) })
            }
            "pnl" -> {
                val gross = TradeMath.grossPnl(direction(), input.req("entry"), exits(input["exits"]), input.req("contract_size"), input.req("rate"))
                check("gross_pnl", gross)
                check("net_pnl", TradeMath.netPnl(gross, input.req("commission"), input.req("swap_funding"), input.dec("broker_pnl")))
            }
            "sessions" -> {
                val session = Sessions.sessionAt(Instant.parse(input.str("at")))
                assertEquals(label, expected.str("session"), session?.wire)
            }
            "fx-rates" -> {
                val rows = input.getValue("rates").jsonArray.map { r ->
                    val row = r.jsonObject
                    FxRates.Row(row.str("date")!!, row.str("base")!!, row.str("quote")!!, row.req("rate"))
                }
                val chosen = FxRates.chooseRate(rows, input.str("from")!!, input.str("to")!!, input.str("on")!!)
                check("rate", chosen?.rate)
                assertEquals("$label: date", expected.str("date"), chosen?.date)
            }
            else -> fail("$label: no runner for $area")
        }
    }
}
