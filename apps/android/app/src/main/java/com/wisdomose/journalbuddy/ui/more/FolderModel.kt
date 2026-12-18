package com.wisdomose.journalbuddy.ui.more

import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TradeFilterDto
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.ui.main.resultSign
import java.time.LocalDate

/** Whether a trade's rules were kept: any, broken (`ruleBroken: true`) or all followed (`false`). */
enum class RuleFilter { Any, Broken, Followed }

/**
 * A folder's saved filter as the folder sheet edits it (PLAN.md §7: any subset of accounts, pairs, sessions,
 * setups, variants, tags, result, rule broken and last days; AND between fields, OR within one). The server
 * applies it; [matches] is the phone's own reading, for the count shown while editing.
 */
data class FolderFilter(
    val accountIds: Set<String> = emptySet(),
    val instrumentIds: Set<String> = emptySet(),
    val sessions: Set<TradeDto.Session> = emptySet(),
    val setupIds: Set<String> = emptySet(),
    val variantIds: Set<String> = emptySet(),
    val tagIds: Set<String> = emptySet(),
    val result: TradeFilterDto.Result? = null,
    val rules: RuleFilter = RuleFilter.Any,
    val lastDays: Int? = null,
) {
    fun toDto() = TradeFilterDto(
        accountIds = accountIds.sorted().ifEmpty { null },
        instrumentIds = instrumentIds.sorted().ifEmpty { null },
        sessions = sessions.mapNotNull { s -> TradeFilterDto.Sessions.entries.firstOrNull { it.value == s.value } }.sortedBy { it.ordinal }.ifEmpty { null },
        setupIds = setupIds.sorted().ifEmpty { null },
        variantIds = variantIds.sorted().ifEmpty { null },
        tagIds = tagIds.sorted().ifEmpty { null },
        result = result,
        ruleBroken = when (rules) { RuleFilter.Any -> null; RuleFilter.Broken -> true; RuleFilter.Followed -> false },
        lastDays = lastDays?.toLong(),
    )

    /** A setup chosen or let go; letting it go drops its variants too, which could then never match. */
    fun toggleSetup(id: String, setups: List<SetupDto>): FolderFilter =
        if (id in setupIds) {
            val dropped = setups.firstOrNull { it.id == id }?.variants.orEmpty().map { it.id }.toSet()
            copy(setupIds = setupIds - id, variantIds = variantIds - dropped)
        } else copy(setupIds = setupIds + id)

    /** [today] is the user's trading day. */
    fun matches(t: TradeEntity, today: LocalDate): Boolean {
        val b = t.body
        if (accountIds.isNotEmpty() && b.accountId !in accountIds) return false
        if (instrumentIds.isNotEmpty() && b.instrumentId !in instrumentIds) return false
        if (sessions.isNotEmpty() && b.session !in sessions) return false
        if (setupIds.isNotEmpty() && b.setupId !in setupIds) return false
        if (variantIds.isNotEmpty() && b.variantId !in variantIds) return false
        if (tagIds.isNotEmpty() && b.tags.none { it.id in tagIds }) return false
        val closed = b.status == TradeDto.Status.closed
        val sign = b.resultSign()
        val resultOk = when (result) {
            null, TradeFilterDto.Result.unknown_default_open_api -> true
            TradeFilterDto.Result.win -> closed && sign != null && sign > 0
            TradeFilterDto.Result.loss -> closed && sign != null && sign < 0
            TradeFilterDto.Result.breakeven -> closed && sign == 0
            TradeFilterDto.Result.open -> !closed
        }
        if (!resultOk) return false
        if (rules == RuleFilter.Broken && !t.ruleBroken) return false
        if (rules == RuleFilter.Followed && t.ruleBroken) return false
        lastDays?.let { n ->
            val day = runCatching { LocalDate.parse(t.tradingDay) }.getOrNull() ?: return false
            if (day < today.minusDays(n - 1L)) return false
        }
        return true
    }

    companion object {
        fun of(dto: TradeFilterDto?): FolderFilter {
            if (dto == null) return FolderFilter()
            return FolderFilter(
                accountIds = dto.accountIds.orEmpty().toSet(),
                instrumentIds = dto.instrumentIds.orEmpty().toSet(),
                sessions = dto.sessions.orEmpty().mapNotNull { s -> TradeDto.Session.entries.firstOrNull { it.value == s.value } }.toSet(),
                setupIds = dto.setupIds.orEmpty().toSet(),
                variantIds = dto.variantIds.orEmpty().toSet(),
                tagIds = dto.tagIds.orEmpty().toSet(),
                result = dto.result?.takeIf { it != TradeFilterDto.Result.unknown_default_open_api },
                rules = when (dto.ruleBroken) { true -> RuleFilter.Broken; false -> RuleFilter.Followed; null -> RuleFilter.Any },
                lastDays = dto.lastDays?.toInt(),
            )
        }

        /** The "last days" choices; a folder saved with another number keeps it as a choice too. */
        val LAST_DAYS = listOf(7, 30, 90, 365)
    }
}

/** The folders' ids with [id] moved one place up or down; null when it can't move that way. */
fun moveFolder(ids: List<String>, id: String, up: Boolean): List<String>? {
    val i = ids.indexOf(id)
    if (i < 0) return null
    val j = if (up) i - 1 else i + 1
    if (j !in ids.indices) return null
    return ids.toMutableList().apply { this[i] = this[j]; this[j] = id }
}
