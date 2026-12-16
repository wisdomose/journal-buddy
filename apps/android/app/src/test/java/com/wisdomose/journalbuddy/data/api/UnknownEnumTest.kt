package com.wisdomose.journalbuddy.data.api

import com.wisdomose.journalbuddy.api.models.EmailLinkStatusDto
import com.wisdomose.journalbuddy.api.models.SyncDeletedDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A newer API may send an enum value this build doesn't know. The generated client decodes it to
 * `unknown_default_open_api` (openapi/kotlin-client.yaml: enumUnknownDefaultCase) instead of failing the
 * whole response, with the app's own Json.
 */
class UnknownEnumTest {
    private fun trade(session: String, source: String, ruleBreaks: String) = """
        {"id":"t1","version":1,"accountId":"a","accountName":"A","accountCurrency":"USD","instrumentId":"i",
         "symbol":"EURUSD","setupId":null,"setupName":null,"variantId":null,"variantKey":null,"variantName":null,
         "direction":"long","status":"closed","entryPrice":"1.1","stopPrice":null,"stopPriceInitial":null,
         "targetPrice":null,"exitPrice":"1.2","size":"1","openedAt":"2026-12-01T09:00:00Z","closedAt":"2026-12-01T10:00:00Z",
         "tradingDay":"2026-12-01","session":$session,"commission":"0","swapFunding":"0","leverage":null,"source":"$source",
         "externalId":null,"brokerPnl":null,"fxRateUsed":"1","riskMode":null,"riskValue":null,"riskAmount":null,
         "plannedR":null,"realizedR":null,"stopPips":null,"targetPips":null,"resultPips":"100.0","grossPnl":"10.00",
         "netPnl":"10.00","result":"win","ruleBreaks":$ruleBreaks,"ruleChecks":[],"exits":[],"tags":[],"screenshots":[],
         "events":[],"notes":null,"clientUpdatedAt":null,"createdAt":"2026-12-01T10:00:00Z","updatedAt":"2026-12-01T10:00:00Z",
         "deletedAt":null}
    """.trimIndent()

    @Test fun `known values still decode to their own cases`() {
        val t = JbJson.decodeFromString<TradeDto>(trade("\"london\"", "mt5", "[\"in_cooloff\"]"))
        assertEquals(TradeDto.Session.london, t.session)
        assertEquals(TradeDto.Source.mt5, t.source)
        assertEquals(listOf(TradeDto.RuleBreaks.in_cooloff), t.ruleBreaks)
    }

    @Test fun `a trade with values this build doesn't know decodes, with those values unknown`() {
        val t = JbJson.decodeFromString<TradeDto>(trade("\"sydney\"", "ibkr", "[\"in_cooloff\",\"news_window\"]"))
        assertEquals(TradeDto.Session.unknown_default_open_api, t.session)
        assertEquals(TradeDto.Source.unknown_default_open_api, t.source)
        assertEquals(listOf(TradeDto.RuleBreaks.in_cooloff, TradeDto.RuleBreaks.unknown_default_open_api), t.ruleBreaks)
    }

    @Test fun `a null enum stays null`() {
        assertEquals(null, JbJson.decodeFromString<TradeDto>(trade("null", "manual", "[]")).session)
    }

    @Test fun `a deletion of a kind this build doesn't know decodes`() {
        val d = JbJson.decodeFromString<SyncDeletedDto>("""{"type":"strategy","id":"x"}""")
        assertEquals(SyncDeletedDto.Type.unknown_default_open_api, d.type)
        assertEquals("x", d.id)
    }

    @Test fun `an unknown email link status decodes`() {
        val s = JbJson.decodeFromString<EmailLinkStatusDto>("""{"status":"revoked"}""")
        assertEquals(EmailLinkStatusDto.Status.unknown_default_open_api, s.status)
    }
}
