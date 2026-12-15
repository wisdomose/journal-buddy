import { BadRequestException, Body, Controller, Delete, Get, Headers, HttpCode, Inject, NotFoundException, Param, Patch, Post, Query, Res } from "@nestjs/common";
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
import { IsBoolean, IsIn, IsISO8601, IsOptional, IsString, Matches, MaxLength, MinLength } from "class-validator";
import { and, asc, count, desc, eq, inArray, isNull, sql } from "drizzle-orm";
import type { FastifyReply } from "fastify";
import { dec, equity, roundMoney, ZERO } from "../calc/index.js";
import { ApiETag, ApiIfMatch, ifMatchVersion, versionConflict } from "../common/concurrency.js";
import { afterKey, DEFAULT_PAGE_SIZE, decodeCursor, PageOf, PageQuery, pageOf } from "../common/pagination.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { IsDecimalString, IsOptionalNotNull, UUID } from "../common/validation.js";
import { inOrder } from "../common/in-order.js";
import { DATABASE, type Database, type Tx } from "../db/client.js";
import { accountTransactions, dataSource, trades, tradingAccounts, transactionKind } from "../db/schema/index.js";
import { RuleBreaksService } from "../trades/rule-breaks.service.js";

export type AccountRow = typeof tradingAccounts.$inferSelect;
type TransactionRow = typeof accountTransactions.$inferSelect;

export class AccountDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ example: "IC Markets · Raw" }) name!: string;
  @ApiProperty({ type: String, nullable: true, example: "IC Markets" }) broker!: string | null;
  @ApiProperty({ type: String, nullable: true, example: "MT5" }) platform!: string | null;
  @ApiProperty({ example: "USD" }) accountCurrency!: string;
  @ApiProperty({ enum: dataSource.enumValues }) source!: (typeof dataSource.enumValues)[number];
  @ApiProperty({ example: "35000.00" }) startingBalance!: string;
  @ApiProperty() archived!: boolean;
  @ApiProperty({ example: "38410.00", description: "Starting balance + closed trades' net P&L + deposits − withdrawals" }) equity!: string;
  @ApiProperty({ example: "4410.00", description: "Net P&L of closed trades" }) closedNet!: string;
  @ApiProperty({ example: "1000.00" }) deposits!: string;
  @ApiProperty({ example: "2000.00" }) withdrawals!: string;
  @ApiProperty() closedTrades!: number;
  @ApiProperty() openTrades!: number;
  @ApiProperty() version!: number;
  @ApiProperty({ format: "date-time" }) createdAt!: string;
}

export class CreateAccountDto {
  @ApiProperty({ example: "IC Markets · Raw" }) @IsString() @MinLength(1) @MaxLength(80) name!: string;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(80) broker?: string | null;
  @ApiPropertyOptional({ type: String, nullable: true, example: "MT5" }) @IsOptional() @IsString() @MaxLength(40) platform?: string | null;
  @ApiProperty({ example: "USD" }) @Matches(/^[A-Z]{3,5}$/, { message: "accountCurrency must be a currency code such as USD" }) accountCurrency!: string;
  @ApiPropertyOptional({ enum: ["manual", "csv"], default: "manual" }) @IsOptionalNotNull() @IsIn(["manual", "csv"]) source?: "manual" | "csv";
  @ApiPropertyOptional({ example: "35000", default: "0" }) @IsOptionalNotNull() @IsDecimalString("money") startingBalance?: string;
}

export class UpdateAccountDto {
  @ApiPropertyOptional() @IsOptionalNotNull() @IsString() @MinLength(1) @MaxLength(80) name?: string;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(80) broker?: string | null;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(40) platform?: string | null;
  @ApiPropertyOptional({ description: "Only while the account has no trades" }) @IsOptionalNotNull() @Matches(/^[A-Z]{3,5}$/) accountCurrency?: string;
  @ApiPropertyOptional({ description: "Trades already logged keep their numbers" }) @IsOptionalNotNull() @IsDecimalString("money") startingBalance?: string;
  @ApiPropertyOptional() @IsOptionalNotNull() @IsBoolean() archived?: boolean;
}

export class TransactionDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "uuid" }) accountId!: string;
  @ApiProperty({ enum: transactionKind.enumValues }) kind!: (typeof transactionKind.enumValues)[number];
  @ApiProperty({ example: "1000.00" }) amount!: string;
  @ApiProperty({ format: "date-time" }) at!: string;
  @ApiProperty({ type: String, nullable: true }) note!: string | null;
  @ApiProperty() version!: number;
}

export class CreateTransactionDto {
  @ApiProperty({ enum: transactionKind.enumValues }) @IsIn(transactionKind.enumValues) kind!: (typeof transactionKind.enumValues)[number];
  @ApiProperty({ example: "1000.00", description: "Above 0, account currency" }) @IsDecimalString("money") amount!: string;
  @ApiProperty({ format: "date-time" }) @IsISO8601({ strict: true }) at!: string;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(500) note?: string | null;
}


const AccountPage = PageOf(AccountDto);
const TransactionPage = PageOf(TransactionDto);
const accountNotFound = () => new NotFoundException({ code: "account_not_found", detail: "No such account" });

export const transactionDto = (t: TransactionRow): TransactionDto => ({
  id: t.id,
  accountId: t.accountId,
  kind: t.kind,
  amount: t.amount,
  at: t.at.toISOString(),
  note: t.note,
  version: t.version,
});

/** Each account with its equity (PLAN.md §5) and what it is made of, computed by the calculation module (also read by GET /sync). */
export async function accountDtos(tx: Tx, rows: AccountRow[]): Promise<AccountDto[]> {
  if (rows.length === 0) return [];
  const ids = rows.map((a) => a.id);
  const [tradeRows, txRows] = await inOrder([
    tx
      .select({ accountId: trades.accountId, status: trades.status, closedAt: trades.closedAt, netPnl: trades.netPnl })
      .from(trades)
      .where(and(inArray(trades.accountId, ids), isNull(trades.deletedAt))),
    tx.select().from(accountTransactions).where(inArray(accountTransactions.accountId, ids)),
  ]);
  return rows.map((a) => {
    const own = tradeRows.filter((t) => t.accountId === a.id);
    const txs = txRows.filter((t) => t.accountId === a.id);
    const closed = own.filter((t) => t.status === "closed");
    const sum = (values: (string | null)[]) => roundMoney(values.reduce((s, v) => (v == null ? s : s.plus(v)), ZERO)).toFixed(2);
    return {
      id: a.id,
      name: a.name,
      broker: a.broker,
      platform: a.platform,
      accountCurrency: a.accountCurrency,
      source: a.source,
      startingBalance: a.startingBalance,
      archived: a.archived,
      equity: equity({ startingBalance: a.startingBalance, trades: own, transactions: txs }).toFixed(2),
      closedNet: sum(closed.map((t) => t.netPnl)),
      deposits: sum(txs.filter((t) => t.kind === "deposit").map((t) => t.amount)),
      withdrawals: sum(txs.filter((t) => t.kind === "withdrawal").map((t) => t.amount)),
      closedTrades: closed.length,
      openTrades: own.length - closed.length,
      version: a.version,
      createdAt: a.createdAt.toISOString(),
    };
  });
}

@ApiTags("accounts")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("accounts")
export class AccountsController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(RuleBreaksService) private readonly ruleBreaks: RuleBreaksService,
  ) {}

  private withEquity(rows: AccountRow[], tx: Tx = this.db): Promise<AccountDto[]> {
    return accountDtos(tx, rows);
  }

  private async owned(userId: string, id: string): Promise<AccountRow> {
    const [row] = await this.db.select().from(tradingAccounts).where(and(eq(tradingAccounts.id, id), eq(tradingAccounts.userId, userId)));
    if (!row) throw accountNotFound();
    return row;
  }

  private async dto(row: AccountRow): Promise<AccountDto> {
    return (await this.withEquity([row]))[0]!;
  }

  @Get()
  @ApiOkResponse({ type: AccountPage })
  async list(@Session() session: UserSession, @Query() query: PageQuery) {
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const cursor = decodeCursor(query.cursor, ["uuid"]);
    const rows = await this.db
      .select()
      .from(tradingAccounts)
      .where(and(eq(tradingAccounts.userId, session.user.id), cursor ? afterKey([sql`${tradingAccounts.id}`], [sql`${cursor[0]}::uuid`], "asc") : undefined))
      .orderBy(asc(tradingAccounts.id))
      .limit(limit + 1);
    const page = pageOf(rows, limit, (r) => [r.id], (r) => r);
    return { items: await this.withEquity(page.items), nextCursor: page.nextCursor };
  }

  @Get(":id")
  @ApiOkResponse({ type: AccountDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async get(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<AccountDto> {
    return this.dto(await this.owned(session.user.id, id));
  }

  @Post()
  @ApiCreatedResponse({ type: AccountDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  async create(@Session() session: UserSession, @Body() body: CreateAccountDto): Promise<AccountDto> {
    const userId = session.user.id;
    const [row] = await userTransaction(this.db, userId, (tx) =>
      tx
      .insert(tradingAccounts)
      .values({
        userId,
        name: body.name,
        broker: body.broker ?? null,
        platform: body.platform ?? null,
        accountCurrency: body.accountCurrency,
        source: body.source ?? "manual",
        startingBalance: body.startingBalance ?? "0",
      })
      .returning(),
    );
    return this.dto(row!);
  }

  /** Rename, archive, or edit the starting balance (equity moves by the same amount; logged trades keep their numbers). */
  @Patch(":id")
  @ApiETag()
  @ApiOkResponse({ type: AccountDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(AccountDto)
  async update(
    @Session() session: UserSession,
    @Param("id", UUID) id: string,
    @Body() body: UpdateAccountDto,
    @Headers("if-match") ifMatchHeader: string | undefined,
    @Res({ passthrough: true }) reply: FastifyReply,
  ): Promise<AccountDto> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    const row = await userTransaction(this.db, userId, async (tx) => {
      const [current] = await tx
        .select()
        .from(tradingAccounts)
        .where(and(eq(tradingAccounts.id, id), eq(tradingAccounts.userId, userId)));
      if (!current) throw accountNotFound();
      if (ifMatch != null && ifMatch !== current.version) throw versionConflict((await this.withEquity([current], tx))[0]);
      if (body.accountCurrency && body.accountCurrency !== current.accountCurrency) {
        const [{ n }] = (await tx.select({ n: count() }).from(trades).where(eq(trades.accountId, id))) as [{ n: number }];
        if (n > 0) throw new BadRequestException({ code: "currency_locked", detail: "Account has trades" });
      }
      const [updated] = await tx
        .update(tradingAccounts)
        .set({
          ...(body.name !== undefined ? { name: body.name } : {}),
          ...(body.broker !== undefined ? { broker: body.broker } : {}),
          ...(body.platform !== undefined ? { platform: body.platform } : {}),
          ...(body.accountCurrency !== undefined ? { accountCurrency: body.accountCurrency } : {}),
          ...(body.startingBalance !== undefined ? { startingBalance: body.startingBalance } : {}),
          ...(body.archived !== undefined ? { archived: body.archived } : {}),
          version: sql`${tradingAccounts.version} + 1`,
        })
        .where(eq(tradingAccounts.id, id))
        .returning();
      if (body.startingBalance != null && !dec(body.startingBalance).eq(current.startingBalance)) {
        await this.ruleBreaks.recompute(userId, { accountIds: [id] }, tx);
      }
      return updated!;
    });
    void reply.header("etag", `"${row.version}"`);
    return this.dto(row);
  }

  // ── Deposits and withdrawals ──

  @Get(":id/transactions")
  @ApiOkResponse({ type: TransactionPage, description: "Newest first" })
  @ApiNotFoundResponse({ type: ProblemDto })
  async transactions(@Session() session: UserSession, @Param("id", UUID) id: string, @Query() query: PageQuery) {
    await this.owned(session.user.id, id);
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const cursor = decodeCursor(query.cursor, ["timestamp", "uuid"]);
    const rows = await this.db
      .select()
      .from(accountTransactions)
      .where(
        and(
          eq(accountTransactions.accountId, id),
          cursor
            ? afterKey([sql`${accountTransactions.at}`, sql`${accountTransactions.id}`], [sql`${cursor[0]}::timestamptz`, sql`${cursor[1]}::uuid`], "desc")
            : undefined,
        ),
      )
      .orderBy(desc(accountTransactions.at), desc(accountTransactions.id))
      .limit(limit + 1);
    return pageOf(rows, limit, (r) => [r.at.toISOString(), r.id], (r) => r.map(transactionDto));
  }

  @Post(":id/transactions")
  @ApiCreatedResponse({ type: TransactionDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async addTransaction(@Session() session: UserSession, @Param("id", UUID) id: string, @Body() body: CreateTransactionDto): Promise<TransactionDto> {
    const userId = session.user.id;
    await this.owned(userId, id);
    if (dec(body.amount).lte(0)) throw new BadRequestException({ code: "amount_not_positive", detail: "Amount must be above 0" });
    return userTransaction(this.db, userId, async (tx) => {
      const [row] = await tx
        .insert(accountTransactions)
        .values({ userId, accountId: id, kind: body.kind, amount: body.amount, at: new Date(body.at), note: body.note ?? null })
        .returning();
      await this.ruleBreaks.recompute(userId, { accountIds: [id] }, tx);
      return transactionDto(row!);
    });
  }

  @Delete(":id/transactions/:transactionId")
  @HttpCode(204)
  @ApiNoContentResponse({ description: "Removed" })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(TransactionDto)
  async removeTransaction(
    @Session() session: UserSession,
    @Param("id", UUID) id: string,
    @Param("transactionId", UUID) transactionId: string,
    @Headers("if-match") ifMatchHeader: string | undefined,
  ): Promise<void> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    await userTransaction(this.db, userId, async (tx) => {
      const [row] = await tx
        .select()
        .from(accountTransactions)
        .where(and(eq(accountTransactions.id, transactionId), eq(accountTransactions.accountId, id), eq(accountTransactions.userId, userId)));
      if (!row) throw new NotFoundException({ code: "transaction_not_found", detail: "No such deposit or withdrawal" });
      if (ifMatch != null && ifMatch !== row.version) throw versionConflict(transactionDto(row));
      await tx.delete(accountTransactions).where(eq(accountTransactions.id, transactionId));
      await this.ruleBreaks.recompute(userId, { accountIds: [id] }, tx);
    });
  }
}
