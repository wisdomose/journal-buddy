package com.wisdomose.journalbuddy.ui.reports

import com.wisdomose.journalbuddy.api.models.ReportDetailDto
import com.wisdomose.journalbuddy.api.models.RuleBreakCostDto
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.ui.analytics.ResultUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ReportDocTest {
    private val labels = ReportLabels(
        net = "Net", trades = "Trades", winRate = "Win rate", avgR = "Avg R", profitFactor = "Profit factor", rulesBroken = "Rules broken",
        equity = "Equity curve", bySession = "By session", bySetup = "By setup", byPair = "By pair", session = "Session", setup = "Setup",
        pair = "Pair", mistakes = "Mistakes", mistake = "Mistake", days = "Days", day = "Day", tradeList = "Trades", result = "Result",
        open = "Open", long = "Long", short = "Short", noSession = "No session", noSetup = "No setup", allAccounts = "All accounts",
        pips = "%1\$s pips", shownOf = "Latest %1\$d of %2\$d", made = "Made %1\$s",
        sessions = mapOf("london" to "London", "new_york" to "New York"),
        breaks = mapOf(RuleBreakCostDto.Kind.risk_above_limit to "Risk above the limit"),
    )
    private val lagos = ZoneId.of("Africa/Lagos")

    private fun amounts(r: String, money: String, pips: String = "0") = """{"r":"$r","money":"$money","pips":"$pips","unconvertedTrades":0}"""

    private fun group(key: String, name: String?, trades: Int, r: String, money: String) =
        """{"key":"$key","name":${name?.let { "\"$it\"" } ?: "null"},"setupName":null,"variantKey":null,"trades":$trades,"wins":1,"losses":1,"breakeven":0,"winRate":"50.00","avgR":"0.50","profitFactor":"2.00","net":${amounts(r, money)}}"""

    private fun report(
        include: String = """{"breakdowns":true,"mistakes":true,"days":true,"trades":true}""",
        accountIds: String = "[]",
        tradesTotal: Int = 2,
        curve: String = """[{"tradeId":"t1","closedAt":"2026-12-10T10:00:00Z","day":"2026-12-10","total":${amounts("2.00", "320.00")},"rulesFollowed":${amounts("2.00", "320.00")}},{"tradeId":"t2","closedAt":"2026-12-11T10:00:00Z","day":"2026-12-11","total":${amounts("1.00", "160.00")},"rulesFollowed":${amounts("2.00", "320.00")}}]""",
        name: String = "December 2026",
    ): ReportDetailDto = JbJson.decodeFromString(
        ReportDetailDto.serializer(),
        """
        {"id":"r1","name":"$name","periodStart":"2026-12-01","periodEnd":"2026-12-31","accountIds":$accountIds,"auto":true,
         "headline":{"trades":2,"winRate":"50.00","net":${amounts("1.00", "160.00")}},
         "createdAt":"2026-12-18T09:00:00Z","version":1,"include":$include,
         "snapshot":{
           "generatedAt":"2026-12-18T09:00:00Z","units":{"displayUnit":"r","currency":"USD"},
           "accounts":[{"id":"a1","name":"Main","currency":"USD"},{"id":"a2","name":"Swing","currency":"USD"}],
           "summary":{"units":{"displayUnit":"r","currency":"USD"},"period":{"from":"2026-12-01","to":"2026-12-31"},
             "trades":2,"openTrades":1,"wins":1,"losses":1,"breakeven":0,"winRate":"50.00","avgR":"0.50","avgWinR":"2.00","avgLossR":"-1.00",
             "profitFactor":"2.00","expectancy":{"r":"0.50","money":"80.00","pips":"5"},"net":${amounts("1.00", "160.00", "16")},
             "ifRulesFollowed":${amounts("2.00", "320.00")},"ruleBroken":1,"ruleBreaks":[],"worstDipR":"-1.00",
             "streaks":{"longestWin":1,"longestLoss":1,"current":null},"equityCurve":$curve},
           "bySession":[${group("london", null, 2, "1.00", "160.00")},${group("none", null, 1, "-1.00", "-160.00")}],
           "bySetup":[${group("s1", "London breakout", 2, "1.00", "160.00")},${group("none", null, 1, "0", "0")}],
           "byInstrument":[${group("i1", "EURUSD", 2, "1.00", "160.00")}],
           "mistakes":{"units":{"displayUnit":"r","currency":"USD"},"tags":[{"tagId":"g1","name":"FOMO","trades":1,"net":${amounts("-1.00", "-160.00")}}],
             "ruleBreaks":[{"kind":"risk_above_limit","trades":1,"net":${amounts("-1.00", "-160.00")}}],"skippedRules":[]},
           "days":[{"date":"2026-12-10","trades":1,"net":${amounts("2.00", "320.00")}},{"date":"2026-12-11","trades":2,"net":${amounts("-1.00", "-160.00")}}],
           "tradesTotal":$tradesTotal,
           "trades":[
             {"id":"t1","day":"2026-12-10","symbol":"EURUSD","direction":"long","accountName":"Main","setupName":"London breakout","variantKey":"A","session":"london","status":"closed","result":"win","amounts":{"r":"2.00","money":"320.00","pips":"32"},"ruleBroken":false},
             {"id":"t2","day":"2026-12-11","symbol":"GBP<USD>","direction":"short","accountName":"Main","setupName":null,"variantKey":null,"session":null,"status":"closed","result":"loss","amounts":{"r":"-1.00","money":"-160.00","pips":"-16"},"ruleBroken":true},
             {"id":"t3","day":"2026-12-11","symbol":"EURUSD","direction":"long","accountName":"Main","setupName":null,"variantKey":null,"session":null,"status":"open","result":null,"amounts":{"r":null,"money":null,"pips":null},"ruleBroken":false}
           ]}}
        """.trimIndent(),
    )

    @Test fun theHeaderNamesThePeriodAccountsAndDay() {
        val doc = reportDoc(report(), ResultUnit.R, lagos, labels)
        assertEquals("December 2026", doc.title)
        assertEquals("1–31 Dec 2026", doc.period)
        assertEquals("All accounts", doc.accounts)
        assertEquals("Made 18 Dec 2026", doc.made)
        assertEquals("Main, Swing", reportDoc(report(accountIds = """["a1","a2"]"""), ResultUnit.R, lagos, labels).accounts)
    }

    @Test fun statsReadInTheShownUnit() {
        val r = reportDoc(report(), ResultUnit.R, lagos, labels).stats.associateBy { it.key }
        assertEquals(Cell("+1.0R", 1), r["net"]!!.value)
        assertEquals("2", r["trades"]!!.value.text)
        assertEquals("50%", r["win-rate"]!!.value.text)
        assertEquals(Cell("+0.5R", 1), r["avg-r"]!!.value)
        assertEquals("2.0", r["profit-factor"]!!.value.text)
        assertEquals(Cell("1", -1), r["rules-broken"]!!.value)
        val money = reportDoc(report(), ResultUnit.Money, lagos, labels).stats.first { it.key == "net" }.value
        assertEquals(Cell("+$160", 1), money)
        val pips = reportDoc(report(), ResultUnit.Pips, lagos, labels).stats.first { it.key == "net" }.value
        assertEquals("+16 pips", pips.text)
    }

    @Test fun eachIncludedSectionIsATable() {
        val doc = reportDoc(report(), ResultUnit.R, lagos, labels)
        assertEquals(listOf("session", "setup", "pair", "mistakes", "days", "trades"), doc.tables.map { it.key })
        val session = doc.tables.first { it.key == "session" }
        assertEquals(listOf("Session", "Trades", "Win rate", "Net"), session.headers)
        assertEquals(listOf(Cell("London"), Cell("2"), Cell("50%"), Cell("+1.0R", 1)), session.rows[0])
        assertEquals(Cell("No session"), session.rows[1][0])
        assertEquals(Cell("No setup"), doc.tables.first { it.key == "setup" }.rows[1][0])
        val mistakes = doc.tables.first { it.key == "mistakes" }.rows.map { it[0].text }
        assertTrue(mistakes.containsAll(listOf("FOMO", "Risk above the limit")))
        assertEquals(listOf(Cell("Thu 10 Dec"), Cell("1"), Cell("+2.0R", 1)), doc.tables.first { it.key == "days" }.rows[0])
    }

    @Test fun tradesShowTheirResultOrThatTheyAreOpen() {
        val trades = reportDoc(report(), ResultUnit.R, lagos, labels).tables.first { it.key == "trades" }
        assertEquals(listOf(Cell("Dec 10"), Cell("EURUSD Long"), Cell("London breakout A"), Cell("+2.0R", 1)), trades.rows[0])
        assertEquals(listOf(Cell("Dec 11"), Cell("GBP<USD> Short"), Cell("No setup"), Cell("−1.0R", -1)), trades.rows[1])
        assertEquals(Cell("Open"), trades.rows[2][3])
        assertNull(trades.note)
        // More trades than listed: the table says how many it shows.
        val many = reportDoc(report(tradesTotal = 1500), ResultUnit.R, lagos, labels).tables.first { it.key == "trades" }
        assertEquals("Latest 3 of 1500", many.note)
    }

    @Test fun sectionsLeftOutAreNotShown() {
        val doc = reportDoc(report(include = """{"breakdowns":false,"mistakes":false,"days":true,"trades":false}"""), ResultUnit.R, lagos, labels)
        assertEquals(listOf("days"), doc.tables.map { it.key })
    }

    @Test fun theCurveStartsFromTheTrades() {
        val doc = reportDoc(report(), ResultUnit.R, lagos, labels)
        assertEquals(listOf(2f, 1f), doc.curve)
        assertEquals(listOf(2f, 2f), doc.ifRules)
        assertNull(curveSvg(emptyList(), emptyList()))
        val svg = curveSvg(doc.curve, doc.ifRules, width = 100, height = 20)!!
        // From 0 at the left to the top (2) and back to the middle (1) at the right; y grows downwards.
        assertTrue(svg, svg.contains("points=\"0.0,18.0 50.0,2.0 100.0,10.0\""))
    }

    @Test fun thePrintedPageEscapesTextAndCarriesTheFont() {
        val html = reportHtml(reportDoc(report(name = "Q4 <final> & \\\"done\\\""), ResultUnit.R, lagos, labels), "@font-face{font-family:Geist}")
        assertTrue(html.startsWith("<!doctype html>"))
        assertTrue(html.contains("@font-face{font-family:Geist}"))
        assertTrue(html.contains("<h1>Q4 &lt;final&gt; &amp; &quot;done&quot;</h1>"))
        assertTrue(html.contains("GBP&lt;USD&gt; Short"))
        assertFalse(html.contains("GBP<USD>"))
        assertTrue(html.contains("<td class=\"n gain\">+2.0R</td>"))
        assertTrue(html.contains("<h2>Equity curve</h2>"))
        assertTrue(html.contains("<svg"))
    }
}
