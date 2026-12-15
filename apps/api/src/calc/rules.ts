import type { Decimal } from "decimal.js";
import { Temporal } from "temporal-polyfill";
import { dec, type DecimalInput, HUNDRED, roundMoney, ZERO } from "./decimal.js";
import { type InstantInput, toInstant, tradingDay } from "./time.js";
import type { RiskMode } from "./trade.js";

/** Rule breaks and the rules a variant's trades are checked against (PLAN.md §5, §6). Server only. */

export const RULE_KINDS = ["entry", "skip"] as const;
export type RuleKind = (typeof RULE_KINDS)[number];
export const RULE_CHANGE_ACTIONS = ["replace", "add", "remove"] as const;
export type RuleChangeAction = (typeof RULE_CHANGE_ACTIONS)[number];

export interface BaseRule {
  id: string;
  kind: RuleKind;
  text: string;
  position: number;
}

export interface RuleChange {
  id: string;
  setupRuleId: string | null;
  action: RuleChangeAction;
  kind: RuleKind | null;
  text: string | null;
  position: number | null;
}

/** A rule as a trade is checked against it: a Base rule as it is, or a variant change. Exactly one id is set. */
export interface EffectiveRule {
  setupRuleId: string | null;
  variantRuleChangeId: string | null;
  kind: RuleKind;
  text: string;
  position: number;
}

/**
 * A variant's effective rules: Base rules with its changes applied. A replaced rule is the change
 * (it holds the variant's wording) in the Base rule's place unless it sets its own position.
 * Order: position, then a Base rule's slot (the rule itself or the change replacing it) before an
 * added rule, then id (a Base slot by the Base rule's id, an added rule by its change's id).
 */
export function effectiveRules(base: readonly BaseRule[], changes: readonly RuleChange[]): EffectiveRule[] {
  const bySetupRule = new Map<string, RuleChange>();
  for (const c of changes) if (c.action !== "add" && c.setupRuleId) bySetupRule.set(c.setupRuleId, c);

  const rules: (EffectiveRule & { baseSlot: boolean; sortId: string })[] = [];
  for (const rule of base) {
    const change = bySetupRule.get(rule.id);
    if (change?.action === "remove") continue;
    if (change?.action === "replace") {
      rules.push({
        sortId: rule.id,
        baseSlot: true,
        setupRuleId: null,
        variantRuleChangeId: change.id,
        kind: change.kind ?? rule.kind,
        text: change.text ?? rule.text,
        position: change.position ?? rule.position,
      });
      continue;
    }
    rules.push({ sortId: rule.id, baseSlot: true, setupRuleId: rule.id, variantRuleChangeId: null, kind: rule.kind, text: rule.text, position: rule.position });
  }
  for (const c of changes) {
    if (c.action !== "add") continue;
    if (c.kind == null || c.text == null || c.position == null) throw new Error(`Added rule ${c.id} needs a kind, text and position`);
    rules.push({ sortId: c.id, baseSlot: false, setupRuleId: null, variantRuleChangeId: c.id, kind: c.kind, text: c.text, position: c.position });
  }

  rules.sort(
    (x, y) =>
      x.position - y.position || Number(y.baseSlot) - Number(x.baseSlot) || (x.sortId < y.sortId ? -1 : x.sortId > y.sortId ? 1 : 0),
  );
  return rules.map(({ setupRuleId, variantRuleChangeId, kind, text, position }) => ({ setupRuleId, variantRuleChangeId, kind, text, position }));
}

/** A setup's limits, or a variant's overrides of them (null = use the setup's). */
export interface Limits {
  riskMode: RiskMode | null;
  riskValue: DecimalInput | null;
  dailyLossStopR: DecimalInput | null;
  maxTradesPerDay: number | null;
  cooloffMinutes: number | null;
}

/** The variant's value where it sets one, else the setup's. Risk mode and value travel together. */
export function effectiveLimits(setup: Limits, variant: Limits | null): Limits {
  const riskFromVariant = variant?.riskMode != null && variant.riskValue != null;
  return {
    riskMode: riskFromVariant ? variant.riskMode : setup.riskMode,
    riskValue: riskFromVariant ? variant.riskValue : setup.riskValue,
    dailyLossStopR: variant?.dailyLossStopR ?? setup.dailyLossStopR,
    maxTradesPerDay: variant?.maxTradesPerDay ?? setup.maxTradesPerDay,
    cooloffMinutes: variant?.cooloffMinutes ?? setup.cooloffMinutes,
  };
}

export const RULE_BREAK_KINDS = [
  "unchecked_rule",
  "risk_above_limit",
  "after_daily_loss_stop",
  "over_max_trades_per_day",
  "in_cooloff",
] as const;
export type RuleBreakKind = (typeof RULE_BREAK_KINDS)[number];

export interface RuleCheck {
  setupRuleId: string | null;
  variantRuleChangeId: string | null;
  followed: boolean;
}

/** Another trade on record, for the daily limits. */
export interface DayTrade {
  id: string;
  accountId: string;
  setupId: string | null;
  openedAt: InstantInput;
  closedAt: InstantInput | null;
  realizedR: DecimalInput | null;
}

export interface RuleBreaks {
  breaks: RuleBreakKind[];
  /** Effective rules not checked as followed, in effective-rule order. */
  uncheckedRules: Pick<EffectiveRule, "setupRuleId" | "variantRuleChangeId">[];
}

/**
 * Whether a trade breaks its setup's rules (PLAN.md §5). A trade with no setup breaks nothing.
 * Daily limits look at the same setup's trades (any variant) in the same account opened on the
 * same trading day in `timeZone`.
 */
export function ruleBreaks(input: {
  timeZone: string;
  setup: Limits | null;
  variant: Limits | null;
  rules: EffectiveRule[];
  trade: {
    id: string;
    accountId: string;
    setupId: string | null;
    openedAt: InstantInput;
    riskAmount: DecimalInput;
    equityAtOpen: DecimalInput;
    ruleChecks: readonly RuleCheck[];
  };
  otherTrades: readonly DayTrade[];
}): RuleBreaks {
  const { trade } = input;
  if (input.setup == null || trade.setupId == null) return { breaks: [], uncheckedRules: [] };
  const limits = effectiveLimits(input.setup, input.variant);
  const found = new Set<RuleBreakKind>();

  // Rules: every effective rule needs a check marked followed, pointing at that same rule.
  const followed = new Set(
    trade.ruleChecks.filter((c) => c.followed).map((c) => (c.setupRuleId ? `rule:${c.setupRuleId}` : `change:${c.variantRuleChangeId}`)),
  );
  const uncheckedRules = input.rules
    .filter((r) => !followed.has(r.setupRuleId ? `rule:${r.setupRuleId}` : `change:${r.variantRuleChangeId}`))
    .map(({ setupRuleId, variantRuleChangeId }) => ({ setupRuleId, variantRuleChangeId }));
  if (uncheckedRules.length > 0) found.add("unchecked_rule");

  // Risk, compared as money.
  if (limits.riskMode != null && limits.riskValue != null) {
    const limit =
      limits.riskMode === "pct" ? roundMoney(dec(trade.equityAtOpen).times(limits.riskValue).div(HUNDRED)) : dec(limits.riskValue);
    if (dec(trade.riskAmount).gt(limit)) found.add("risk_above_limit");
  }

  const openedAt = toInstant(trade.openedAt);
  const day = tradingDay(openedAt, input.timeZone);
  const sameDay = input.otherTrades.filter(
    (t) =>
      t.id !== trade.id &&
      t.accountId === trade.accountId &&
      t.setupId === trade.setupId &&
      tradingDay(t.openedAt, input.timeZone) === day,
  );
  const closedBy = (t: DayTrade): t is DayTrade & { closedAt: InstantInput; realizedR: DecimalInput } =>
    t.closedAt != null && t.realizedR != null && Temporal.Instant.compare(toInstant(t.closedAt), openedAt) <= 0;

  // Daily loss stop: the running R total, in closing order, reached −limit before this trade opened.
  if (limits.dailyLossStopR != null) {
    const stop = dec(limits.dailyLossStopR).negated();
    const closed = sameDay.filter(closedBy).sort((x, y) => Temporal.Instant.compare(toInstant(x.closedAt), toInstant(y.closedAt)));
    let running: Decimal = ZERO;
    for (const t of closed) {
      running = running.plus(t.realizedR);
      if (running.lte(stop)) {
        found.add("after_daily_loss_stop");
        break;
      }
    }
  }

  // Max trades per day, counted by opened time (ties by id).
  if (limits.maxTradesPerDay != null) {
    const before = sameDay.filter((t) => {
      const order = Temporal.Instant.compare(toInstant(t.openedAt), openedAt);
      return order < 0 || (order === 0 && t.id < trade.id);
    }).length;
    if (before + 1 > limits.maxTradesPerDay) found.add("over_max_trades_per_day");
  }

  // Cool-off after a loss; breakeven (0R) is not a loss.
  if (limits.cooloffMinutes != null) {
    const minutes = limits.cooloffMinutes;
    const inCooloff = sameDay.filter(closedBy).some((t) => {
      if (!dec(t.realizedR).lt(ZERO)) return false;
      const ends = toInstant(t.closedAt).add({ minutes });
      return Temporal.Instant.compare(openedAt, ends) < 0;
    });
    if (inCooloff) found.add("in_cooloff");
  }

  return { breaks: RULE_BREAK_KINDS.filter((k) => found.has(k)), uncheckedRules };
}
