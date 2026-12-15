import { BadRequestException, Body, ConflictException, Controller, Delete, Get, Headers, HttpCode, Inject, NotFoundException, Param, Patch, Post, Res } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { and, count, eq, sql } from "drizzle-orm";
import type { FastifyReply } from "fastify";
import { dec } from "../calc/index.js";
import { ApiETag, ApiIfMatch, ifMatchVersion, versionConflict } from "../common/concurrency.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { UUID } from "../common/validation.js";
import { DATABASE, type Database, type Tx } from "../db/client.js";
import { setups, setupVariants, trades } from "../db/schema/index.js";
import { RuleBreaksService } from "../trades/rule-breaks.service.js";
import { CreateVariantDto, DeleteOutcomeDto, UpdateVariantDto, VariantDto } from "./playbook.dto.js";
import { nextVariantKey, PlaybookService } from "./playbook.service.js";

type VariantRow = typeof setupVariants.$inferSelect;
const LIMIT_FIELDS = ["riskMode", "riskValue", "dailyLossStopR", "maxTradesPerDay", "cooloffMinutes"] as const;
const variantNotFound = () => new NotFoundException({ code: "variant_not_found", detail: "No such variant" });

/** Risk mode and value travel together; limits must be above 0. */
function checkOverrides(v: { riskMode: string | null; riskValue: string | null; dailyLossStopR: string | null }) {
  if ((v.riskMode == null) !== (v.riskValue == null)) throw new BadRequestException({ code: "risk_incomplete", detail: "Risk needs a mode and a value" });
  for (const [field, value] of [["riskValue", v.riskValue], ["dailyLossStopR", v.dailyLossStopR]] as const) {
    if (value != null && dec(value).lte(0)) throw new BadRequestException({ code: "bad_limit", detail: `${field} must be above 0` });
  }
}

abstract class VariantsBase {
  constructor(
    protected readonly db: Database,
    protected readonly playbook: PlaybookService,
  ) {}

  protected async variantDto(variant: VariantRow, tx: Tx = this.db): Promise<VariantDto> {
    const [setup] = await tx.select().from(setups).where(eq(setups.id, variant.setupId));
    const dto = await this.playbook.loadOne(setup!, tx);
    return dto.variants.find((v) => v.id === variant.id)!;
  }
}

@ApiTags("playbook")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("setups/:setupId/variants")
export class SetupVariantsController extends VariantsBase {
  constructor(@Inject(DATABASE) db: Database, @Inject(PlaybookService) playbook: PlaybookService) {
    super(db, playbook);
  }

  private async setup(userId: string, id: string, tx: Tx = this.db) {
    const [row] = await tx.select().from(setups).where(and(eq(setups.id, id), eq(setups.userId, userId)));
    if (!row) throw new NotFoundException({ code: "setup_not_found", detail: "No such setup" });
    return row;
  }

  @Get()
  @ApiOkResponse({ type: [VariantDto], description: "By key" })
  @ApiNotFoundResponse({ type: ProblemDto })
  async list(@Session() session: UserSession, @Param("setupId", UUID) setupId: string): Promise<VariantDto[]> {
    return (await this.playbook.loadOne(await this.setup(session.user.id, setupId))).variants;
  }

  /**
   * A new testing variant from a parent (default: the main variant): it starts with the parent's rule
   * changes and limit overrides, and whatever this request sets wins.
   */
  @Post()
  @ApiCreatedResponse({ type: VariantDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async create(@Session() session: UserSession, @Param("setupId", UUID) setupId: string, @Body() body: CreateVariantDto): Promise<VariantDto> {
    const userId = session.user.id;
    return userTransaction(this.db, userId, async (tx) => {
      await this.setup(userId, setupId, tx);
      const siblings = await tx.select().from(setupVariants).where(eq(setupVariants.setupId, setupId));
      const parent = body.parentVariantId ? siblings.find((v) => v.id === body.parentVariantId) : siblings.find((v) => v.status === "main");
      if (!parent) throw new BadRequestException({ code: "unknown_variant", detail: "No such parent variant of this setup" });
      const pick = <K extends (typeof LIMIT_FIELDS)[number]>(k: K) => (body[k] !== undefined ? body[k] : parent[k]);
      const overrides = {
        riskMode: pick("riskMode") ?? null,
        riskValue: pick("riskValue") ?? null,
        dailyLossStopR: pick("dailyLossStopR") ?? null,
        maxTradesPerDay: pick("maxTradesPerDay") ?? null,
        cooloffMinutes: pick("cooloffMinutes") ?? null,
      };
      checkOverrides(overrides);
      const [variant] = await tx
        .insert(setupVariants)
        .values({
          userId,
          setupId,
          key: nextVariantKey(siblings.map((v) => v.key)),
          name: body.name,
          parentVariantId: parent.id,
          status: "testing",
          decideAfterTrades: body.decideAfterTrades ?? parent.decideAfterTrades,
          ...overrides,
        })
        .returning();
      if (body.ruleChanges) await this.playbook.setRuleChanges(tx, userId, setupId, variant!.id, body.ruleChanges);
      else await this.playbook.copyRuleChanges(tx, userId, parent.id, variant!.id);
      return this.variantDto(variant!, tx);
    });
  }
}

@ApiTags("playbook")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("variants")
export class VariantsController extends VariantsBase {
  constructor(
    @Inject(DATABASE) db: Database,
    @Inject(PlaybookService) playbook: PlaybookService,
    @Inject(RuleBreaksService) private readonly ruleBreaks: RuleBreaksService,
  ) {
    super(db, playbook);
  }

  private async lock(tx: Tx, userId: string, id: string): Promise<VariantRow> {
    const [row] = await tx
      .select()
      .from(setupVariants)
      .where(and(eq(setupVariants.id, id), eq(setupVariants.userId, userId)))
      .for("update");
    if (!row) throw variantNotFound();
    return row;
  }

  /** Rename, rule changes (the full set), limit overrides (null: the setup's), sample size, status. */
  @Patch(":id")
  @ApiETag()
  @ApiOkResponse({ type: VariantDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(VariantDto)
  async update(
    @Session() session: UserSession,
    @Param("id", UUID) id: string,
    @Body() body: UpdateVariantDto,
    @Headers("if-match") ifMatchHeader: string | undefined,
    @Res({ passthrough: true }) reply: FastifyReply,
  ): Promise<VariantDto> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    const dto = await userTransaction(this.db, userId, async (tx) => {
      const current = await this.lock(tx, userId, id);
      if (ifMatch != null && ifMatch !== current.version) throw versionConflict(await this.variantDto(current, tx));
      if (body.status && current.status === "main") throw new ConflictException({ code: "main_variant", detail: "Promote another variant first" });
      const fields = {
        ...(body.name !== undefined ? { name: body.name } : {}),
        ...(body.status !== undefined ? { status: body.status } : {}),
        ...(body.decideAfterTrades !== undefined ? { decideAfterTrades: body.decideAfterTrades } : {}),
        ...(body.riskMode !== undefined ? { riskMode: body.riskMode } : {}),
        ...(body.riskValue !== undefined ? { riskValue: body.riskValue } : {}),
        ...(body.dailyLossStopR !== undefined ? { dailyLossStopR: body.dailyLossStopR } : {}),
        ...(body.maxTradesPerDay !== undefined ? { maxTradesPerDay: body.maxTradesPerDay } : {}),
        ...(body.cooloffMinutes !== undefined ? { cooloffMinutes: body.cooloffMinutes } : {}),
      };
      checkOverrides({ ...current, ...fields });
      const [updated] = await tx
        .update(setupVariants)
        .set({ ...fields, version: sql`${setupVariants.version} + 1` })
        .where(eq(setupVariants.id, id))
        .returning();
      if (body.ruleChanges) await this.playbook.setRuleChanges(tx, userId, current.setupId, id, body.ruleChanges);
      if (LIMIT_FIELDS.some((f) => body[f] !== undefined)) await this.ruleBreaks.recompute(userId, { setupIds: [current.setupId] }, tx);
      return this.variantDto(updated!, tx);
    });
    void reply.header("etag", `"${dto.version}"`);
    return dto;
  }

  /** Deletes the variant, or retires it when trades refer to it. The main variant can't be removed. */
  @Delete(":id")
  @ApiOkResponse({ type: DeleteOutcomeDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiConflictResponse({ type: ProblemDto, description: "main_variant: promote another first" })
  async delete(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<DeleteOutcomeDto> {
    const userId = session.user.id;
    return userTransaction(this.db, userId, async (tx) => {
      const current = await this.lock(tx, userId, id);
      if (current.status === "main") throw new ConflictException({ code: "main_variant", detail: "Promote another variant first" });
      const [{ n }] = (await tx.select({ n: count() }).from(trades).where(eq(trades.variantId, id))) as [{ n: number }];
      if (n > 0) {
        await tx.update(setupVariants).set({ status: "retired", version: sql`${setupVariants.version} + 1` }).where(eq(setupVariants.id, id));
        return { outcome: "archived" as const };
      }
      await tx.delete(setupVariants).where(eq(setupVariants.id, id));
      return { outcome: "deleted" as const };
    });
  }

  /** Makes this the setup's main variant; the old main becomes a testing variant. */
  @Post(":id/promote")
  @HttpCode(200)
  @ApiOkResponse({ type: VariantDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async promote(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<VariantDto> {
    const userId = session.user.id;
    return userTransaction(this.db, userId, async (tx) => {
      const current = await this.lock(tx, userId, id);
      if (current.status !== "main") {
        await tx
          .update(setupVariants)
          .set({ status: "testing", version: sql`${setupVariants.version} + 1` })
          .where(and(eq(setupVariants.setupId, current.setupId), eq(setupVariants.status, "main")));
        await tx.update(setupVariants).set({ status: "main", version: sql`${setupVariants.version} + 1` }).where(eq(setupVariants.id, id));
      }
      const [updated] = await tx.select().from(setupVariants).where(eq(setupVariants.id, id));
      return this.variantDto(updated!, tx);
    });
  }
}
