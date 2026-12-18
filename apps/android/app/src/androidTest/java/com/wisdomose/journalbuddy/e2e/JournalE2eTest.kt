package com.wisdomose.journalbuddy.e2e

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.ui.Format
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal

/**
 * The app against the real API: PLAN.md §13's end-to-end list. Every trade is EURUSD in a USD account, so
 * no exchange rate is involved: 1 lot moves $10 a pip.
 */
@RunWith(AndroidJUnit4::class)
class JournalE2eTest : E2eTest() {

    private fun JsonObject.str(key: String) = this[key]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.jsonPrimitive?.content

    private fun accountSynced(id: String) = eventually(what = "account $id on the phone") { runBlocking { container.database.dao().accountNow(id) } != null }
    private fun setupSynced(id: String) = eventually(what = "setup $id on the phone") { runBlocking { container.database.dao().setupNow(id) } != null }
    private fun tradeSynced(id: String) = eventually(what = "trade $id on the phone") { runBlocking { container.database.dao().tradeNow(id) } != null }

    private fun openTrade(id: String) {
        click("tab-trades")
        click("trade-$id")
        waitTag("trade-actions")
    }

    /** Pair EURUSD, entry 1.08450, stop 1.08290 (16 pips), target 1.08866 (2.6R). */
    private fun fillEurUsdLong(target: Boolean = true) {
        click("tab-log-trade")
        waitTag("log-trade-sheet")
        click("log-pair")
        clickText("EURUSD")
        type("log-entry", "1.08450")
        type("log-stop", "1.08290")
        if (target) type("log-target", "1.08866")
    }

    @Test fun signUpVerifyAndReachTheDashboard() {
        val email = E2eApi.email("signup")
        launch()
        clickText(s(R.string.sign_in_create_account))
        type("create-name", "Alex")
        type("create-email", email)
        type("create-password", E2eApi.PASSWORD)
        click("create-submit")
        waitTag("verify-code")
        tag("verify-code").performTextInput(E2eApi.latestCode(email))
        clickText(s(R.string.continue_))
        // A phone that can hold passkeys is offered one first.
        waitFor(hasTestTag("tab-log-trade") or hasText(s(R.string.passkey_not_now)))
        if (compose.onAllNodes(hasText(s(R.string.passkey_not_now))).fetchSemanticsNodes().isNotEmpty()) clickText(s(R.string.passkey_not_now))
        waitTag("tab-log-trade")
        waitText(s(R.string.dash_no_account_title))
    }

    @Test fun createAnAccount() {
        val user = E2eApi.User(E2eApi.signUp())
        launchSignedIn(user.token)
        click("tab-more")
        clickText(s(R.string.more_accounts))
        clickText(s(R.string.accounts_new_manual))
        type("account-name", "Swing")
        type("amount", "5000")
        click("account-create")
        waitFor(hasTestTag("account-equity") and hasText("$5,000.00"))
        eventually(what = "the account on the server") {
            user.get("/accounts").obj["items"]!!.jsonArray.any { it.jsonObject.str("name") == "Swing" && BigDecimal(it.jsonObject.str("startingBalance")).compareTo(BigDecimal(5000)) == 0 }
        }
    }

    @Test fun logATradeWithASetup() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account(balance = "40000")
        user.setup("London breakout")
        launchSignedIn(user.token)
        accountSynced(account)

        fillEurUsdLong()
        click("log-change-setup")
        // A setup with one variant is listed under its name as that variant: "Base".
        clickText("Base")
        // 0.5% of $40,000 is $200; 16 pips at $10 a pip per lot is $160 a lot: 1.25 lots. Target 41.6 pips: 2.6R.
        waitFor(hasTestTag("risk-line") and hasText("1.25 lots", substring = true))
        tag("risk-line").assertTextEquals("\$200 (0.5%) → 1.25 lots")
        click("log-save")

        eventually(what = "the trade on the server") {
            user.trades().singleOrNull()?.let { t ->
                BigDecimal(t.str("size")).compareTo(BigDecimal("1.25")) == 0 && t.str("setupName") == "London breakout" &&
                    t["ruleChecks"]!!.jsonArray.size == 2
            } == true
        }
    }

    @Test fun logATradeWithNoSetup() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account(balance = "40000")
        launchSignedIn(user.token)
        accountSynced(account)

        fillEurUsdLong(target = false)
        type("log-risk", "0.5")
        waitFor(hasTestTag("risk-line") and hasText("1.25 lots", substring = true))
        click("log-save")

        eventually(what = "the trade on the server") {
            user.trades().singleOrNull()?.let { t ->
                t.str("setupId") == null && t.str("riskMode") == "pct" && BigDecimal(t.str("riskValue")).compareTo(BigDecimal("0.5")) == 0 &&
                    BigDecimal(t.str("size")).compareTo(BigDecimal("1.25")) == 0
            } == true
        }
    }

    @Test fun aTradeBeingLoggedSurvivesRotation() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account(balance = "40000")
        launchSignedIn(user.token)
        accountSynced(account)

        fillEurUsdLong(target = false)
        type("log-risk", "0.5")
        waitFor(hasTestTag("risk-line") and hasText("1.25 lots", substring = true))
        recreate()
        waitFor(hasTestTag("risk-line") and hasText("1.25 lots", substring = true))
        click("log-save")

        eventually(what = "the trade on the server") { user.trades().size == 1 }
    }

    @Test fun closeATrade() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        val id = user.openTrade(account)
        launchSignedIn(user.token)
        tradeSynced(id)

        openTrade(id)
        click("close-trade")
        type("close-price", "1.08866")
        click("close-confirm")

        eventually(what = "the trade closed on the server") {
            val t = user.trade(id).obj
            t.str("status") == "closed" && BigDecimal(t.str("exitPrice")).compareTo(BigDecimal("1.08866")) == 0
        }
    }

    @Test fun addAScreenshot() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        val id = user.openTrade(account)
        container.pickImagesForTest = { listOf(fakePickedImage()) }
        launchSignedIn(user.token)
        tradeSynced(id)

        openTrade(id)
        click("add-shots")

        // Uploaded to storage with the signed Content-Type, then confirmed.
        eventually(timeout = 90_000, what = "the screenshot on the server") { user.trade(id).obj["screenshots"]!!.jsonArray.size == 1 }
        waitGone(hasTestTag("not-synced"))
    }

    @Test fun aTradeLoggedOfflineSyncsWhenBackOnline() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account(balance = "40000")
        launchSignedIn(user.token)
        accountSynced(account)

        network(on = false)
        eventually(what = "the app to see it is offline") { !container.network.online.value }
        fillEurUsdLong(target = false)
        type("log-risk", "0.5")
        waitFor(hasTestTag("risk-line") and hasText("1.25 lots", substring = true))
        click("log-save")
        click("tab-trades")
        waitTag("not-synced")

        // The server can only be asked once the emulator is back online; the test reaches it over the same network.
        network(on = true)
        waitGone(hasTestTag("not-synced"), timeout = 120_000)
        eventually(what = "the trade on the server") { user.trades().size == 1 }
    }

    @Test fun anEditThatLostToAnotherDeviceLeavesAConflictNote() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        val id = user.openTrade(account, notes = "first")
        launchSignedIn(user.token)
        tradeSynced(id)

        openTrade(id)
        click("trade-actions")
        clickText(s(R.string.action_edit))
        waitTag("log-trade-sheet")
        clickText(s(R.string.log_shots_notes))
        waitTag("log-notes")

        // Another device changes the trade while this phone's edit is open, so the edit was made against an
        // older version. Even if a sync brings the change in first, the save must conflict, not overwrite it.
        // The API takes an update to an existing trade only with the version it was made against.
        val version = user.trade(id).obj["version"]!!.jsonPrimitive.content
        user.put("/trades/$id", user.tradeBody(account, user.instrument("EURUSD"), notes = "from the laptop"), headers = mapOf("If-Match" to version))

        type("log-notes", "from the phone")
        click("log-save")

        waitTag("conflict-note", timeout = 60_000)
        assertEquals("from the laptop", user.trade(id).obj.str("notes"))
    }

    @Test fun writeADailyReviewFromTheCalendar() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        // A minute ago, so the trade falls on today's date unless the test starts in the first minute of the day.
        val id = user.openTrade(account, openedAgo = java.time.Duration.ofMinutes(1))
        val zone = java.time.ZoneId.of(user.get("/settings").obj.str("timezone")!!)
        val today = java.time.LocalDate.now(zone)
        launchSignedIn(user.token)
        tradeSynced(id)

        click("tab-calendar")
        click("day-$today")
        // Today starts selected, so that tap opened the review; another day needs the selected day's head.
        if (compose.onAllNodes(hasTestTag("review-mark"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) click("selected-day")
        waitFor(hasTestTag("review-status") and hasText("1 trade"))

        type("review-well", "Waited for the retest")
        click("score-focus-4")
        click("review-mark")
        waitText(s(R.string.review_done))

        eventually(what = "the review on the server") {
            val r = user.get("/reviews/$today").obj
            r.str("wentWell") == "Waited for the retest" && r.str("focus") == "4" && r.str("reviewedAt") != null
        }
        waitGone(hasTestTag("not-synced"))
    }

    @Test fun analyticsShowsThePeriodsResults() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        // Opened and closed within the last half hour: inside "Last 90 days" whatever the time of day.
        val win = user.closedTrade(account, exitPrice = "1.08770")
        val loss = user.closedTrade(account, exitPrice = "1.08290")
        launchSignedIn(user.token)
        tradeSynced(win)
        tradeSynced(loss)

        click("tab-more")
        clickText(s(R.string.more_analytics))
        // +2R and −1R: net +1R over 2 trades, half of them won.
        waitFor(hasTestTag("analytics-net") and hasText("+1.0R"))
        waitText(context.resources.getQuantityString(R.plurals.trades_count, 2, 2))
        waitText("50%")
        waitText(s(R.string.analytics_avg_by_session))
    }

    @Test fun aDepositChangesEquity() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account(name = "Main", balance = "40000")
        launchSignedIn(user.token)
        accountSynced(account)

        click("tab-more")
        clickText(s(R.string.more_accounts))
        click("account-Main")
        waitFor(hasTestTag("account-equity") and hasText("$40,000.00"))
        click("tx-add")
        type("amount", "1000")
        click("tx-save")
        waitFor(hasTestTag("account-equity") and hasText("$41,000.00"))
        eventually(what = "the deposit on the server") {
            BigDecimal(user.get("/accounts/$account").obj.str("equity")).compareTo(BigDecimal(41000)) == 0
        }
    }

    private fun openPlaybook() {
        click("tab-more")
        clickText(s(R.string.more_playbook))
    }

    private fun JsonObject.dec(key: String) = str(key)?.let(::BigDecimal)

    @Test fun createASetupWithARuleAndALimit() {
        val user = E2eApi.User(E2eApi.signUp())
        launchSignedIn(user.token)

        openPlaybook()
        click("playbook-new")
        type("setup-name", "Range fade")
        type("setup-risk", "0.5")
        click("setup-create")
        // The new setup's screen opens.
        click("rule-add-entry")
        type("rule-text", "Fade the first touch of the range")
        click("rule-save")
        waitGone(hasTestTag("rule-save"))
        waitText("Fade the first touch of the range")
        click("limit-dailyLoss")
        type("limit-input", "2")
        click("limit-save")
        waitFor(hasTestTag("limit-value-dailyLoss") and hasText(Format.r(BigDecimal(-2))))

        eventually(what = "the setup on the server") {
            val setup = user.get("/setups").obj["items"]!!.jsonArray.single().jsonObject
            setup.str("name") == "Range fade" &&
                setup["limits"]!!.jsonObject.dec("dailyLossStopR")?.compareTo(BigDecimal(2)) == 0 &&
                setup["rules"]!!.jsonArray.single().jsonObject.str("text") == "Fade the first touch of the range"
        }
        // Log trade picks from the setups on the phone: they carry the change too.
        eventually(what = "the limit in the phone's setups") {
            runBlocking { container.database.dao().setups().first() }.any { Format.dec(it.body.limits.dailyLossStopR)?.compareTo(BigDecimal(2)) == 0 }
        }
    }

    @Test fun addAVariantWithItsOwnRuleAndRiskThenPromoteIt() {
        val user = E2eApi.User(E2eApi.signUp())
        val setupId = user.setup().str("id")!!
        launchSignedIn(user.token)
        setupSynced(setupId)

        openPlaybook()
        click("setup-London breakout")
        click("variant-new")
        type("variant-name", "Tight stop")
        click("variant-create")
        // The new variant's screen: B, testing with no trades yet.
        waitFor(hasTestTag("variant-status") and hasText(s(R.string.variant_testing, 0, 20)))

        clickText("Enter on the retest")
        type("vrule-text", "Enter on the retest, stop under its candle")
        click("vrule-save")
        waitText(s(R.string.rule_changed))

        // Its own risk: a fixed amount (PLAN.md §15.1).
        click("limit-risk")
        clickText(s(R.string.risk_kind_amount))
        type("limit-input", "150")
        click("limit-save")
        waitGone(hasTestTag("limit-save"))

        click("variant-promote")
        waitFor(hasTestTag("variant-status") and hasText(s(R.string.variant_main)))

        eventually(what = "B as the main variant on the server") {
            val variants = user.get("/setups/$setupId").obj["variants"]!!.jsonArray.map { it.jsonObject }
            val a = variants.single { it.str("key") == "A" }
            val b = variants.single { it.str("key") == "B" }
            val overrides = b["overrides"]!!.jsonObject
            b.str("status") == "main" && a.str("status") == "testing" &&
                b["ruleChanges"]!!.jsonArray.single().jsonObject.str("text") == "Enter on the retest, stop under its candle" &&
                overrides.str("riskMode") == "amount" && overrides.dec("riskValue")?.compareTo(BigDecimal(150)) == 0
        }
    }

    @Test fun compareTwoVariantsOfASetup() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        val setup = user.setup()
        val setupId = setup.str("id")!!
        val base = setup["variants"]!!.jsonArray.map { it.jsonObject }.single { it.str("key") == "A" }.str("id")!!
        val tight = user.variant(setupId, "Tight stop")
        // Closed within the last half hour: inside "Last 90 days" whatever the time of day.
        // Base: +2R and −1R (average +0.5R, half won). Tight stop: +2R (average +2.0R, all won).
        user.closedTrade(account, exitPrice = "1.08770", setupId = setupId, variantId = base)
        user.closedTrade(account, exitPrice = "1.08290", setupId = setupId, variantId = base)
        user.closedTrade(account, exitPrice = "1.08770", setupId = setupId, variantId = tight)
        launchSignedIn(user.token)
        eventually(what = "both variants on the phone") {
            runBlocking { container.database.dao().setupNow(setupId) }?.body?.variants?.size == 2
        }

        openPlaybook()
        click("setup-London breakout")
        // Opens with the setup's variants, the main one first.
        click("setup-compare")
        waitFor(hasTestTag("compare-chip-0") and hasAnyDescendant(hasText("Base")))
        waitFor(hasTestTag("compare-chip-1") and hasAnyDescendant(hasText("Tight stop")))
        waitTag("finding-higher_avg_r")
        find("cell-AvgR-1-best")
        waitFor(hasTestTag("cell-AvgR-1-best") and hasText(Format.r(BigDecimal("2.0"))))
        waitFor(hasTestTag("cell-AvgR-0") and hasText(Format.r(BigDecimal("0.5"))))
        waitFor(hasTestTag("cell-Trades-0") and hasText("2"))
        waitFor(hasTestTag("cell-WinRate-1-best") and hasText("100%"))
        waitFor(hasTestTag("cell-WinRate-0") and hasText("50%"))
    }

    @Test fun createAFolderWithAFilterAndSeeItsTrades() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        // +2R and −1R. The folder filters by result, not by date, so the time of day doesn't matter.
        val win = user.closedTrade(account, exitPrice = "1.08770")
        val loss = user.closedTrade(account, exitPrice = "1.08290")
        launchSignedIn(user.token)
        tradeSynced(win)
        tradeSynced(loss)

        click("tab-more")
        click("folder-create")
        type("folder-name", "Winners")
        clickText(s(R.string.filter_wins))
        waitFor(hasTestTag("folder-count") and hasText(context.resources.getQuantityString(R.plurals.trades_count, 1, 1)))
        click("folder-save")

        // Saving opens the folder, with the server's answer for its filter.
        waitTag("folder-trade-$win")
        waitFor(hasTestTag("folder-trades") and hasText("1"))
        assertTrue(compose.onAllNodes(hasTestTag("folder-trade-$loss"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        eventually(what = "the folder on the server") {
            val folder = user.get("/folders").obj["items"]!!.jsonArray.single().jsonObject
            folder.str("name") == "Winners" && folder["filter"]!!.jsonObject.str("result") == "win"
        }
    }

    @Test fun searchANoteAndOpenTheTrade() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        val id = user.openTrade(account, notes = "Moved stop to breakeven too early")
        launchSignedIn(user.token)
        tradeSynced(id)

        click("dashboard-search")
        type("search-field", "breakeven")
        click("search-trade-$id")
        waitTag("trade-actions")
    }

    @Test fun createAReportAndSeeItsFigures() {
        val user = E2eApi.User(E2eApi.signUp())
        val account = user.account()
        // +2R and −1R, closed within the last half hour.
        val win = user.closedTrade(account, exitPrice = "1.08770")
        val loss = user.closedTrade(account, exitPrice = "1.08290")
        launchSignedIn(user.token)
        tradeSynced(win)
        tradeSynced(loss)

        click("tab-more")
        clickText(s(R.string.more_reports))
        click("reports-new")
        // "Last 90 days" ends today on the user's clock, so both trades are in it whatever the time of day.
        click("report-period")
        clickText(s(R.string.range_last_90))
        clickText(s(R.string.apply))
        type("report-name", "E2E report")
        click("report-create")

        // Creating opens the report with the server's numbers: net +1R over 2 trades, half won.
        waitFor(hasTestTag("report-net") and hasText("+1.0R"))
        waitFor(hasTestTag("report-trades") and hasText("2"))
        waitFor(hasTestTag("report-win-rate") and hasText("50%"))
        find("report-table-trades-0")

        // The CSV export reads the report's trades from the server.
        val id = user.get("/reports").obj["items"]!!.jsonArray.single().jsonObject.str("id")!!
        val csv = runBlocking { container.reports.csv(id, "e2e.csv") }
        assertTrue(csv is com.wisdomose.journalbuddy.data.journal.ActionResult.Ok)
        val rows = (csv as com.wisdomose.journalbuddy.data.journal.ActionResult.Ok).value.readText().trim().lines()
        assertEquals(3, rows.size)
        assertTrue(rows.drop(1).all { it.contains("EURUSD") })
    }
}
