import { BadRequestException, Body, Controller, Delete, Get, Headers, Inject, NotFoundException, Param, Patch, Post, Query, Res } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiCreatedResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiPropertyOptional,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { IsBoolean, IsOptional } from "class-validator";
import { and, asc, count, eq, inArray, max, sql } from "drizzle-orm";
import type { FastifyReply } from "fastify";
import { dec } from "../calc/index.js";
import { ApiETag, ApiIfMatch, ifMatchVersion, versionConflict } from "../common/concurrency.js";
import { afterKey, DEFAULT_PAGE_SIZE, decodeCursor, PageOf, PageQuery, pageOf } from "../common/pagination.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { ToBoolean, UUID } from "../common/validation.js";
import { DATABASE, type Database, type Tx } from "../db/client.js";
import { instruments, setupRules, setups, setupVariants, trades, variantRuleChanges } from "../db/schema/index.js";
import { RuleBreaksService } from "../trades/rule-breaks.service.js";
import {
  CreateRuleDto,
  CreateSetupDto,
  DeleteOutcomeDto,
  ReorderRulesDto,
  RuleDto,
  SetupDto,
  UpdateRuleDto,
  UpdateSetupDto,
} from "./playbook.dto.js";
import { PlaybookService } from "./playbook.service.js";

type SetupRow = typeof setups.$inferSelect;
const SetupPage = PageOf(SetupDto);

export class SetupListQuery extends PageQuery {
  @ApiPropertyOptional({ description: "Include archived setups" }) @IsOptional() @ToBoolean() @IsBoolean() includeArchived?: boolean;
}

const setupNotFound = () => new NotFoundException({ code: "setup_not_found", detail: "No such setup" });
const ruleNotFound = () => new NotFoundException({ code: "rule_not_found", detail: "No such rule" });
const LIMIT_FIELDS = ["riskMode", "riskValue", "dailyLossStopR", "maxTradesPerDay", "cooloffMinutes"] as const;

const positive = (v: string | null | undefined, field: string) => {
  if (v != null && dec(v).lte(0)) throw new BadRequestException({ code: "bad_limit", detail: `${field} must be above 0` });
};

@ApiTags("playbook")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("setups")
export class SetupsController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(PlaybookService) private readonly playbook: PlaybookService,
    @Inject(RuleBreaksService) private readonly ruleBreaks: RuleBreaksService,
  ) {}

  private async owned(userId: string, id: string, tx: Tx = this.db, lock = false): Promise<SetupRow> {
    const query = tx.select().from(setups).where(and(eq(setups.id, id), eq(setups.userId, userId)));
    const [row] = lock ? await query.for("update") : await query;
    if (!row) throw setupNotFound();
    return row;
  }

  private async checkInstruments(userId: string, ids: string[] | undefined) {
    if (!ids?.length) return;
    const unique = [...new Set(ids)];
    const rows = await this.db
      .select({ id: instruments.id })
      .from(instruments)
      .where(and(inArray(instruments.id, unique), sql`(${instruments.userId} is null or ${instruments.userId} = ${userId})`));
    if (rows.length !== unique.length) throw new BadRequestException({ code: "unknown_instrument", detail: "No such instrument" });
  }

  /** Setups with their rules, variants (effective rules, limits, results) and results; oldest first. */
  @Get()
  @ApiOkResponse({ type: SetupPage })
  async list(@Session() session: UserSession, @Query() query: SetupListQuery) {
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const cursor = decodeCursor(query.cursor, ["uuid"]);
    const rows = await this.db
      .select()
      .from(setups)
      .where(
        and(
          eq(setups.userId, session.user.id),
          query.includeArchived ? undefined : eq(setups.archived, false),
          cursor ? afterKey([sql`${setups.id}`], [sql`${cursor[0]}::uuid`], "asc") : undefined,
        ),
      )
      .orderBy(asc(setups.id))
      .limit(limit + 1);
    const page = pageOf(rows, limit, (r) => [r.id], (r) => r);
    return { items: await this.playbook.load(page.items), nextCursor: page.nextCursor };
  }

  @Get(":id")
  @ApiOkResponse({ type: SetupDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async get(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<SetupDto> {
    return this.playbook.loadOne(await this.owned(session.user.id, id));
  }

  /** Creates the setup with its Base rules and its main variant, "A · Base". */
  @Post()
  @ApiCreatedResponse({ type: SetupDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  async create(@Session() session: UserSession, @Body() body: CreateSetupDto): Promise<SetupDto> {
    const userId = session.user.id;
    positive(body.riskValue, "riskValue");
    positive(body.dailyLossStopR, "dailyLossStopR");
    await this.checkInstruments(userId, body.instrumentIds);
    const setup = await userTransaction(this.db, userId, async (tx) => {
      const [row] = await tx
        .insert(setups)
        .values({
          userId,
          name: body.name,
          description: body.description ?? null,
          sessions: body.sessions ?? [],
          instrumentIds: [...new Set(body.instrumentIds ?? [])],
          riskMode: body.riskMode,
          riskValue: body.riskValue,
          dailyLossStopR: body.dailyLossStopR ?? null,
          maxTradesPerDay: body.maxTradesPerDay ?? null,
          cooloffMinutes: body.cooloffMinutes ?? null,
        })
        .returning();
      if (body.rules?.length) {
        await tx.insert(setupRules).values(body.rules.map((r, i) => ({ userId, setupId: row!.id, kind: r.kind, text: r.text, position: i + 1 })));
      }
      await tx.insert(setupVariants).values({ userId, setupId: row!.id, key: "A", name: "Base", status: "main" });
      return row!;
    });
    return this.playbook.loadOne(setup);
  }

  /** Edits the setup and its limits; new limits re-judge its trades' rule breaks. */
  @Patch(":id")
  @ApiETag()
  @ApiOkResponse({ type: SetupDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(SetupDto)
  async update(
    @Session() session: UserSession,
    @Param("id", UUID) id: string,
    @Body() body: UpdateSetupDto,
    @Headers("if-match") ifMatchHeader: string | undefined,
    @Res({ passthrough: true }) reply: FastifyReply,
  ): Promise<SetupDto> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    positive(body.riskValue, "riskValue");
    positive(body.dailyLossStopR, "dailyLossStopR");
    await this.checkInstruments(userId, body.instrumentIds);
    const row = await userTransaction(this.db, userId, async (tx) => {
      const current = await this.owned(userId, id, tx, true);
      if (ifMatch != null && ifMatch !== current.version) throw versionConflict(await this.playbook.loadOne(current, tx));
      const [updated] = await tx
        .update(setups)
        .set({
          ...(body.name !== undefined ? { name: body.name } : {}),
          ...(body.description !== undefined ? { description: body.description } : {}),
          ...(body.sessions !== undefined ? { sessions: body.sessions } : {}),
          ...(body.instrumentIds !== undefined ? { instrumentIds: [...new Set(body.instrumentIds)] } : {}),
          ...(body.archived !== undefined ? { archived: body.archived } : {}),
          ...(body.riskMode !== undefined ? { riskMode: body.riskMode } : {}),
          ...(body.riskValue !== undefined ? { riskValue: body.riskValue } : {}),
          ...(body.dailyLossStopR !== undefined ? { dailyLossStopR: body.dailyLossStopR } : {}),
          ...(body.maxTradesPerDay !== undefined ? { maxTradesPerDay: body.maxTradesPerDay } : {}),
          ...(body.cooloffMinutes !== undefined ? { cooloffMinutes: body.cooloffMinutes } : {}),
          version: sql`${setups.version} + 1`,
        })
        .where(eq(setups.id, id))
        .returning();
      if (LIMIT_FIELDS.some((f) => body[f] !== undefined)) await this.ruleBreaks.recompute(userId, { setupIds: [id] }, tx);
      return updated!;
    });
    void reply.header("etag", `"${row.version}"`);
    return this.playbook.loadOne(row);
  }

  /** Deletes the setup, or archives it when trades refer to it. */
  @Delete(":id")
  @ApiOkResponse({ type: DeleteOutcomeDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(SetupDto)
  async delete(@Session() session: UserSession, @Param("id", UUID) id: string, @Headers("if-match") ifMatchHeader: string | undefined): Promise<DeleteOutcomeDto> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    return userTransaction(this.db, userId, async (tx) => {
      const current = await this.owned(userId, id, tx, true);
      if (ifMatch != null && ifMatch !== current.version) throw versionConflict(await this.playbook.loadOne(current, tx));
      const [{ n }] = (await tx.select({ n: count() }).from(trades).where(eq(trades.setupId, id))) as [{ n: number }];
      if (n > 0) {
        await tx.update(setups).set({ archived: true, version: sql`${setups.version} + 1` }).where(eq(setups.id, id));
        return { outcome: "archived" as const };
      }
      await tx.delete(setups).where(eq(setups.id, id));
      return { outcome: "deleted" as const };
    });
  }

  // ── Base rules ──

  @Get(":id/rules")
  @ApiOkResponse({ type: [RuleDto], description: "By position" })
  @ApiNotFoundResponse({ type: ProblemDto })
  async rules(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<RuleDto[]> {
    return (await this.get(session, id)).rules;
  }

  /** Adds a Base rule, last or at `position` (the rest move down). */
  @Post(":id/rules")
  @ApiCreatedResponse({ type: RuleDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async addRule(@Session() session: UserSession, @Param("id", UUID) id: string, @Body() body: CreateRuleDto): Promise<RuleDto> {
    const userId = session.user.id;
    return userTransaction(this.db, userId, async (tx) => {
      await this.owned(userId, id, tx, true);
      const [last] = await tx
        .select({ max: max(setupRules.position) })
        .from(setupRules)
        .where(and(eq(setupRules.setupId, id), eq(setupRules.archived, false)));
      const end = (last?.max ?? 0) + 1;
      const position = body.position == null ? end : Math.min(body.position, end);
      if (position < end) {
        await tx
          .update(setupRules)
          .set({ position: sql`${setupRules.position} + 1` })
          .where(and(eq(setupRules.setupId, id), eq(setupRules.archived, false), sql`${setupRules.position} >= ${position}`));
      }
      const [rule] = await tx.insert(setupRules).values({ userId, setupId: id, kind: body.kind, text: body.text, position }).returning();
      const r = rule!;
      return { id: r.id, kind: r.kind, text: r.text, position: r.position, version: r.version };
    });
  }

  /** Rewords a Base rule. Trades already logged keep the wording they were checked against. */
  @Patch(":id/rules/:ruleId")
  @ApiOkResponse({ type: RuleDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(RuleDto)
  async updateRule(
    @Session() session: UserSession,
    @Param("id", UUID) id: string,
    @Param("ruleId", UUID) ruleId: string,
    @Body() body: UpdateRuleDto,
    @Headers("if-match") ifMatchHeader: string | undefined,
  ): Promise<RuleDto> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    return userTransaction(this.db, userId, async (tx) => {
      const [rule] = await tx
        .select()
        .from(setupRules)
        .where(and(eq(setupRules.id, ruleId), eq(setupRules.setupId, id), eq(setupRules.userId, userId), eq(setupRules.archived, false)))
        .for("update");
      if (!rule) throw ruleNotFound();
      const dto = (r: typeof rule) => ({ id: r.id, kind: r.kind, text: r.text, position: r.position, version: r.version });
      if (ifMatch != null && ifMatch !== rule.version) throw versionConflict(dto(rule));
      const [updated] = await tx
        .update(setupRules)
        .set({
          ...(body.kind !== undefined ? { kind: body.kind } : {}),
          ...(body.text !== undefined ? { text: body.text } : {}),
          version: sql`${setupRules.version} + 1`,
        })
        .where(eq(setupRules.id, ruleId))
        .returning();
      return dto(updated!);
    });
  }

  /** Deletes a Base rule, or archives it when trades were checked against it (or a variant's change to it). */
  @Delete(":id/rules/:ruleId")
  @ApiOkResponse({ type: DeleteOutcomeDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async deleteRule(@Session() session: UserSession, @Param("id", UUID) id: string, @Param("ruleId", UUID) ruleId: string): Promise<DeleteOutcomeDto> {
    const userId = session.user.id;
    return userTransaction(this.db, userId, async (tx) => {
      await this.owned(userId, id, tx, true);
      const [rule] = await tx
        .select()
        .from(setupRules)
        .where(and(eq(setupRules.id, ruleId), eq(setupRules.setupId, id), eq(setupRules.archived, false)));
      if (!rule) throw ruleNotFound();
      const changes = await tx.select({ id: variantRuleChanges.id }).from(variantRuleChanges).where(eq(variantRuleChanges.setupRuleId, ruleId));
      const used = await this.playbook.checked(tx, { setupRuleIds: [ruleId], changeIds: changes.map((c) => c.id) });
      let outcome: "deleted" | "archived";
      if (used.size > 0) {
        await tx.update(setupRules).set({ archived: true, version: sql`${setupRules.version} + 1` }).where(eq(setupRules.id, ruleId));
        // Its live changes go with it: archived if checked, else deleted.
        for (const c of changes) {
          if (used.has(c.id)) await tx.update(variantRuleChanges).set({ archived: true }).where(eq(variantRuleChanges.id, c.id));
          else await tx.delete(variantRuleChanges).where(eq(variantRuleChanges.id, c.id));
        }
        outcome = "archived";
      } else {
        await tx.delete(setupRules).where(eq(setupRules.id, ruleId));
        outcome = "deleted";
      }
      await tx
        .update(setupRules)
        .set({ position: sql`${setupRules.position} - 1` })
        .where(and(eq(setupRules.setupId, id), eq(setupRules.archived, false), sql`${setupRules.position} > ${rule.position}`));
      return { outcome };
    });
  }

  /** Puts the Base rules in this order (positions 1, 2, 3…). */
  @Post(":id/rules/reorder")
  @ApiOkResponse({ type: [RuleDto] })
  @ApiBadRequestResponse({ type: ProblemDto, description: "rule_ids_mismatch: the list isn't exactly the setup's rules" })
  @ApiNotFoundResponse({ type: ProblemDto })
  async reorderRules(@Session() session: UserSession, @Param("id", UUID) id: string, @Body() body: ReorderRulesDto): Promise<RuleDto[]> {
    const userId = session.user.id;
    await userTransaction(this.db, userId, async (tx) => {
      await this.owned(userId, id, tx, true);
      const live = await tx
        .select({ id: setupRules.id })
        .from(setupRules)
        .where(and(eq(setupRules.setupId, id), eq(setupRules.archived, false)));
      const liveIds = new Set(live.map((r) => r.id));
      if (body.ruleIds.length !== liveIds.size || new Set(body.ruleIds).size !== liveIds.size || body.ruleIds.some((r) => !liveIds.has(r))) {
        throw new BadRequestException({ code: "rule_ids_mismatch", detail: "List every rule of the setup once" });
      }
      for (const [i, ruleId] of body.ruleIds.entries()) {
        await tx
          .update(setupRules)
          .set({ position: i + 1, version: sql`${setupRules.version} + 1` })
          .where(and(eq(setupRules.id, ruleId), sql`${setupRules.position} <> ${i + 1}`));
      }
    });
    return this.rules(session, id);
  }
}
