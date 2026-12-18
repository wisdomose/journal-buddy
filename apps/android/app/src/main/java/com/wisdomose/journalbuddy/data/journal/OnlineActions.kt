package com.wisdomose.journalbuddy.data.journal

import com.wisdomose.journalbuddy.api.models.BreakdownDto
import com.wisdomose.journalbuddy.api.models.CalendarDto
import com.wisdomose.journalbuddy.api.models.CompareDto
import com.wisdomose.journalbuddy.api.models.ComparisonDto
import com.wisdomose.journalbuddy.api.models.ComparisonItemInput
import com.wisdomose.journalbuddy.api.models.CreateComparisonDto
import com.wisdomose.journalbuddy.api.models.CreateAccountDto
import com.wisdomose.journalbuddy.api.models.CreateTransactionDto
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.DashboardDto
import com.wisdomose.journalbuddy.api.models.DeleteMeDto
import com.wisdomose.journalbuddy.api.models.DistributionDto
import com.wisdomose.journalbuddy.api.models.MistakesDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.PutSettingsDto
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.api.models.SummaryDto
import com.wisdomose.journalbuddy.api.models.TradePageDto
import com.wisdomose.journalbuddy.api.models.UpdateAccountDto
import com.wisdomose.journalbuddy.api.apis.AnalyticsApi
import com.wisdomose.journalbuddy.api.apis.DashboardApi
import com.wisdomose.journalbuddy.data.api.Http
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.AccountEntity
import com.wisdomose.journalbuddy.data.db.JournalDao
import com.wisdomose.journalbuddy.data.db.Meta
import com.wisdomose.journalbuddy.data.db.MetaEntity
import com.wisdomose.journalbuddy.data.db.SettingsEntity
import com.wisdomose.journalbuddy.data.db.TransactionEntity
import com.wisdomose.journalbuddy.data.sync.Syncer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import retrofit2.Response
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** How an online-only action ended. */
sealed interface ActionResult<out T> {
    data class Ok<T>(val value: T) : ActionResult<T>
    data object Offline : ActionResult<Nothing>
    data class Failed(val status: Int, val code: String?) : ActionResult<Nothing>
}

/**
 * Changes to synced data that has nothing offline-made about it: accounts, deposits and withdrawals,
 * settings (PLAN.md §9, read-only offline), and the dashboard, which the server works out. Each answer
 * goes into Room at once, then a sync brings everything it moved (an account's equity, trades re-judged).
 */
class OnlineActions(private val http: Http, private val dao: JournalDao, private val syncer: Syncer) {
    private companion object {
        const val SAVED = "saved"
    }

    suspend fun createAccount(name: String, currency: String, startingBalance: String): ActionResult<String> =
        call { http.accounts.accountsCreate(CreateAccountDto(name = name.trim(), accountCurrency = currency, startingBalance = startingBalance)) }
            .also { if (it is ActionResult.Ok) dao.upsertAccounts(listOf(AccountEntity(it.value.id, it.value.name, it.value.archived, it.value.createdAt, it.value))) }
            .synced().then { it.id }

    suspend fun setStartingBalance(accountId: String, amount: String, version: Long): ActionResult<Unit> =
        call { http.accounts.accountsUpdate(accountId, UpdateAccountDto(startingBalance = amount), version.toString()) }
            .also { if (it is ActionResult.Ok) dao.upsertAccounts(listOf(AccountEntity(it.value.id, it.value.name, it.value.archived, it.value.createdAt, it.value))) }
            .synced().then { }

    suspend fun addTransaction(accountId: String, deposit: Boolean, amount: String, at: String, note: String?): ActionResult<Unit> =
        call {
            http.accounts.accountsAddTransaction(
                accountId,
                CreateTransactionDto(if (deposit) CreateTransactionDto.Kind.deposit else CreateTransactionDto.Kind.withdrawal, amount, at, note?.takeIf { it.isNotBlank() }),
            )
        }.also { if (it is ActionResult.Ok) dao.upsertTransactions(listOf(TransactionEntity(it.value.id, it.value.accountId, it.value.at, it.value))) }
            .synced().then { }

    suspend fun removeTransaction(accountId: String, transactionId: String): ActionResult<Unit> =
        call { http.accounts.accountsRemoveTransaction(accountId, transactionId) }
            .also { if (it is ActionResult.Ok) dao.deleteTransactions(listOf(transactionId)) }
            .synced().then { }

    suspend fun putSettings(
        current: SettingsDto,
        timezone: String = current.timezone,
        unit: PutSettingsDto.DisplayUnit? = null,
        baseCurrency: String = current.baseCurrency,
        monthlyReports: Boolean = current.monthlyReports,
    ): ActionResult<Unit> {
        val body = PutSettingsDto(
            timezone = timezone,
            displayUnit = unit ?: PutSettingsDto.DisplayUnit.entries.first { it.value == current.displayUnit.value },
            baseCurrency = baseCurrency,
            monthlyReports = monthlyReports,
        )
        return call { http.settings.settingsPut(body, current.version.toString()) }
            .also { if (it is ActionResult.Ok) dao.upsertSettings(SettingsEntity(body = it.value)) }
            .synced().then { }
    }

    /** The week's dashboard; the last answer is kept so Home has something to show offline. */
    suspend fun dashboard(accountId: String?): ActionResult<DashboardDto> =
        call { http.dashboard.dashboardGet(accountId = accountId?.let(::listOf), period = DashboardApi.PeriodDashboardGet.week) }
            .also { if (it is ActionResult.Ok) dao.putMeta(MetaEntity(dashboardKey(accountId), JbJson.encodeToString(DashboardDto.serializer(), it.value))) }

    suspend fun cachedDashboard(accountId: String?): DashboardDto? =
        dao.meta(dashboardKey(accountId))?.let { runCatching { JbJson.decodeFromString(DashboardDto.serializer(), it) }.getOrNull() }

    private fun dashboardKey(accountId: String?) = "${Meta.DASHBOARD}.${accountId ?: "all"}"

    /**
     * A folder's trades and their summary, as the server applies the folder's saved filter (one copy of the
     * filter rules, the server's). Kept like the dashboard for offline; the rows themselves come from Room.
     */
    suspend fun folderTrades(folderId: String): ActionResult<TradePageDto> =
        call { http.trades.tradesList(limit = 200, folderId = folderId) }
            .also { if (it is ActionResult.Ok) dao.putMeta(MetaEntity("${Meta.FOLDER}.$folderId", JbJson.encodeToString(TradePageDto.serializer(), it.value))) }

    suspend fun cachedFolderTrades(folderId: String): TradePageDto? =
        dao.meta("${Meta.FOLDER}.$folderId")?.let { runCatching { JbJson.decodeFromString(TradePageDto.serializer(), it) }.getOrNull() }

    /** A month of the calendar ("2026-12"), worked out by the server; the last answer per month is kept. */
    suspend fun calendar(month: String): ActionResult<CalendarDto> =
        call { http.calendar.calendarGet(month = month) }
            .also { if (it is ActionResult.Ok) dao.putMeta(MetaEntity("${Meta.CALENDAR}.$month", JbJson.encodeToString(CalendarDto.serializer(), it.value))) }

    suspend fun cachedCalendar(month: String): CalendarDto? =
        dao.meta("${Meta.CALENDAR}.$month")?.let { runCatching { JbJson.decodeFromString(CalendarDto.serializer(), it) }.getOrNull() }

    /**
     * Analytics over every account for the trading days [from] to [to] (null: open). Each answer is kept
     * under [rangeKey], the period as the screen names it, so the last one seen shows offline.
     */
    suspend fun analyticsSummary(rangeKey: String, from: String?, to: String?): ActionResult<SummaryDto> =
        cached("summary.$rangeKey", SummaryDto.serializer()) { http.analytics.analyticsSummary(from = from, to = to) }

    suspend fun analyticsBreakdown(by: AnalyticsApi.ByAnalyticsBreakdown, rangeKey: String, from: String?, to: String?): ActionResult<BreakdownDto> =
        cached("breakdown.${by.value}.$rangeKey", BreakdownDto.serializer()) { http.analytics.analyticsBreakdown(by = by, from = from, to = to) }

    /** Bins 1R wide, the server's default; `width` is left out because Retrofit would send the enum's Kotlin name. */
    suspend fun analyticsDistribution(rangeKey: String, from: String?, to: String?): ActionResult<DistributionDto> =
        cached("distribution.$rangeKey", DistributionDto.serializer()) { http.analytics.analyticsDistribution(from = from, to = to, width = null) }

    suspend fun analyticsMistakes(rangeKey: String, from: String?, to: String?): ActionResult<MistakesDto> =
        cached("mistakes.$rangeKey", MistakesDto.serializer()) { http.analytics.analyticsMistakes(from = from, to = to) }

    suspend fun cachedAnalyticsSummary(rangeKey: String): SummaryDto? = cachedValue("summary.$rangeKey", SummaryDto.serializer())
    suspend fun cachedAnalyticsBreakdown(by: AnalyticsApi.ByAnalyticsBreakdown, rangeKey: String): BreakdownDto? = cachedValue("breakdown.${by.value}.$rangeKey", BreakdownDto.serializer())
    suspend fun cachedAnalyticsDistribution(rangeKey: String): DistributionDto? = cachedValue("distribution.$rangeKey", DistributionDto.serializer())
    suspend fun cachedAnalyticsMistakes(rangeKey: String): MistakesDto? = cachedValue("mistakes.$rangeKey", MistakesDto.serializer())

    /**
     * `GET /compare` for [items] (`setup:<id>` or `variant:<id>`, in the order asked for) over the trading days
     * [from] to [to]. Kept under the items and [rangeKey], like Analytics, so the last answer shows offline.
     */
    suspend fun compare(items: List<String>, rangeKey: String, from: String?, to: String?): ActionResult<CompareDto> =
        cached(compareKey(items, rangeKey), CompareDto.serializer(), Meta.COMPARE) { http.compare.compareCompare(items.joinToString(","), from, to) }

    suspend fun cachedCompare(items: List<String>, rangeKey: String): CompareDto? = cachedValue(compareKey(items, rangeKey), CompareDto.serializer(), Meta.COMPARE)

    private fun compareKey(items: List<String>, rangeKey: String) = "${items.joinToString(",")}.$rangeKey"

    /** Saved Compare views, newest first; the last list is kept for offline. */
    suspend fun comparisons(): ActionResult<List<ComparisonDto>> {
        val r = call { http.compare.compareList(limit = 100) }.then { it.items }
        if (r is ActionResult.Ok) dao.putMeta(MetaEntity("${Meta.COMPARE}.$SAVED", JbJson.encodeToString(ListSerializer(ComparisonDto.serializer()), r.value)))
        return r
    }

    suspend fun cachedComparisons(): List<ComparisonDto>? = cachedValue(SAVED, ListSerializer(ComparisonDto.serializer()), Meta.COMPARE)

    suspend fun saveComparison(name: String, items: List<ComparisonItemInput>, from: String?, to: String?): ActionResult<ComparisonDto> =
        call { http.compare.compareCreate(CreateComparisonDto(name = name.trim(), items = items, from = from, to = to)) }

    suspend fun deleteComparison(id: String): ActionResult<Unit> = call { http.compare.compareDelete(id) }.then { }

    private suspend fun <T> cached(key: String, serializer: KSerializer<T>, prefix: String = Meta.ANALYTICS, block: suspend () -> Response<T>): ActionResult<T> =
        call(block).also { if (it is ActionResult.Ok) dao.putMeta(MetaEntity("$prefix.$key", JbJson.encodeToString(serializer, it.value))) }

    private suspend fun <T> cachedValue(key: String, serializer: KSerializer<T>, prefix: String = Meta.ANALYTICS): T? =
        dao.meta("$prefix.$key")?.let { runCatching { JbJson.decodeFromString(serializer, it) }.getOrNull() }

    /** GET /reviews/{date}: the day's review as the server has it (empty fields when there is none). */
    suspend fun review(date: String): ActionResult<DailyReviewDto> = call { http.reviews.reviewsGet(date) }

    /** DELETE /me (PLAN.md §4): with the password when the session is too old to delete without it. */
    suspend fun deleteAccount(password: String?): ActionResult<Unit> =
        call { http.me.meDelete(DeleteMeDto(password = password?.takeIf { it.isNotEmpty() })) }.then { }

    suspend fun refresh() {
        syncer.syncNow()
    }

    private suspend fun <T> call(block: suspend () -> Response<T>): ActionResult<T> = apiCall(block)

    /** After a change on the server, a sync brings what it moved. */
    private suspend fun <T> ActionResult<T>.synced(): ActionResult<T> = also { if (it is ActionResult.Ok) syncer.syncNow() }
}

/** One API call as an [ActionResult]: no connection is [ActionResult.Offline], an error answer its status and `code`. */
internal suspend fun <T> apiCall(block: suspend () -> Response<T>): ActionResult<T> = try {
    val response = block()
    if (response.isSuccessful) {
        @Suppress("UNCHECKED_CAST")
        ActionResult.Ok(response.body() ?: Unit as T)
    } else {
        val code = response.errorBody()?.string()?.let { runCatching { JbJson.decodeFromString(ProblemDto.serializer(), it).code }.getOrNull() }
        ActionResult.Failed(response.code(), code)
    }
} catch (e: CancellationException) {
    throw e
} catch (_: IOException) {
    ActionResult.Offline
}

internal inline fun <T, R> ActionResult<T>.then(transform: (T) -> R): ActionResult<R> = when (this) {
    is ActionResult.Ok -> ActionResult.Ok(transform(value))
    ActionResult.Offline -> ActionResult.Offline
    is ActionResult.Failed -> this
}
