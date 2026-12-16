import { BadRequestException, Inject, Injectable } from "@nestjs/common";
import { inOrder } from "../common/in-order.js";
import { and, asc, eq, inArray, isNull, or, sql } from "drizzle-orm";
import { dec, effectiveLimits, type Limits, roundR } from "../calc/index.js";
import { trimDecimal } from "../common/decimal-text.js";
import { DATABASE, type Database } from "../db/client.js";
import { setupRules, setups, setupVariants, tradeRuleChecks, trades, variantRuleChanges } from "../db/schema/index.js";
import type { Tx } from "../db/client.js";
import { resultValue } from "../trades/trade-filter.js";
import { effectiveRulesByVariant } from "./effective-rules.js";
import type { LimitOverridesDto, LimitsDto, PlaybookStatsDto, RuleChangeInput, SetupDto, VariantDto } from "./playbook.dto.js";

type SetupRow = typeof setups.$inferSelect;
type VariantRow = typeof setupVariants.$inferSelect;
type ChangeRow = typeof variantRuleChanges.$inferSelect;

const bad = (code: string, detail: string) => new BadRequestException({ code, detail });
const optDec = (v: string | null) => (v == null ? null : trimDecimal(v));

interface Tally {
  closed: number;
  open: number;
  wins: number;
  losses: number;
  breakeven: number;
  sumR: string;
  clean: number;
}

const emptyTally = (): Tally => ({ closed: 0, open: 0, wins: 0, losses: 0, breakeven: 0, sumR: "0", clean: 0 });

function statsOf(t: Tally): PlaybookStatsDto {
  const pct = (n: number) => (t.closed === 0 ? null : dec(String(n)).times(100).div(t.closed).toDecimalPlaces(1, 6).toFixed(1));
  return {
    trades: t.closed,
    openTrades: t.open,
    wins: t.wins,
    losses: t.losses,
    breakeven: t.breakeven,
    winRate: pct(t.wins),
    avgR: t.closed === 0 ? null : roundR(dec(t.sumR).div(t.closed)).toFixed(2),
    netR: dec(t.sumR).toFixed(2),
    rulesFollowedPct: pct(t.clean),
  };
}

const limitsDto = (l: Limits): LimitsDto => ({
  riskMode: l.riskMode!,
  riskValue: trimDecimal(String(l.riskValue)),
  dailyLossStopR: l.dailyLossStopR == null ? null : trimDecimal(String(l.dailyLossStopR)),
  maxTradesPerDay: l.maxTradesPerDay,
  cooloffMinutes: l.cooloffMinutes,
});

const overridesDto = (v: VariantRow): LimitOverridesDto => ({
  riskMode: v.riskMode,
  riskValue: optDec(v.riskValue),
  dailyLossStopR: optDec(v.dailyLossStopR),
  maxTradesPerDay: v.maxTradesPerDay,
  cooloffMinutes: v.cooloffMinutes,
});

/** A1 … Z, then AA, AB …: the first key the setup hasn't used. */
export function nextVariantKey(used: readonly string[]): string {
  const taken = new Set(used);
  const letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
  for (const a of letters) if (!taken.has(a)) return a;
  for (const a of letters) for (const b of letters) if (!taken.has(a + b)) return a + b;
  throw bad("too_many_variants", "Too many variants");
}

/** Setups, rules and variants as the Playbook and Setup screens show them (PLAN.md §1, §6). */
@Injectable()
export class PlaybookService {
  constructor(@Inject(DATABASE) private readonly db: Database) {}

  async load(setupRows: SetupRow[], tx: Tx = this.db): Promise<SetupDto[]> {
    if (setupRows.length === 0) return [];
    const ids = setupRows.map((s) => s.id);
    const [rules, variants, changes, tallies] = await inOrder([
      tx
        .select()
        .from(setupRules)
        .where(and(inArray(setupRules.setupId, ids), eq(setupRules.archived, false)))
        .orderBy(asc(setupRules.position), asc(setupRules.id)),
      tx.select().from(setupVariants).where(inArray(setupVariants.setupId, ids)),
      tx
        .select({ change: variantRuleChanges })
        .from(variantRuleChanges)
        .innerJoin(setupVariants, eq(setupVariants.id, variantRuleChanges.variantId))
        .where(and(inArray(setupVariants.setupId, ids), eq(variantRuleChanges.archived, false)))
        .orderBy(asc(variantRuleChanges.id)),
      tx
        .select({
          setupId: trades.setupId,
          variantId: trades.variantId,
          closed: sql<number>`count(*) filter (where ${trades.status} = 'closed')::int`,
          open: sql<number>`count(*) filter (where ${trades.status} = 'open')::int`,
          wins: sql<number>`count(*) filter (where ${trades.status} = 'closed' and ${resultValue()} > 0)::int`,
          losses: sql<number>`count(*) filter (where ${trades.status} = 'closed' and ${resultValue()} < 0)::int`,
          breakeven: sql<number>`count(*) filter (where ${trades.status} = 'closed' and ${resultValue()} = 0)::int`,
          sumR: sql<string>`coalesce(sum(${trades.realizedR}) filter (where ${trades.status} = 'closed'), 0)::text`,
          clean: sql<number>`count(*) filter (where ${trades.status} = 'closed' and cardinality(${trades.ruleBreaks}) = 0)::int`,
        })
        .from(trades)
        .where(and(inArray(trades.setupId, ids), isNull(trades.deletedAt)))
        .groupBy(trades.setupId, trades.variantId),
    ]);
    const effective = await effectiveRulesByVariant(tx, variants);
    const tallyBy = new Map(tallies.map((t) => [t.variantId ?? `setup:${t.setupId}`, t]));

    return setupRows.map((s) => {
      const setupLimits: Limits = s;
      const own = variants.filter((v) => v.setupId === s.id).sort((a, b) => a.key.length - b.key.length || a.key.localeCompare(b.key));
      const total = emptyTally();
      for (const t of tallies.filter((t) => t.setupId === s.id)) {
        total.closed += t.closed;
        total.open += t.open;
        total.wins += t.wins;
        total.losses += t.losses;
        total.breakeven += t.breakeven;
        total.clean += t.clean;
        total.sumR = dec(total.sumR).plus(t.sumR).toString();
      }
      const variantDtos: VariantDto[] = own.map((v) => ({
        id: v.id,
        setupId: v.setupId,
        key: v.key,
        name: v.name,
        parentVariantId: v.parentVariantId,
        status: v.status,
        decideAfterTrades: v.decideAfterTrades,
        overrides: overridesDto(v),
        limits: limitsDto(effectiveLimits(setupLimits, v)),
        ruleChanges: changes
          .filter((c) => c.change.variantId === v.id)
          .map(({ change: c }) => ({ id: c.id, setupRuleId: c.setupRuleId, action: c.action, kind: c.kind, text: c.text, position: c.position })),
        effectiveRules: effective.get(v.id) ?? [],
        stats: statsOf(tallyBy.get(v.id) ?? emptyTally()),
        version: v.version,
      }));
      return {
        id: s.id,
        name: s.name,
        description: s.description,
        sessions: s.sessions,
        instrumentIds: s.instrumentIds,
        archived: s.archived,
        limits: limitsDto(setupLimits),
        rules: rules.filter((r) => r.setupId === s.id).map((r) => ({ id: r.id, kind: r.kind, text: r.text, position: r.position, version: r.version })),
        variants: variantDtos,
        stats: statsOf(total.closed + total.open === 0 ? emptyTally() : total),
        version: s.version,
      };
    });
  }

  async loadOne(setup: SetupRow, tx: Tx = this.db): Promise<SetupDto> {
    return (await this.load([setup], tx))[0]!;
  }

  /** Whether any trade (deleted ones too) checked against these Base rules or rule changes. */
  async checked(tx: Tx, ids: { setupRuleIds?: string[]; changeIds?: string[] }): Promise<Set<string>> {
    const conditions = [];
    if (ids.setupRuleIds?.length) conditions.push(inArray(tradeRuleChecks.setupRuleId, ids.setupRuleIds));
    if (ids.changeIds?.length) conditions.push(inArray(tradeRuleChecks.variantRuleChangeId, ids.changeIds));
    if (conditions.length === 0) return new Set();
    const rows = await tx
      .selectDistinct({ setupRuleId: tradeRuleChecks.setupRuleId, changeId: tradeRuleChecks.variantRuleChangeId })
      .from(tradeRuleChecks)
      .where(or(...conditions));
    return new Set(rows.flatMap((r) => [r.setupRuleId, r.changeId].filter((v): v is string => v != null)));
  }

  /**
   * Replaces a variant's rule changes with `inputs` (the full set). A change some trade was checked
   * against is archived rather than deleted, so its trades keep pointing at it.
   */
  async setRuleChanges(tx: Tx, userId: string, setupId: string, variantId: string, inputs: RuleChangeInput[]): Promise<void> {
    const liveRules = await tx
      .select({ id: setupRules.id })
      .from(setupRules)
      .where(and(eq(setupRules.setupId, setupId), eq(setupRules.archived, false)));
    const ruleIds = new Set(liveRules.map((r) => r.id));
    const existing = await tx
      .select()
      .from(variantRuleChanges)
      .where(and(eq(variantRuleChanges.variantId, variantId), eq(variantRuleChanges.archived, false)));
    const existingById = new Map(existing.map((c) => [c.id, c]));

    const seenRules = new Set<string>();
    for (const input of inputs) {
      if (input.id && !existingById.has(input.id)) throw bad("unknown_rule_change", "No such rule change on this variant");
      if (input.action === "add") {
        if (input.setupRuleId) throw bad("bad_rule_change", "An added rule names no Base rule");
        if (input.kind == null || input.text == null || input.position == null) throw bad("bad_rule_change", "An added rule needs kind, text and position");
      } else {
        if (!input.setupRuleId || !ruleIds.has(input.setupRuleId)) throw bad("bad_rule_change", "Name a Base rule of this setup");
        if (seenRules.has(input.setupRuleId)) throw bad("bad_rule_change", "One change per Base rule");
        seenRules.add(input.setupRuleId);
        if (input.action === "replace" && input.text == null) throw bad("bad_rule_change", "A replacement needs text");
      }
    }

    const keep = new Set(inputs.flatMap((i) => (i.id ? [i.id] : [])));
    const dropped = existing.filter((c) => !keep.has(c.id));
    const used = await this.checked(tx, { changeIds: dropped.map((c) => c.id) });
    for (const c of dropped) {
      if (used.has(c.id)) await tx.update(variantRuleChanges).set({ archived: true }).where(eq(variantRuleChanges.id, c.id));
      else await tx.delete(variantRuleChanges).where(eq(variantRuleChanges.id, c.id));
    }
    const shape = (i: RuleChangeInput) => ({
      action: i.action,
      setupRuleId: i.action === "add" ? null : i.setupRuleId!,
      kind: i.action === "remove" ? null : (i.kind ?? null),
      text: i.action === "remove" ? null : (i.text ?? null),
      position: i.action === "remove" ? null : (i.position ?? null),
    });
    // Updates that move a change to another Base rule go through archive-free updates; the unique
    // index (one live change per Base rule) holds because the inputs were checked above.
    for (const input of inputs.filter((i) => i.id)) {
      const before = existingById.get(input.id!)!;
      const after = shape(input);
      if (!sameChange(before, after)) {
        await tx.update(variantRuleChanges).set({ ...after, version: sql`${variantRuleChanges.version} + 1` }).where(eq(variantRuleChanges.id, before.id));
      }
    }
    const added = inputs.filter((i) => !i.id).map((i) => ({ userId, variantId, ...shape(i) }));
    if (added.length) await tx.insert(variantRuleChanges).values(added);
  }

  /** Copies a variant's live rule changes onto another. */
  async copyRuleChanges(tx: Tx, userId: string, from: string, to: string): Promise<void> {
    const source = await tx
      .select()
      .from(variantRuleChanges)
      .where(and(eq(variantRuleChanges.variantId, from), eq(variantRuleChanges.archived, false)));
    if (source.length) {
      await tx.insert(variantRuleChanges).values(
        source.map((c) => ({ userId, variantId: to, setupRuleId: c.setupRuleId, action: c.action, kind: c.kind, text: c.text, position: c.position })),
      );
    }
  }
}

function sameChange(a: ChangeRow, b: Pick<ChangeRow, "action" | "setupRuleId" | "kind" | "text" | "position">): boolean {
  return a.action === b.action && a.setupRuleId === b.setupRuleId && a.kind === b.kind && a.text === b.text && a.position === b.position;
}
