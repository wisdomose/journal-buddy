import { BadRequestException, ConflictException, Inject, Injectable, NotFoundException, ServiceUnavailableException } from "@nestjs/common";
import { and, eq, inArray, isNull, notInArray, or, sql } from "drizzle-orm";
import { Decimal } from "decimal.js";
import {
  averageExit,
  dec,
  grossPnl,
  netPnl,
  plannedR,
  rateDate,
  realizedR,
  riskAmount,
  sessionAt,
  tradingDay,
} from "../calc/index.js";
import { versionConflict } from "../common/concurrency.js";
import { isUniqueViolation } from "../common/pg-errors.js";
import { userTransaction } from "../common/user-lock.js";
import { DATABASE, type Database } from "../db/client.js";
import {
  dataSource,
  DECIMAL_COLUMNS,
  instruments,
  setups,
  setupVariants,
  tags,
  tradeEvents,
  tradeExits,
  tradeRuleChecks,
  trades,
  tradeTags,
  tradingAccounts,
} from "../db/schema/index.js";
import { FxRatesService } from "../fx/fx-rates.service.js";
import { effectiveRulesOf, ruleKey } from "../playbook/effective-rules.js";
import { SettingsService } from "../settings/settings.service.js";
import { type RecomputeScope, RuleBreaksService } from "./rule-breaks.service.js";
import type { PutTradeDto, TradeDto } from "./trade.dto.js";
import { TradeReader } from "./trade-reader.js";

const bad = (code: string, detail: string) => new BadRequestException({ code, detail });

type TradeRow = typeof trades.$inferSelect;
type WriteTx = Parameters<Parameters<Database["transaction"]>[0]>[0];

/** Same decimal value, whatever the padding ("1.0850" = "1.085"). */
const sameDecimal = (a: string | null | undefined, b: string | null | undefined) =>
  a == null || b == null ? a == null && b == null : dec(a).eq(b);

/** The largest magnitude a `numeric(p, s)` column holds: below 10^(p − s). */
const columnLimit = (kind: keyof typeof DECIMAL_COLUMNS) => new Decimal(10).pow(DECIMAL_COLUMNS[kind].precision - DECIMAL_COLUMNS[kind].scale);

/**
 * A derived value too large for its column (a stop a hair from the entry makes R enormous; a huge size
 * makes money that no account holds) is refused as the client's input, not left to fail in Postgres.
 */
function inRange(values: Record<string, { value: Decimal | null; column: keyof typeof DECIMAL_COLUMNS }>): void {
  for (const [field, { value, column }] of Object.entries(values)) {
    if (value != null && value.abs().gte(columnLimit(column))) {
      throw bad("value_out_of_range", `${field} is too large`);
    }
  }
}

/** The instrument specs a trade is computed with (PLAN.md §6): its own copy, not the instrument's row. */
interface Specs {
  pipSize: string;
  contractSize: string;
  sizeStep: string;
  pricePrecision: number;
  baseCcy: string | null;
  quoteCcy: string;
}

/** Where an imported trade came from (PLAN.md §7, CSV import). */
export interface TradeOrigin {
  source: (typeof dataSource.enumValues)[number];
  externalId: string;
  /** The broker's own net P&L for the trade, if the file has one. */
  brokerPnl: string | null;
  /** The import that made it (undo removes its trades); null for a trade not from an import job. */
  importId: string | null;
}

/** PUT /trades' body, except that an imported trade may have no stop. */
export type ImportTradeInput = Omit<PutTradeDto, "stopPrice"> & { stopPrice: string | null };

/** Thrown inside the write when the stored rates don't resolve the pair: fetched outside it, then retried once. */
class RatesMissing extends Error {
  constructor(
    readonly currencies: string[],
    readonly onDate: string,
  ) {
    super("Exchange rates missing");
  }
}

/**
 * Writing trades (PLAN.md §5, §7, §9). PUT /trades/{id} is the offline queue's one write path: the
 * client sends the whole trade, the server recomputes every derived field with the calculation
 * module, records what changed as events, and recomputes rule breaks for every trade the change
 * reaches. Each write holds the user's lock (common/user-lock.ts) from its first read to its commit.
 */
@Injectable()
export class TradesService {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(FxRatesService) private readonly fx: FxRatesService,
    @Inject(SettingsService) private readonly settings: SettingsService,
    @Inject(RuleBreaksService) private readonly ruleBreaks: RuleBreaksService,
    @Inject(TradeReader) private readonly reader: TradeReader,
  ) {}

  async put(userId: string, id: string, body: PutTradeDto, ifMatch: number | null): Promise<{ created: boolean; trade: TradeDto }> {
    const created = await this.save(userId, id, body, ifMatch, null);
    const trade = await this.reader.loadOne(userId, id, await this.settings.timeZone(userId), this.db);
    return { created, trade: trade! };
  }

  /**
   * A trade from a CSV import (PLAN.md §7), through the same write as PUT /trades: every derived
   * field, the exchange rate (fetched for old dates), rule breaks and sync numbers. It may have no
   * stop (most broker exports carry none), and then has no risk or R; and no risk setting, since the
   * export doesn't say what the size was worked out from. The broker's P&L, when given, is its net.
   */
  async importTrade(userId: string, id: string, body: ImportTradeInput, origin: TradeOrigin): Promise<void> {
    await this.save(userId, id, body, null, origin);
  }

  private async save(userId: string, id: string, body: ImportTradeInput, ifMatch: number | null, origin: TradeOrigin | null): Promise<boolean> {
    // ── Shape checks that need more than one field ──
    if (body.variantId && !body.setupId) throw bad("variant_needs_setup", "A variant needs its setup");
    if ((body.riskMode == null) !== (body.riskValue == null)) throw bad("risk_incomplete", "Risk needs a mode and a value");
    if (!body.setupId && body.riskMode == null && origin == null) throw bad("risk_required", "Risk is required without a setup");
    if (body.riskValue != null && dec(body.riskValue).lte(0)) throw bad("risk_not_positive", "Risk must be above 0");
    const entry = dec(body.entryPrice);
    if (entry.lte(0)) throw bad("bad_price", "Entry must be above 0");
    if ((body.stopPrice != null && dec(body.stopPrice).lte(0)) || (body.targetPrice != null && dec(body.targetPrice).lte(0))) {
      throw bad("bad_price", "Prices must be above 0");
    }
    const size = dec(body.size);
    if (size.lte(0)) throw bad("bad_size", "Size must be above 0");
    const openedAt = new Date(body.openedAt);
    const exits = [...body.exits].sort((a, b) => Date.parse(a.at) - Date.parse(b.at) || (a.id < b.id ? -1 : 1));
    if (new Set(exits.map((e) => e.id)).size !== exits.length) throw bad("duplicate_exit", "Exit ids repeat");
    // Sizes are validated to the column's 8 decimals, so this sum is exactly what will be stored.
    let exited: Decimal = dec("0");
    for (const e of exits) {
      if (dec(e.size).lte(0) || dec(e.price).lte(0)) throw bad("bad_exit", "Exit price and size must be above 0");
      if (Date.parse(e.at) < openedAt.getTime()) throw bad("exit_before_open", "Exit before the trade opened");
      exited = exited.plus(e.size);
    }
    if (exited.gt(size)) throw bad("exits_exceed_size", "Exits add up to more than the size");
    for (const c of body.ruleChecks ?? []) {
      if ((c.setupRuleId == null) === (c.variantRuleChangeId == null)) throw bad("bad_rule_check", "A check names one rule");
    }

    const input = { openedAt, exits, exited, size, entry };
    try {
      return await this.write(userId, id, body, ifMatch, input, false, origin);
    } catch (error) {
      if (!(error instanceof RatesMissing)) throw error;
      // Fetched outside the transaction (an HTTP call), then the whole write runs again.
      await this.fx.ensureRates(error.currencies, error.onDate);
      return this.write(userId, id, body, ifMatch, input, true, origin);
    }
  }

  /** One write of the trade, under the user's lock; true when it created the trade. */
  private write(
    userId: string,
    id: string,
    body: ImportTradeInput,
    ifMatch: number | null,
    input: { openedAt: Date; exits: PutTradeDto["exits"]; exited: Decimal; size: Decimal; entry: Decimal },
    ratesEnsured: boolean,
    origin: TradeOrigin | null,
  ): Promise<boolean> {
    const { openedAt, exits, exited, size, entry } = input;
    return userTransaction(this.db, userId, async (tx) => {
      const timeZone = await this.settings.timeZone(userId, tx);
      // ── The trade as it is now; under the lock, so a parallel PUT of the same id has committed or not started ──
      const [existing] = await tx.select().from(trades).where(eq(trades.id, id));
      if (existing && existing.userId !== userId) throw new NotFoundException({ code: "trade_not_found", detail: "No such trade" });
      if (existing) {
        // The same edit sent again (the queue retrying after a lost response, or two sends at once): nothing to do.
        if (existing.clientUpdatedAt?.getTime() === Date.parse(body.clientUpdatedAt) && existing.deletedAt == null) return false;
        if (existing.deletedAt != null) throw versionConflict(await this.reader.loadOne(userId, id, timeZone, tx), "Trade was deleted");
        if (ifMatch !== existing.version) throw versionConflict(await this.reader.loadOne(userId, id, timeZone, tx));
      }
      // R is measured against the first stop, so only that one can't sit at the entry (a stop moved to breakeven can).
      const firstStop = existing?.stopPriceInitial ?? body.stopPrice;
      if (firstStop != null && entry.eq(firstStop)) throw bad("stop_at_entry", "Stop equals entry");

      // ── What the trade refers to, all the user's own (instruments: global or theirs) ──
      const [account] = await tx
        .select()
        .from(tradingAccounts)
        .where(and(eq(tradingAccounts.id, body.accountId), eq(tradingAccounts.userId, userId)));
      if (!account) throw bad("unknown_account", "No such account");
      // The trade keeps its own copy of the instrument's specs; a new copy only when the instrument changes.
      let specs: Specs;
      if (existing && existing.instrumentId === body.instrumentId) {
        specs = existing;
      } else {
        const [instrument] = await tx
          .select()
          .from(instruments)
          .where(and(eq(instruments.id, body.instrumentId), or(isNull(instruments.userId), eq(instruments.userId, userId))));
        if (!instrument) throw bad("unknown_instrument", "No such instrument");
        specs = instrument;
      }
      if (!size.div(specs.sizeStep).isInteger()) throw bad("size_off_step", `Size must be a multiple of ${dec(specs.sizeStep).toString()}`);

      let setup: typeof setups.$inferSelect | undefined;
      let variant: typeof setupVariants.$inferSelect | undefined;
      if (body.setupId) {
        [setup] = await tx.select().from(setups).where(and(eq(setups.id, body.setupId), eq(setups.userId, userId)));
        if (!setup) throw bad("unknown_setup", "No such setup");
        [variant] = await tx
          .select()
          .from(setupVariants)
          .where(and(eq(setupVariants.setupId, setup.id), body.variantId ? eq(setupVariants.id, body.variantId) : eq(setupVariants.status, "main")));
        if (!variant) throw bad("unknown_variant", "No such variant of this setup");
      }
      const tagIds = body.tagIds ? [...new Set(body.tagIds)] : undefined;
      if (tagIds?.length) {
        const owned = await tx.select({ id: tags.id }).from(tags).where(and(eq(tags.userId, userId), inArray(tags.id, tagIds)));
        if (owned.length !== tagIds.length) throw bad("unknown_tag", "No such tag");
      }

      // ── The rate: chosen once from the stored rows and kept, unless what it depends on changes ──
      const onDate = rateDate(openedAt);
      let fxRate: string;
      const beforeCurrency =
        existing == null
          ? null
          : existing.accountId === account.id
            ? account.accountCurrency
            : ((await tx.select({ c: tradingAccounts.accountCurrency }).from(tradingAccounts).where(eq(tradingAccounts.id, existing.accountId)))[0]?.c ?? null);
      if (existing?.fxRateUsed != null && rateDate(existing.openedAt) === onDate && existing.quoteCcy === specs.quoteCcy && beforeCurrency === account.accountCurrency) {
        fxRate = existing.fxRateUsed;
      } else {
        const chosen = await this.fx.chooseStoredRate(specs.quoteCcy, account.accountCurrency, onDate);
        if (!chosen) {
          if (!ratesEnsured) throw new RatesMissing([specs.quoteCcy, account.accountCurrency], onDate);
          throw new ServiceUnavailableException({ code: "fx_rate_unavailable", detail: "No exchange rate yet" });
        }
        fxRate = chosen.rate.toString();
      }

      // ── Derived fields, all from the calculation module ──
      // An imported trade may have no stop: then it has no risk and no R, only P&L.
      const stopInitial = firstStop;
      const contractSize = specs.contractSize;
      const closed = exits.length > 0 && exited.eq(size);
      const avg = averageExit(exits);
      const closedAt = closed ? new Date(exits[exits.length - 1]!.at) : null;
      const r = closed && stopInitial != null ? realizedR({ direction: body.direction, entry: body.entryPrice, stopInitial, exits }) : null;
      const gross = closed ? grossPnl({ direction: body.direction, entry: body.entryPrice, exits, contractSize, rate: fxRate }) : null;
      const commission = body.commission ?? "0";
      const swapFunding = body.swapFunding ?? "0";
      const risk = stopInitial == null ? null : riskAmount({ entry: body.entryPrice, stop: stopInitial, size: body.size, contractSize, rate: fxRate });
      const planned = stopInitial == null ? null : plannedR({ direction: body.direction, entry: body.entryPrice, stopInitial, target: body.targetPrice ?? null });
      const brokerPnl = origin?.brokerPnl ?? existing?.brokerPnl ?? null;
      const net = gross == null ? null : netPnl({ grossPnl: gross, commission, swapFunding, brokerPnl });
      inRange({
        riskAmount: { value: risk, column: "money" },
        plannedR: { value: planned, column: "r" },
        realizedR: { value: r, column: "r" },
        grossPnl: { value: gross, column: "money" },
        netPnl: { value: net, column: "money" },
      });
      const values = {
        userId,
        accountId: account.id,
        instrumentId: body.instrumentId,
        pipSize: specs.pipSize,
        contractSize: specs.contractSize,
        sizeStep: specs.sizeStep,
        pricePrecision: specs.pricePrecision,
        baseCcy: specs.baseCcy,
        quoteCcy: specs.quoteCcy,
        setupId: setup?.id ?? null,
        variantId: variant?.id ?? null,
        direction: body.direction,
        entryPrice: body.entryPrice,
        stopPrice: body.stopPrice,
        stopPriceInitial: stopInitial,
        targetPrice: body.targetPrice ?? null,
        exitPrice: avg?.toString() ?? null,
        size: body.size,
        openedAt,
        closedAt,
        status: closed ? ("closed" as const) : ("open" as const),
        commission,
        swapFunding,
        leverage: body.leverage ?? null,
        fxRateUsed: fxRate,
        session: sessionAt(openedAt),
        riskMode: body.riskMode ?? null,
        riskValue: body.riskValue ?? null,
        riskAmount: risk?.toFixed(2) ?? null,
        plannedR: planned?.toFixed(2) ?? null,
        realizedR: r?.toFixed(2) ?? null,
        grossPnl: gross?.toFixed(2) ?? null,
        netPnl: net?.toFixed(2) ?? null,
        notes: body.notes ?? null,
        clientUpdatedAt: new Date(body.clientUpdatedAt),
      };

      if (existing) {
        await tx.update(trades).set({ ...values, version: sql`${trades.version} + 1` }).where(eq(trades.id, id));
      } else {
        await tx.insert(trades).values({
          id,
          ...values,
          ...(origin ? { source: origin.source, externalId: origin.externalId, brokerPnl: origin.brokerPnl, importId: origin.importId } : {}),
        });
      }

      // ── Exits: the full set. An id this trade doesn't have yet is a new row, and an id some other
      // trade (anyone's) already has is refused rather than silently left out ──
      const oldExits = existing ? await tx.select().from(tradeExits).where(eq(tradeExits.tradeId, id)) : [];
      const oldExitIds = new Set(oldExits.map((e) => e.id));
      if (existing) {
        await tx
          .delete(tradeExits)
          .where(exits.length ? and(eq(tradeExits.tradeId, id), notInArray(tradeExits.id, exits.map((e) => e.id))) : eq(tradeExits.tradeId, id));
      }
      for (const e of exits) {
        const old = oldExits.find((o) => o.id === e.id);
        if (old) {
          if (!sameDecimal(old.price, e.price) || !sameDecimal(old.size, e.size) || old.at.getTime() !== Date.parse(e.at)) {
            await tx
              .update(tradeExits)
              .set({ price: e.price, size: e.size, at: new Date(e.at), version: sql`${tradeExits.version} + 1` })
              .where(and(eq(tradeExits.id, e.id), eq(tradeExits.tradeId, id)));
          }
          continue;
        }
        try {
          await tx.insert(tradeExits).values({ id: e.id, userId, tradeId: id, price: e.price, size: e.size, at: new Date(e.at) });
        } catch (error) {
          if (isUniqueViolation(error)) throw new ConflictException({ code: "exit_id_taken", detail: "An exit id is already used" });
          throw error;
        }
      }

      // ── Tags: the full set, when sent ──
      if (tagIds) {
        await tx.delete(tradeTags).where(eq(tradeTags.tradeId, id));
        if (tagIds.length) await tx.insert(tradeTags).values(tagIds.map((tagId) => ({ userId, tradeId: id, tagId })));
      }

      // ── The checklist: the variant's effective rules when logged (or when the variant changes) ──
      await this.writeChecklist(tx, userId, id, existing ?? null, variant ?? null, body.ruleChecks);

      // ── Events: what this write changed ──
      await this.recordEvents(tx, userId, id, existing ?? null, body, exits, oldExitIds, closed, avg, r);

      // ── Rule breaks for every trade this write reaches ──
      await this.ruleBreaks.recompute(userId, reach(existing ?? null, { accountId: account.id, setupId: setup?.id ?? null, openedAt, closed }, timeZone), tx);
      return !existing;
    });
  }

  /**
   * A new trade, or one whose setup or variant changed, is checked against its variant's effective
   * rules as they are now; otherwise it keeps its checklist and only `followed` changes. Checks sent
   * for rules not on the checklist are ignored (the playbook may have changed while the phone was
   * offline), and a rule not sent is not followed.
   */
  private async writeChecklist(
    tx: WriteTx,
    userId: string,
    tradeId: string,
    existing: TradeRow | null,
    variant: typeof setupVariants.$inferSelect | null,
    sent: PutTradeDto["ruleChecks"],
  ): Promise<void> {
    const followed = new Set((sent ?? []).filter((c) => c.followed).map(ruleKey));
    const rebuild = !existing || existing.variantId !== (variant?.id ?? null) || existing.setupId !== (variant?.setupId ?? null);
    if (rebuild) {
      if (existing) await tx.delete(tradeRuleChecks).where(eq(tradeRuleChecks.tradeId, tradeId));
      if (!variant) return;
      const rules = await effectiveRulesOf(tx, variant);
      if (rules.length === 0) return;
      await tx.insert(tradeRuleChecks).values(
        rules.map((rule) => ({
          userId,
          tradeId,
          setupRuleId: rule.setupRuleId,
          variantRuleChangeId: rule.variantRuleChangeId,
          ruleKind: rule.kind,
          ruleText: rule.text,
          followed: followed.has(ruleKey(rule)),
        })),
      );
      return;
    }
    if (sent === undefined) return;
    const checklist = await tx.select().from(tradeRuleChecks).where(eq(tradeRuleChecks.tradeId, tradeId));
    for (const check of checklist) {
      const now = followed.has(ruleKey(check));
      if (now !== check.followed) {
        await tx.update(tradeRuleChecks).set({ followed: now, version: sql`${tradeRuleChecks.version} + 1` }).where(eq(tradeRuleChecks.id, check.id));
      }
    }
  }

  private async recordEvents(
    tx: WriteTx,
    userId: string,
    tradeId: string,
    existing: TradeRow | null,
    body: ImportTradeInput,
    exits: PutTradeDto["exits"],
    oldExitIds: Set<string>,
    closed: boolean,
    avg: Decimal | null,
    r: Decimal | null,
  ): Promise<void> {
    const events: (typeof tradeEvents.$inferInsert)[] = [];
    const at = new Date(body.clientUpdatedAt);
    if (!existing) {
      events.push({ userId, tradeId, at: new Date(body.openedAt), kind: "opened", data: { entryPrice: body.entryPrice, stopPrice: body.stopPrice, size: body.size } });
    } else if (existing.stopPrice != null && body.stopPrice != null && !sameDecimal(existing.stopPrice, body.stopPrice)) {
      events.push({ userId, tradeId, at, kind: "stop_moved", data: { from: dec(existing.stopPrice).toString(), to: dec(body.stopPrice).toString() } });
    }
    const newExits = exits.filter((e) => !oldExitIds.has(e.id));
    const closesNow = closed && existing?.status !== "closed";
    newExits.forEach((e, i) => {
      if (closesNow && i === newExits.length - 1) return;
      events.push({ userId, tradeId, at: new Date(e.at), kind: "partial", data: { exitId: e.id, price: e.price, size: e.size } });
    });
    if (closesNow) {
      events.push({
        userId,
        tradeId,
        at: new Date(exits[exits.length - 1]!.at),
        kind: "closed",
        data: { exitPrice: avg?.toString() ?? null, realizedR: r?.toFixed(2) ?? null },
      });
    }
    const notes = body.notes?.trim() ? body.notes : null;
    if (notes != null && notes !== (existing?.notes ?? null)) events.push({ userId, tradeId, at, kind: "note", data: { text: notes } });
    if (events.length) await tx.insert(tradeEvents).values(events);
  }

  /** Soft delete; the trades it shared a day with lose any break it caused. */
  async delete(userId: string, id: string, ifMatch: number | null): Promise<void> {
    await userTransaction(this.db, userId, async (tx) => {
      const timeZone = await this.settings.timeZone(userId, tx);
      const [existing] = await tx.select().from(trades).where(and(eq(trades.id, id), eq(trades.userId, userId)));
      if (!existing || existing.deletedAt) throw new NotFoundException({ code: "trade_not_found", detail: "No such trade" });
      if (ifMatch != null && ifMatch !== existing.version) throw versionConflict(await this.reader.loadOne(userId, id, timeZone, tx));
      await tx.update(trades).set({ deletedAt: new Date(), version: sql`${trades.version} + 1` }).where(eq(trades.id, id));
      await this.ruleBreaks.recompute(userId, reach(existing, null, timeZone), tx);
    });
  }
}

/**
 * Every trade whose rule breaks a write can change (PLAN.md §7): the trades of the old and the new
 * (account, setup) on the old and the new trading day; and when the trade was or is closed, every
 * trade of the old and the new account, because its P&L moves those accounts' equity, which later
 * trades' percentage limits read. `after` is null for a delete.
 */
function reach(
  before: TradeRow | null,
  after: { accountId: string; setupId: string | null; openedAt: Date; closed: boolean } | null,
  timeZone: string,
): RecomputeScope {
  const pairs: RecomputeScope["pairs"] = [];
  const days: string[] = [];
  const accountIds: string[] = [];
  for (const t of [before, after]) {
    if (!t) continue;
    pairs.push({ accountId: t.accountId, setupId: t.setupId });
    days.push(tradingDay(t.openedAt, timeZone));
  }
  if (before?.status === "closed") accountIds.push(before.accountId);
  if (after?.closed) accountIds.push(after.accountId);
  return { pairs, days, accountIds: [...new Set(accountIds)] };
}
