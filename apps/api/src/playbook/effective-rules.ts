import { and, asc, eq, inArray } from "drizzle-orm";
import { inOrder } from "../common/in-order.js";
import { type EffectiveRule, effectiveRules } from "../calc/index.js";
import { setupRules, variantRuleChanges } from "../db/schema/index.js";
import type { Tx } from "../db/client.js";

/**
 * Each variant's effective rules (PLAN.md §5): the setup's live Base rules with the variant's live
 * changes applied. Archived rules and changes no longer apply.
 */
export async function effectiveRulesByVariant(
  tx: Tx,
  variants: readonly { id: string; setupId: string }[],
): Promise<Map<string, EffectiveRule[]>> {
  if (variants.length === 0) return new Map();
  const setupIds = [...new Set(variants.map((v) => v.setupId))];
  const [base, changes] = await inOrder([
    tx
      .select({ id: setupRules.id, setupId: setupRules.setupId, kind: setupRules.kind, text: setupRules.text, position: setupRules.position })
      .from(setupRules)
      .where(and(inArray(setupRules.setupId, setupIds), eq(setupRules.archived, false)))
      .orderBy(asc(setupRules.position), asc(setupRules.id)),
    tx
      .select({
        id: variantRuleChanges.id,
        variantId: variantRuleChanges.variantId,
        setupRuleId: variantRuleChanges.setupRuleId,
        action: variantRuleChanges.action,
        kind: variantRuleChanges.kind,
        text: variantRuleChanges.text,
        position: variantRuleChanges.position,
      })
      .from(variantRuleChanges)
      .where(and(inArray(variantRuleChanges.variantId, variants.map((v) => v.id)), eq(variantRuleChanges.archived, false))),
  ]);
  return new Map(
    variants.map((v) => [
      v.id,
      effectiveRules(
        base.filter((r) => r.setupId === v.setupId),
        changes.filter((c) => c.variantId === v.id),
      ),
    ]),
  );
}

export async function effectiveRulesOf(tx: Tx, variant: { id: string; setupId: string }): Promise<EffectiveRule[]> {
  return (await effectiveRulesByVariant(tx, [variant])).get(variant.id) ?? [];
}

/** The key that ties a check to an effective rule. */
export const ruleKey = (r: { setupRuleId?: string | null; variantRuleChangeId?: string | null }) =>
  r.setupRuleId ? `rule:${r.setupRuleId}` : `change:${r.variantRuleChangeId}`;
