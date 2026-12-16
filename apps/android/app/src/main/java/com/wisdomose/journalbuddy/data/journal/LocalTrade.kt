package com.wisdomose.journalbuddy.data.journal

import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.InstrumentDto
import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.RuleCheckInput
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.TagDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TradeExitDto
import com.wisdomose.journalbuddy.api.models.TradeRuleCheckDto
import com.wisdomose.journalbuddy.api.models.TradeTagDto
import com.wisdomose.journalbuddy.calc.Sessions
import com.wisdomose.journalbuddy.calc.TradeMath
import com.wisdomose.journalbuddy.calc.TradeMath.Direction
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

/**
 * The trade as the phone shows it between saving and the server's answer: the PUT body it sends, dressed
 * with names and the preview numbers from the app's copy of the formulas (PLAN.md §5: risk, planned R and
 * pips, and realized R and P&L when it is closed). Rule breaks are the server's alone, so a trade the
 * server hasn't seen has none yet. The server's copy replaces this when the write is confirmed.
 */
object LocalTrade {
    data class Context(
        val account: AccountDto,
        val instrument: InstrumentDto,
        val setup: SetupDto?,
        val tags: List<TagDto>,
        /** The rate from the instrument's quote currency to the account currency; null when not cached. */
        val rate: BigDecimal?,
        val zone: ZoneId,
    )

    fun build(id: String, put: PutTradeDto, ctx: Context, previous: TradeDto?, now: Instant): TradeDto {
        val direction = if (put.direction == PutTradeDto.Direction.short) Direction.SHORT else Direction.LONG
        val entry = BigDecimal(put.entryPrice)
        val stop = BigDecimal(put.stopPrice)
        // R is measured against the first stop (§5); an edit keeps it.
        val stopInitial = previous?.stopPriceInitial?.let(::BigDecimal) ?: stop
        val target = put.targetPrice?.let(::BigDecimal)
        val size = BigDecimal(put.propertySize)
        val contract = BigDecimal(ctx.instrument.contractSize)
        val pip = BigDecimal(ctx.instrument.pipSize)
        val rate = previous?.fxRateUsed?.let(::BigDecimal) ?: ctx.rate

        val exits = put.exits.map { TradeMath.Exit(BigDecimal(it.price), BigDecimal(it.propertySize)) }
        val exited = exits.fold(BigDecimal.ZERO) { sum, e -> sum.add(e.size) }
        val closed = exits.isNotEmpty() && exited.compareTo(size) >= 0
        val exitPrice = if (closed) TradeMath.averageExit(exits) else null
        val realizedR = if (closed) TradeMath.realizedR(direction, entry, stopInitial, exits) else null
        val commission = put.commission?.let(::BigDecimal) ?: BigDecimal.ZERO
        val swap = put.swapFunding?.let(::BigDecimal) ?: BigDecimal.ZERO
        val gross = if (closed && rate != null) TradeMath.grossPnl(direction, entry, exits, contract, rate) else null
        val net = gross?.let { TradeMath.netPnl(it, commission, swap) }
        val resultPips = exitPrice?.let { TradeMath.resultPips(direction, entry, it, pip) }
        val result = when {
            !closed -> null
            realizedR != null -> sign(realizedR)
            net != null -> sign(net)
            else -> resultPips?.let(::sign)
        }

        val opened = Instant.parse(put.openedAt)
        val variant = ctx.setup?.variants?.firstOrNull { it.id == put.variantId }
            ?: ctx.setup?.variants?.firstOrNull { it.status.value == "main" }
        val checks = put.ruleChecks
        val effective = variant?.effectiveRules.orEmpty()
        val ruleChecks = if (ctx.setup == null) emptyList() else effective.map { rule ->
            val followed = checks?.any { it.followed && it.matches(rule.setupRuleId, rule.variantRuleChangeId) } ?: false
            TradeRuleCheckDto(
                id = rule.variantRuleChangeId ?: rule.setupRuleId ?: "",
                setupRuleId = rule.setupRuleId,
                variantRuleChangeId = rule.variantRuleChangeId,
                kind = TradeRuleCheckDto.Kind.entries.firstOrNull { it.value == rule.kind.value } ?: TradeRuleCheckDto.Kind.entry,
                text = rule.text,
                followed = followed,
            )
        }
        val tagIds = put.tagIds ?: previous?.tags?.map { it.id }.orEmpty()
        val tags = ctx.tags.filter { it.id in tagIds }.map { t ->
            TradeTagDto(t.id, TradeTagDto.Kind.entries.firstOrNull { it.value == t.kind.value } ?: TradeTagDto.Kind.mood, t.name)
        }
        val stamp = now.toString()

        return TradeDto(
            id = id,
            version = previous?.version ?: 0,
            accountId = put.accountId,
            accountName = ctx.account.name,
            accountCurrency = ctx.account.accountCurrency,
            instrumentId = put.instrumentId,
            symbol = ctx.instrument.symbol,
            setupId = put.setupId,
            setupName = ctx.setup?.name,
            variantId = variant?.id,
            variantKey = variant?.key,
            variantName = variant?.name,
            direction = if (direction == Direction.SHORT) TradeDto.Direction.short else TradeDto.Direction.long,
            status = if (closed) TradeDto.Status.closed else TradeDto.Status.open,
            entryPrice = put.entryPrice,
            stopPrice = put.stopPrice,
            stopPriceInitial = stopInitial.toPlainString(),
            targetPrice = put.targetPrice,
            exitPrice = exitPrice?.stripTrailingZeros()?.toPlainString(),
            propertySize = put.propertySize,
            openedAt = put.openedAt,
            closedAt = if (closed) put.exits.maxOf { it.at } else null,
            tradingDay = opened.atZone(ctx.zone).toLocalDate().toString(),
            session = Sessions.sessionAt(opened)?.let { s -> TradeDto.Session.entries.firstOrNull { it.value == s.wire } },
            commission = commission.toPlainString(),
            swapFunding = swap.toPlainString(),
            leverage = put.leverage,
            source = previous?.source ?: TradeDto.Source.manual,
            externalId = previous?.externalId,
            brokerPnl = previous?.brokerPnl,
            fxRateUsed = rate?.toPlainString(),
            riskMode = put.riskMode?.let { m -> TradeDto.RiskMode.entries.firstOrNull { it.value == m.value } },
            riskValue = put.riskValue,
            riskAmount = rate?.let { TradeMath.riskAmount(entry, stopInitial, size, contract, it).toPlainString() },
            plannedR = TradeMath.plannedR(direction, entry, stopInitial, target)?.toPlainString(),
            realizedR = realizedR?.toPlainString(),
            stopPips = TradeMath.pipsBetween(entry, stop, pip).toPlainString(),
            targetPips = target?.let { TradeMath.pipsBetween(entry, it, pip).toPlainString() },
            resultPips = resultPips?.toPlainString(),
            grossPnl = gross?.toPlainString(),
            netPnl = net?.toPlainString(),
            result = result,
            ruleBreaks = emptyList(),
            ruleChecks = ruleChecks,
            exits = put.exits.map { TradeExitDto(it.id, it.price, it.propertySize, it.at) },
            tags = tags,
            screenshots = previous?.screenshots.orEmpty(),
            events = previous?.events.orEmpty(),
            notes = put.notes,
            clientUpdatedAt = put.clientUpdatedAt,
            createdAt = previous?.createdAt ?: stamp,
            updatedAt = stamp,
            deletedAt = null,
        )
    }

    private fun sign(x: BigDecimal) = when (x.signum()) {
        1 -> TradeDto.Result.win
        -1 -> TradeDto.Result.loss
        else -> TradeDto.Result.breakeven
    }

    private fun RuleCheckInput.matches(setupRuleId: String?, changeId: String?) =
        if (changeId != null) variantRuleChangeId == changeId else setupRuleId != null && this.setupRuleId == setupRuleId && variantRuleChangeId == null

    /** The PUT body that reproduces a trade as the server has it, to change one thing and send it back. */
    fun putOf(trade: TradeDto, clientUpdatedAt: String): PutTradeDto = PutTradeDto(
        accountId = trade.accountId,
        instrumentId = trade.instrumentId,
        direction = if (trade.direction == TradeDto.Direction.short) PutTradeDto.Direction.short else PutTradeDto.Direction.long,
        entryPrice = trade.entryPrice,
        stopPrice = trade.stopPrice ?: trade.stopPriceInitial ?: trade.entryPrice,
        propertySize = trade.propertySize,
        openedAt = trade.openedAt,
        exits = trade.exits.map { com.wisdomose.journalbuddy.api.models.TradeExitInput(it.id, it.price, it.propertySize, it.at) },
        clientUpdatedAt = clientUpdatedAt,
        setupId = trade.setupId,
        variantId = trade.variantId,
        targetPrice = trade.targetPrice,
        riskMode = trade.riskMode?.let { m -> PutTradeDto.RiskMode.entries.firstOrNull { it.value == m.value } },
        riskValue = trade.riskValue,
        commission = trade.commission,
        swapFunding = trade.swapFunding,
        leverage = trade.leverage,
        notes = trade.notes,
        tagIds = trade.tags.map { it.id },
        ruleChecks = trade.ruleChecks.map { RuleCheckInput(it.followed, it.setupRuleId, it.variantRuleChangeId) },
    )
}
