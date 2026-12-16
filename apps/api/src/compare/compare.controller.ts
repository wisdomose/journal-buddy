import { Decimal } from "decimal.js";
import { BadRequestException, Body, Controller, Delete, Get, HttpCode, Inject, NotFoundException, Param, Post, Query } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiCreatedResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiProperty,
  ApiPropertyOptional,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { Type } from "class-transformer";
import { ArrayMaxSize, ArrayMinSize, IsArray, IsOptional, IsString, IsUUID, MaxLength, MinLength, ValidateNested } from "class-validator";
import { and, desc, eq, inArray, sql } from "drizzle-orm";
import { dec, type EffectiveRule, percent, RULE_KINDS, SESSIONS, type Session as TradingSession, summarize, worstDip } from "../calc/index.js";
import { afterKey, DEFAULT_PAGE_SIZE, decodeCursor, PageOf, PageQuery, pageOf } from "../common/pagination.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { IsPlainDate, UUID } from "../common/validation.js";
import { DATABASE, type Database } from "../db/client.js";
import { comparisons, setups, setupVariants, variantRuleChanges } from "../db/schema/index.js";
import { effectiveRulesByVariant } from "../playbook/effective-rules.js";
import { AmountsDto, amountsOf, closedResults, JournalData, type JournalTrade, UnitsDto } from "../analytics/journal-data.js";
import { inClosingOrder, unitsOf } from "../analytics/analytics.service.js";
import { compareFindings } from "./findings.js";

const ITEM_RE = /^(setup|variant):([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;

export class CompareQuery {
  @ApiProperty({ example: "variant:0193…,variant:0193…,setup:0193…", description: "2 to 4 of setup:<id> (all its variants) or variant:<id>, comma-separated" })
  @IsString()
  @MaxLength(400)
  items!: string;
  @ApiPropertyOptional({ format: "date", description: "First trading day, inclusive" }) @IsOptional() @IsPlainDate() from?: string;
  @ApiPropertyOptional({ format: "date", description: "Last trading day, inclusive" }) @IsOptional() @IsPlainDate() to?: string;
}

export class CompareItemDto {
  @ApiProperty({ example: "variant:0193…", description: "As asked for" }) ref!: string;
  @ApiProperty({ format: "uuid" }) setupId!: string;
  @ApiProperty({ format: "uuid", nullable: true, type: String, description: "null: every variant of the setup" }) variantId!: string | null;
  @ApiProperty({ example: "Tight stop", description: "The variant's name, or the setup's for a whole setup" }) name!: string;
  @ApiProperty({ example: "London breakout" }) setupName!: string;
  @ApiProperty({ type: String, nullable: true, example: "B" }) variantKey!: string | null;
  @ApiProperty({ enum: ["main", "testing", "retired"], nullable: true }) variantStatus!: "main" | "testing" | "retired" | null;
  @ApiProperty({ type: Number, nullable: true, description: "A variant's sample-size goal" }) decideAfterTrades!: number | null;
  @ApiProperty({ description: "Closed trades" }) trades!: number;
  @ApiProperty() wins!: number;
  @ApiProperty({ type: String, nullable: true }) winRate!: string | null;
  @ApiProperty({ type: String, nullable: true }) avgR!: string | null;
  @ApiProperty({ example: "10.50" }) netR!: string;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
  @ApiProperty({ type: String, nullable: true, description: "In R; null when no trade lost R (then, with winning R, it is the best)" }) profitFactor!: string | null;
  @ApiProperty({ example: "-2.00", description: "Worst dip of the running R (max drawdown), 0 or negative" }) worstDipR!: string;
  @ApiProperty({ type: String, nullable: true, description: "Closed trades breaking no rule ÷ closed × 100" }) rulesFollowedPct!: string | null;
  @ApiProperty({ enum: SESSIONS, nullable: true, description: "The session with the highest net R" }) bestSession!: TradingSession | null;
  @ApiProperty({ type: [String], example: ["1.00", "0.00", "2.10"], description: "Running R after trade 1, 2, 3… in closing order (trades with R)" }) series!: string[];
}

export class BestDto {
  @ApiProperty({ type: [String], description: "refs of the best item(s) for each metric; ties list all" }) winRate!: string[];
  @ApiProperty({ type: [String] }) avgR!: string[];
  @ApiProperty({ type: [String] }) netR!: string[];
  @ApiProperty({ type: [String] }) profitFactor!: string[];
  @ApiProperty({ type: [String], description: "The smallest dip" }) worstDipR!: string[];
  @ApiProperty({ type: [String] }) rulesFollowedPct!: string[];
}

export class RuleDiffDto {
  @ApiProperty({ type: Number, nullable: true, description: "The rule's number (1-based) in the first variant's checklist; null: it doesn't have it" }) numberA!: number | null;
  @ApiProperty({ type: Number, nullable: true }) numberB!: number | null;
  @ApiProperty({ enum: RULE_KINDS }) kind!: (typeof RULE_KINDS)[number];
  @ApiProperty({ type: String, nullable: true }) textA!: string | null;
  @ApiProperty({ type: String, nullable: true }) textB!: string | null;
}

export class RuleDifferencesDto {
  @ApiProperty() a!: string;
  @ApiProperty() b!: string;
  @ApiProperty({ format: "uuid" }) setupId!: string;
  @ApiProperty({ description: "Rules in A's checklist" }) rulesA!: number;
  @ApiProperty() rulesB!: number;
  @ApiProperty({ type: [Number], description: "A's numbers of the rules B has word for word" }) same!: number[];
  @ApiProperty({ type: [RuleDiffDto] }) differences!: RuleDiffDto[];
}

export const FINDING_KINDS = ["higher_avg_r", "smaller_dip", "higher_win_rate", "more_rules_followed", "small_sample", "no_trades"] as const;

export class FindingDto {
  @ApiProperty({ enum: FINDING_KINDS }) kind!: (typeof FINDING_KINDS)[number];
  @ApiProperty({ description: "The item it is about (ref)" }) item!: string;
  @ApiProperty({ type: String, nullable: true, description: "The item it is measured against" }) other!: string | null;
  @ApiProperty({ type: String, nullable: true, example: "1.10" }) value!: string | null;
  @ApiProperty({ type: String, nullable: true, example: "0.70" }) otherValue!: string | null;
  @ApiProperty({ example: "Higher average R: Tight stop, +1.1R vs +0.7R" }) text!: string;
}

export class CompareDto {
  @ApiProperty({ type: UnitsDto }) units!: UnitsDto;
  @ApiProperty({ type: [CompareItemDto], description: "In the order asked for" }) items!: CompareItemDto[];
  @ApiProperty({ type: BestDto }) best!: BestDto;
  @ApiProperty({ type: [RuleDifferencesDto], description: "For each two variants of one setup" }) ruleDifferences!: RuleDifferencesDto[];
  @ApiProperty({ type: [FindingDto], description: "From fixed rules, not a model" }) findings!: FindingDto[];
}

// ── Saved comparisons ──

export class ComparisonItemInput {
  @ApiProperty({ format: "uuid" }) @IsUUID() setupId!: string;
  @ApiPropertyOptional({ format: "uuid", nullable: true, type: String, description: "null: all variants" }) @IsOptional() @IsUUID() variantId?: string | null;
}

export class CreateComparisonDto {
  @ApiProperty() @IsString() @MinLength(1) @MaxLength(80) name!: string;
  @ApiProperty({ type: [ComparisonItemInput] })
  @IsArray()
  @ArrayMinSize(2)
  @ArrayMaxSize(4)
  @ValidateNested({ each: true })
  @Type(() => ComparisonItemInput)
  items!: ComparisonItemInput[];
  @ApiPropertyOptional({ format: "date", nullable: true, type: String }) @IsOptional() @IsPlainDate() from?: string | null;
  @ApiPropertyOptional({ format: "date", nullable: true, type: String }) @IsOptional() @IsPlainDate() to?: string | null;
}

export class ComparisonItemDto {
  @ApiProperty({ format: "uuid" }) setupId!: string;
  @ApiProperty({ format: "uuid", nullable: true, type: String }) variantId!: string | null;
  @ApiProperty({ example: "variant:0193…", description: "Ready for GET /compare?items=" }) ref!: string;
}

export class ComparisonDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty() name!: string;
  @ApiProperty({ type: [ComparisonItemDto] }) items!: ComparisonItemDto[];
  @ApiProperty({ format: "date", nullable: true, type: String }) from!: string | null;
  @ApiProperty({ format: "date", nullable: true, type: String }) to!: string | null;
  @ApiProperty({ format: "date-time" }) createdAt!: string;
  @ApiProperty() version!: number;
}

const ComparisonPage = PageOf(ComparisonDto);
const bad = (code: string, detail: string) => new BadRequestException({ code, detail });

type ComparisonRow = typeof comparisons.$inferSelect;
const comparisonDto = (row: ComparisonRow): ComparisonDto => ({
  id: row.id,
  name: row.name,
  items: row.items.map((i) => ({
    setupId: i.setup_id,
    variantId: i.variant_id,
    ref: i.variant_id ? `variant:${i.variant_id}` : `setup:${i.setup_id}`,
  })),
  from: row.periodFrom,
  to: row.periodTo,
  createdAt: row.createdAt.toISOString(),
  version: row.version,
});

/** Where each effective rule sits: the Base rule it is or replaces, or (added) its kind and wording. */
function slotOf(rule: EffectiveRule, replaces: Map<string, string | null>): string {
  if (rule.setupRuleId) return `base:${rule.setupRuleId}`;
  const base = replaces.get(rule.variantRuleChangeId!);
  return base ? `base:${base}` : `add:${rule.kind}:${rule.text}`;
}

/** Side by side results of 2–4 setups or variants (PLAN.md §1, §7), and saved Compare views. */
@ApiTags("compare")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller()
export class CompareController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(JournalData) private readonly data: JournalData,
  ) {}

  @Get("compare")
  @ApiOkResponse({ type: CompareDto })
  @ApiBadRequestResponse({ type: ProblemDto, description: "bad_items: not 2–4 distinct setup:<id> or variant:<id>" })
  @ApiNotFoundResponse({ type: ProblemDto, description: "A setup or variant that isn't the user's" })
  async compare(@Session() session: UserSession, @Query() q: CompareQuery): Promise<CompareDto> {
    const userId = session.user.id;
    const refs = q.items.split(",").map((s) => s.trim()).filter(Boolean);
    const parsed = refs.map((ref) => ITEM_RE.exec(ref));
    if (refs.length < 2 || refs.length > 4 || parsed.some((m) => !m) || new Set(refs.map((r) => r.toLowerCase())).size !== refs.length) {
      throw bad("bad_items", "Pick 2 to 4 different setups or variants");
    }
    const asked = parsed.map((m) => ({ type: m![1]!.toLowerCase() as "setup" | "variant", id: m![2]!.toLowerCase() }));

    const variantIds = asked.filter((a) => a.type === "variant").map((a) => a.id);
    const variants = variantIds.length
      ? await this.db.select().from(setupVariants).where(and(inArray(setupVariants.id, variantIds), eq(setupVariants.userId, userId)))
      : [];
    const setupIds = [...new Set([...asked.filter((a) => a.type === "setup").map((a) => a.id), ...variants.map((v) => v.setupId)])];
    const setupRows = setupIds.length ? await this.db.select().from(setups).where(and(inArray(setups.id, setupIds), eq(setups.userId, userId))) : [];
    for (const a of asked) {
      const found = a.type === "variant" ? variants.some((v) => v.id === a.id) : setupRows.some((s) => s.id === a.id);
      if (!found) throw new NotFoundException({ code: a.type === "variant" ? "variant_not_found" : "setup_not_found", detail: `No such ${a.type}` });
    }

    const settings = await this.data.userSettings(userId);
    const where = await this.data.where(userId, { setupId: setupIds, from: q.from, to: q.to }, settings.timezone);
    const all = await this.data.trades(where, settings);

    const items: CompareItemDto[] = asked.map((a, i) => {
      const variant = a.type === "variant" ? variants.find((v) => v.id === a.id)! : null;
      const setup = setupRows.find((s) => s.id === (variant?.setupId ?? a.id))!;
      const own = all.filter((t) => (variant ? t.variantId === variant.id : t.setupId === setup.id));
      return itemOf(refs[i]!, setup, variant, own);
    });

    // Rule differences for every two variants of one setup.
    const variantItems = items.filter((i) => i.variantId != null);
    const ruleDifferences: RuleDifferencesDto[] = [];
    if (variantItems.length >= 2) {
      const effective = await effectiveRulesByVariant(this.db, variants);
      const changeIds = [...effective.values()].flat().flatMap((r) => (r.variantRuleChangeId ? [r.variantRuleChangeId] : []));
      const replaces = new Map(
        changeIds.length
          ? (await this.db.select({ id: variantRuleChanges.id, setupRuleId: variantRuleChanges.setupRuleId }).from(variantRuleChanges).where(inArray(variantRuleChanges.id, changeIds))).map((c) => [c.id, c.setupRuleId])
          : [],
      );
      for (let x = 0; x < variantItems.length; x++) {
        for (let y = x + 1; y < variantItems.length; y++) {
          const a = variantItems[x]!;
          const b = variantItems[y]!;
          if (a.setupId !== b.setupId) continue;
          ruleDifferences.push(ruleDiff(a.ref, b.ref, a.setupId, effective.get(a.variantId!) ?? [], effective.get(b.variantId!) ?? [], replaces));
        }
      }
    }

    return { units: unitsOf(settings), items, best: bestOf(items), ruleDifferences, findings: compareFindings(items) };
  }

  @Get("comparisons")
  @ApiOkResponse({ type: ComparisonPage })
  async list(@Session() session: UserSession, @Query() query: PageQuery) {
    const userId = session.user.id;
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const cursor = decodeCursor(query.cursor, ["timestamp", "uuid"]);
    const rows = await this.db
      .select()
      .from(comparisons)
      .where(
        and(
          eq(comparisons.userId, userId),
          cursor ? afterKey([sql`${comparisons.createdAt}`, sql`${comparisons.id}`], [sql`${cursor[0]}::timestamptz`, sql`${cursor[1]}::uuid`], "desc") : undefined,
        ),
      )
      .orderBy(desc(comparisons.createdAt), desc(comparisons.id))
      .limit(limit + 1);
    return pageOf(rows, limit, (r) => [r.createdAt.toISOString(), r.id], (page) => page.map(comparisonDto));
  }

  @Post("comparisons")
  @ApiCreatedResponse({ type: ComparisonDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  async create(@Session() session: UserSession, @Body() body: CreateComparisonDto): Promise<ComparisonDto> {
    const userId = session.user.id;
    if (body.from && body.to && body.from > body.to) throw bad("bad_period", "From is after to");
    const keys = body.items.map((i) => i.variantId ?? `setup:${i.setupId}`);
    if (new Set(keys).size !== keys.length) throw bad("bad_items", "Items repeat");
    const row = await userTransaction(this.db, userId, async (tx) => {
      const setupIds = [...new Set(body.items.map((i) => i.setupId))];
      const own = await tx.select({ id: setups.id }).from(setups).where(and(eq(setups.userId, userId), inArray(setups.id, setupIds)));
      if (own.length !== setupIds.length) throw bad("unknown_setup", "No such setup");
      const variantIds = body.items.flatMap((i) => (i.variantId ? [i.variantId] : []));
      if (variantIds.length) {
        const found = await tx.select({ id: setupVariants.id, setupId: setupVariants.setupId }).from(setupVariants).where(inArray(setupVariants.id, variantIds));
        for (const i of body.items) {
          if (i.variantId && found.find((v) => v.id === i.variantId)?.setupId !== i.setupId) throw bad("unknown_variant", "No such variant of this setup");
        }
      }
      const [row] = await tx
        .insert(comparisons)
        .values({
          userId,
          name: body.name,
          items: body.items.map((i) => ({ setup_id: i.setupId, variant_id: i.variantId ?? null })),
          periodFrom: body.from ?? null,
          periodTo: body.to ?? null,
        })
        .returning();
      return row!;
    });
    return comparisonDto(row);
  }

  @Delete("comparisons/:id")
  @HttpCode(204)
  @ApiNoContentResponse({ description: "Deleted" })
  @ApiNotFoundResponse({ type: ProblemDto })
  async delete(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<void> {
    const userId = session.user.id;
    const [row] = await userTransaction(this.db, userId, (tx) => tx.delete(comparisons).where(and(eq(comparisons.id, id), eq(comparisons.userId, userId))).returning());
    if (!row) throw new NotFoundException({ code: "comparison_not_found", detail: "No such comparison" });
  }
}

function itemOf(
  ref: string,
  setup: typeof setups.$inferSelect,
  variant: typeof setupVariants.$inferSelect | null,
  own: JournalTrade[],
): CompareItemDto {
  const closed = inClosingOrder(own);
  const s = summarize(closedResults(closed));
  const rs = closed.flatMap((t) => (t.realizedR == null ? [] : [t.realizedR]));
  let running = dec("0");
  const series = rs.map((r) => (running = running.plus(r)).toFixed(2));
  const bySession = new Map<TradingSession, ReturnType<typeof dec>>();
  for (const t of closed) {
    if (!t.session || t.realizedR == null) continue;
    bySession.set(t.session, (bySession.get(t.session) ?? dec("0")).plus(t.realizedR));
  }
  let bestSession: TradingSession | null = null;
  for (const session of SESSIONS) {
    const v = bySession.get(session);
    if (v != null && (bestSession == null || v.gt(bySession.get(bestSession)!))) bestSession = session;
  }
  return {
    ref,
    setupId: setup.id,
    variantId: variant?.id ?? null,
    name: variant?.name ?? setup.name,
    setupName: setup.name,
    variantKey: variant?.key ?? null,
    variantStatus: variant?.status ?? null,
    decideAfterTrades: variant?.decideAfterTrades ?? null,
    trades: s.trades,
    wins: s.wins,
    winRate: s.winRate?.toFixed(1) ?? null,
    avgR: s.avgR?.toFixed(2) ?? null,
    netR: s.netR.toFixed(2),
    net: amountsOf(closed),
    profitFactor: s.profitFactor?.toFixed(2) ?? null,
    worstDipR: worstDip(rs).toFixed(2),
    rulesFollowedPct: percent(closed.filter((t) => t.ruleBreaks.length === 0).length, closed.length)?.toFixed(1) ?? null,
    bestSession,
    series,
  };
}

/**
 * For each metric, the item(s) with the best value among those with trades. A profit factor is null
 * when nothing lost; with winning R that is infinitely good, so such an item beats every number.
 */
export function bestOf(items: CompareItemDto[]): BestDto {
  const pick = (value: (i: CompareItemDto) => Decimal | null) => {
    const scored = items.flatMap((i) => {
      const v = i.trades > 0 ? value(i) : null;
      return v == null ? [] : [{ ref: i.ref, v }];
    });
    if (scored.length < 2) return [];
    const top = scored.reduce((m, i) => (i.v.gt(m) ? i.v : m), scored[0]!.v);
    return scored.filter((i) => i.v.eq(top)).map((i) => i.ref);
  };
  const of = (v: string | null) => (v == null ? null : dec(v));
  return {
    winRate: pick((i) => of(i.winRate)),
    avgR: pick((i) => of(i.avgR)),
    netR: pick((i) => of(i.netR)),
    profitFactor: pick((i) => (i.profitFactor != null ? dec(i.profitFactor) : dec(i.netR).gt(0) ? new Decimal(Infinity) : null)),
    worstDipR: pick((i) => of(i.worstDipR)),
    rulesFollowedPct: pick((i) => of(i.rulesFollowedPct)),
  };
}

/** Two variants' checklists, rule by rule: matched by the Base rule each is (or replaces); added rules by wording. */
function ruleDiff(a: string, b: string, setupId: string, rulesA: EffectiveRule[], rulesB: EffectiveRule[], replaces: Map<string, string | null>): RuleDifferencesDto {
  const slotsB = new Map(rulesB.map((r, i) => [slotOf(r, replaces), { rule: r, number: i + 1 }]));
  const seen = new Set<string>();
  const same: number[] = [];
  const differences: RuleDiffDto[] = [];
  rulesA.forEach((r, i) => {
    const slot = slotOf(r, replaces);
    seen.add(slot);
    const other = slotsB.get(slot);
    if (other && other.rule.text === r.text && other.rule.kind === r.kind) {
      same.push(i + 1);
      return;
    }
    differences.push({ numberA: i + 1, numberB: other?.number ?? null, kind: r.kind, textA: r.text, textB: other?.rule.text ?? null });
  });
  rulesB.forEach((r, i) => {
    if (seen.has(slotOf(r, replaces))) return;
    differences.push({ numberA: null, numberB: i + 1, kind: r.kind, textA: null, textB: r.text });
  });
  return { a, b, setupId, rulesA: rulesA.length, rulesB: rulesB.length, same, differences };
}

