import { InjectQueue } from "@nestjs/bullmq";
import { BadRequestException, ConflictException, HttpException, Inject, Injectable, Logger, NotFoundException } from "@nestjs/common";
import type { Queue } from "bullmq";
import { and, desc, eq, inArray, isNotNull, isNull, lt, ne, or, sql } from "drizzle-orm";
import { v7 as uuidv7 } from "uuid";
import { isUniqueViolation } from "../common/pg-errors.js";
import { userTransaction } from "../common/user-lock.js";
import { DATABASE, type Database } from "../db/client.js";
import { importJobs, instruments, syncRuns, trades, tradingAccounts } from "../db/schema/index.js";
import { FxRatesService } from "../fx/fx-rates.service.js";
import { ObjectStorage, UPLOAD_URL_SECONDS, userPrefix } from "../storage/object-storage.js";
import { RuleBreaksService } from "../trades/rule-breaks.service.js";
import { TradesService } from "../trades/trades.service.js";
import type { CreateImportDto, ImportDto, ImportMappingDto, ImportRowErrorDto, ImportUploadDto } from "./imports.dto.js";
import {
  CLOCK_REQUIRED,
  FileError,
  fitToInstrument,
  type ImportMapping,
  type ImportPreset,
  mappingFor,
  MAX_WILDCARDS,
  missingColumns,
  overWildcarded,
  PRESETS,
  quoteCell,
  type ReadResult,
  readTrades,
  type RowError,
} from "./presets.js";

export const IMPORTS_QUEUE = "imports";
export const IMPORT_JOB = "import-csv";
/** Tries per import. A retry resumes: the trades an earlier try wrote are found by their ids. */
export const IMPORT_ATTEMPTS = 3;
export const IMPORT_BACKOFF = { type: "exponential", delay: 30_000 } as const;
/** Row errors kept on the import; the counts cover the rest. */
export const MAX_ROW_ERRORS = 500;
/** An import never started (no upload, or never started) is removed with its file after this long. */
export const PENDING_MAX_AGE_HOURS = 24;
/** A run with no live job this long after it started has stopped; the sweep marks it failed. */
export const RUNNING_MAX_MINUTES = 30;
/** The job states in which an import is still going to run, or running now. */
const LIVE_JOB_STATES = new Set(["active", "waiting", "delayed", "prioritized", "waiting-children"]);

type ImportRow = typeof importJobs.$inferSelect;
const notFound = () => new NotFoundException({ code: "import_not_found", detail: "No such import" });

export function importDto(row: ImportRow): ImportDto {
  return {
    id: row.id,
    accountId: row.accountId,
    preset: row.preset as ImportPreset,
    fileName: row.fileName,
    bytes: row.bytes,
    mapping: row.mapping as ImportMappingDto,
    status: row.status,
    rows: row.rows,
    imported: row.imported,
    duplicates: row.duplicates,
    failed: row.failed,
    errors: row.errors as ImportRowErrorDto[],
    error: row.error,
    syncRunId: row.syncRunId,
    createdAt: row.createdAt.toISOString(),
    startedAt: row.startedAt?.toISOString() ?? null,
    finishedAt: row.finishedAt?.toISOString() ?? null,
    undoneAt: row.undoneAt?.toISOString() ?? null,
  };
}

/**
 * CSV imports (PLAN.md §7): the phone asks for an import and a presigned PUT, uploads the file, then
 * starts it; a BullMQ job reads it with the preset's mapping and writes each trade through the same
 * path as PUT /trades. Rows that fail are listed and the rest still import. A run that stops part way
 * is resumed by the job's next try; an import can be undone, which deletes its trades.
 */
@Injectable()
export class ImportsService {
  private readonly logger = new Logger(ImportsService.name);

  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(ObjectStorage) private readonly storage: ObjectStorage,
    @Inject(TradesService) private readonly tradesService: TradesService,
    @Inject(RuleBreaksService) private readonly ruleBreaks: RuleBreaksService,
    @Inject(FxRatesService) private readonly fx: FxRatesService,
    @InjectQueue(IMPORTS_QUEUE) private readonly queue: Queue,
  ) {}

  async row(userId: string, id: string): Promise<ImportRow> {
    const [row] = await this.db.select().from(importJobs).where(and(eq(importJobs.id, id), eq(importJobs.userId, userId)));
    if (!row) throw notFound();
    return row;
  }

  async create(userId: string, body: CreateImportDto): Promise<ImportUploadDto> {
    const mapping = mappingFor(body.preset, body.mapping);
    const missing = missingColumns(mapping);
    if (missing.length > 0) throw new BadRequestException({ code: "mapping_incomplete", detail: `No column for ${missing.join(", ")}` });
    const wild = overWildcarded(mapping);
    if (wild.length > 0) throw new BadRequestException({ code: "mapping_invalid", detail: `Over ${MAX_WILDCARDS} * in ${wild.join(", ")}` });
    if (mapping.timeZone == null && CLOCK_REQUIRED.includes(body.preset)) {
      throw new BadRequestException({ code: "timezone_required", detail: "Time zone required" });
    }
    const id = uuidv7();
    const objectKey = `${userPrefix(userId)}imports/${id}.csv`;
    const row = await userTransaction(this.db, userId, async (tx) => {
      const [account] = await tx
        .select({ id: tradingAccounts.id })
        .from(tradingAccounts)
        .where(and(eq(tradingAccounts.id, body.accountId), eq(tradingAccounts.userId, userId)));
      if (!account) throw new BadRequestException({ code: "unknown_account", detail: "No such account" });
      const [inserted] = await tx
        .insert(importJobs)
        .values({ id, userId, accountId: account.id, objectKey, preset: body.preset, fileName: body.fileName ?? null, bytes: body.bytes, mapping })
        .returning();
      return inserted!;
    });
    return {
      import: importDto(row),
      uploadUrl: await this.storage.uploadUrl(objectKey, "text/csv", body.bytes),
      contentType: "text/csv",
      expiresAt: new Date(Date.now() + UPLOAD_URL_SECONDS * 1000).toISOString(),
    };
  }

  /**
   * Queues the import once its file is uploaded. Starting it again changes nothing while its job is
   * queued or running; a job that already failed every try (the import still pending) is replaced.
   */
  async start(userId: string, id: string): Promise<ImportDto> {
    const row = await this.row(userId, id);
    if (row.status !== "pending") return importDto(row);
    const head = await this.storage.head(row.objectKey);
    if (!head) throw new ConflictException({ code: "not_uploaded", detail: "File not uploaded" });
    if (head.bytes !== row.bytes) throw new ConflictException({ code: "upload_mismatch", detail: "Upload size differs" });
    // The import's id is the job's, so a second start doesn't queue it twice. BullMQ ignores an add
    // whose id it still holds, so a finished job left over from a run that never got going goes first.
    const job = await this.queue.getJob(row.id);
    if (job && ((await job.isFailed()) || (await job.isCompleted()))) await job.remove();
    await this.queue.add(
      IMPORT_JOB,
      { importId: row.id },
      { jobId: row.id, attempts: IMPORT_ATTEMPTS, backoff: IMPORT_BACKOFF, removeOnComplete: { count: 100 }, removeOnFail: { count: 100 } },
    );
    return importDto(row);
  }

  /**
   * The job: reads the file and imports each row. Safe to run again at any point: a run that finds the
   * import already running resumes it, and every trade an earlier try wrote is found by its external
   * id and counted as imported, not duplicated. Unexpected errors are thrown so the job tries again.
   */
  async run(importId: string): Promise<void> {
    const [row] = await this.db.select().from(importJobs).where(eq(importJobs.id, importId));
    if (!row) return;
    if (row.status !== "pending" && row.status !== "running") {
      // Finished; only the file may still be there, if the last try stopped before deleting it.
      await this.storage.delete(row.objectKey).catch(() => undefined);
      return;
    }
    const { userId } = row;
    const runId = row.syncRunId ?? uuidv7();
    if (row.status === "pending" || row.syncRunId == null) {
      await userTransaction(this.db, userId, async (tx) => {
        if (row.syncRunId == null) await tx.insert(syncRuns).values({ id: runId, userId, accountId: row.accountId });
        await tx
          .update(importJobs)
          .set({ status: "running", startedAt: row.startedAt ?? new Date(), syncRunId: runId })
          .where(eq(importJobs.id, row.id));
      });
    }

    let read: ReadResult;
    const mapping = row.mapping as ImportMapping;
    try {
      const content = await this.storage.read(row.objectKey);
      if (!content) throw new FileError("not_uploaded", "File not uploaded");
      read = readTrades(content, mapping);
    } catch (error) {
      if (!(error instanceof FileError)) throw error;
      await this.finish(row, runId, { status: "failed", error: error.message, rows: 0, imported: 0, duplicates: 0, errors: [] });
      return;
    }

    const errors: RowError[] = [...read.errors];
    let imported = 0;
    let duplicates = 0;
    const source = row.preset === "custom" ? "csv" : PRESETS[row.preset as Exclude<ImportPreset, "custom">].source;
    // Every id the account holds, deleted trades too, so a trade deleted in the journal isn't brought
    // back; undoing an import clears the ids of the trades the undo deleted. Ids this import wrote
    // itself (in an earlier try) are its own: counted as imported.
    const known = new Map(
      (
        await this.db
          .select({ externalId: trades.externalId, importId: trades.importId })
          .from(trades)
          .where(and(eq(trades.accountId, row.accountId), isNotNull(trades.externalId)))
      ).map((t) => [t.externalId!, t.importId]),
    );
    const symbols = [...new Set(read.trades.map((t) => t.symbol))];
    const instrumentOf = new Map<string, typeof instruments.$inferSelect>();
    if (symbols.length > 0) {
      const found = await this.db
        .select()
        .from(instruments)
        .where(and(inArray(instruments.symbol, symbols), or(isNull(instruments.userId), eq(instruments.userId, userId))));
      // The user's own instrument shadows the global one with the same symbol.
      for (const i of found.sort((a, b) => (a.userId == null ? 0 : 1) - (b.userId == null ? 0 : 1))) instrumentOf.set(i.symbol, i);
    }
    const references = await this.referencePrices(userId, row.id, read, instrumentOf);

    const clientUpdatedAt = new Date().toISOString();
    for (const t of read.trades) {
      if (known.has(t.externalId)) {
        if (known.get(t.externalId) === row.id) imported++;
        else duplicates++;
        continue;
      }
      const instrument = instrumentOf.get(t.symbol);
      if (!instrument) {
        errors.push({ row: t.row, code: "unknown_instrument", detail: `No instrument ${quoteCell(t.symbol)}` });
        continue;
      }
      const fitted = fitToInstrument(t, instrument, references.get(instrument.id) ?? null, mapping.sizeIn ?? "lots");
      if (!("size" in fitted)) {
        errors.push({ row: t.row, ...fitted });
        continue;
      }
      known.set(t.externalId, row.id);
      try {
        await this.tradesService.importTrade(
          userId,
          uuidv7(),
          {
            accountId: row.accountId,
            instrumentId: instrument.id,
            setupId: null,
            variantId: null,
            direction: t.direction,
            entryPrice: t.entryPrice,
            stopPrice: t.stopPrice,
            targetPrice: t.targetPrice,
            size: fitted.size,
            riskMode: null,
            riskValue: null,
            openedAt: t.openedAt,
            exits: [{ id: uuidv7(), price: t.exitPrice, size: fitted.size, at: t.closedAt }],
            commission: t.commission,
            swapFunding: t.swapFunding,
            leverage: null,
            notes: null,
            clientUpdatedAt,
          },
          { source, externalId: t.externalId, brokerPnl: t.brokerPnl, importId: row.id },
        );
        imported++;
      } catch (error) {
        if (isUniqueViolation(error)) {
          duplicates++;
        } else if (error instanceof HttpException) {
          const response = error.getResponse() as { code?: string; detail?: string };
          errors.push({ row: t.row, code: response.code ?? "refused", detail: quoteCell(response.detail ?? error.message) });
        } else {
          // Anything else (the database gone, say) stops this try; the next one resumes here.
          throw error;
        }
      }
    }
    await this.finish(row, runId, { status: "succeeded", error: null, rows: read.rows, imported, duplicates, errors });
  }

  /**
   * The price each instrument's rows are checked against (fitToInstrument): the user's latest trade of
   * it, else for a currency pair the stored exchange rate on the file's last day. Neither: no check.
   */
  private async referencePrices(
    userId: string,
    importId: string,
    read: ReadResult,
    instrumentOf: Map<string, typeof instruments.$inferSelect>,
  ): Promise<Map<string, string>> {
    const refs = new Map<string, string>();
    const list = [...new Set(instrumentOf.values())];
    if (list.length === 0) return refs;
    const latest = await this.db
      .selectDistinctOn([trades.instrumentId], { instrumentId: trades.instrumentId, price: trades.entryPrice })
      .from(trades)
      .where(
        and(
          eq(trades.userId, userId),
          inArray(
            trades.instrumentId,
            list.map((i) => i.id),
          ),
          isNull(trades.deletedAt),
          or(isNull(trades.importId), ne(trades.importId, importId)),
        ),
      )
      .orderBy(trades.instrumentId, desc(trades.openedAt));
    for (const r of latest) refs.set(r.instrumentId, r.price);
    for (const instrument of list) {
      if (refs.has(instrument.id) || instrument.assetClass !== "fx" || instrument.baseCcy == null) continue;
      const days = read.trades.filter((t) => t.symbol === instrument.symbol).map((t) => t.closedAt.slice(0, 10));
      if (days.length === 0) continue;
      const rate = await this.fx.chooseStoredRate(instrument.baseCcy, instrument.quoteCcy, days.sort()[days.length - 1]!).catch(() => null);
      if (rate) refs.set(instrument.id, rate.rate.toString());
    }
    return refs;
  }

  /**
   * Marks a running import that will not run again as failed: the job's last try failed, or the sweep
   * found it stuck. The trades it wrote stay (undo removes them) and are counted.
   */
  async fail(importId: string, error: string): Promise<void> {
    const [row] = await this.db.select().from(importJobs).where(eq(importJobs.id, importId));
    // Still pending: it never got going, so nothing was written; start may queue it again.
    if (!row || row.status !== "running") return;
    const runId = row.syncRunId ?? uuidv7();
    if (row.syncRunId == null) {
      await userTransaction(this.db, row.userId, async (tx) => {
        await tx.insert(syncRuns).values({ id: runId, userId: row.userId, accountId: row.accountId });
        await tx.update(importJobs).set({ syncRunId: runId }).where(eq(importJobs.id, row.id));
      });
    }
    const [{ n }] = (await this.db
      .select({ n: sql<number>`count(*)::int` })
      .from(trades)
      .where(and(eq(trades.importId, row.id), isNull(trades.deletedAt)))) as [{ n: number }];
    await this.finish(row, runId, { status: "failed", error, rows: row.rows, imported: n, duplicates: row.duplicates, errors: row.errors as RowError[] });
  }

  /**
   * Undo (POST /imports/{id}/undo): deletes the trades the import made and frees their external ids,
   * so the same file can be imported again (with another time zone, say). Trades the user had already
   * deleted one by one keep their ids, so they stay out of a later import as before. Doing it twice
   * changes nothing.
   */
  async undo(userId: string, id: string): Promise<ImportDto> {
    const row = await this.row(userId, id);
    if (row.status === "pending" || row.status === "running") throw new ConflictException({ code: "import_not_finished", detail: "Import still running" });
    if (row.undoneAt) return importDto(row);
    const undone = await userTransaction(this.db, userId, async (tx) => {
      const now = new Date();
      const removed = await tx
        .update(trades)
        .set({ deletedAt: now, externalId: null, version: sql`${trades.version} + 1` })
        .where(and(eq(trades.importId, id), eq(trades.userId, userId), isNull(trades.deletedAt)))
        .returning({ id: trades.id });
      // Their P&L leaves the account's equity, which later trades' percentage limits read.
      if (removed.length) await this.ruleBreaks.recompute(userId, { accountIds: [row.accountId] }, tx);
      const [updated] = await tx.update(importJobs).set({ undoneAt: now }).where(eq(importJobs.id, id)).returning();
      return updated!;
    });
    return importDto(undone);
  }

  /**
   * The sweep (queue imports-sweep): imports never started are removed with their file a day after they
   * were made; runs with no live job half an hour after they started are marked failed.
   */
  async sweep(now = new Date()): Promise<{ removed: number; failed: number }> {
    const stale = await this.db
      .select()
      .from(importJobs)
      .where(and(eq(importJobs.status, "pending"), lt(importJobs.createdAt, new Date(now.getTime() - PENDING_MAX_AGE_HOURS * 3600_000))));
    let removed = 0;
    for (const row of stale) {
      // A start that came in meanwhile leaves its job queued; that import is not stale.
      if (LIVE_JOB_STATES.has(await this.queue.getJobState(row.id))) continue;
      try {
        await this.storage.delete(row.objectKey);
        removed += (await this.db.delete(importJobs).where(and(eq(importJobs.id, row.id), eq(importJobs.status, "pending"))).returning({ id: importJobs.id })).length;
      } catch (error) {
        this.logger.warn(`Import ${row.id}: not removed (${String(error)})`);
      }
    }
    const stuck = await this.db
      .select({ id: importJobs.id })
      .from(importJobs)
      .where(and(eq(importJobs.status, "running"), lt(importJobs.startedAt, new Date(now.getTime() - RUNNING_MAX_MINUTES * 60_000))));
    let failed = 0;
    for (const { id } of stuck) {
      if (LIVE_JOB_STATES.has(await this.queue.getJobState(id))) continue;
      await this.fail(id, "Import stopped");
      failed++;
    }
    return { removed, failed };
  }

  private async finish(
    row: ImportRow,
    runId: string,
    result: { status: "succeeded" | "failed"; error: string | null; rows: number; imported: number; duplicates: number; errors: RowError[] },
  ): Promise<void> {
    const now = new Date();
    const failed = result.errors.length;
    const sorted = [...result.errors].sort((a, b) => a.row - b.row);
    await userTransaction(this.db, row.userId, async (tx) => {
      await tx
        .update(importJobs)
        .set({
          status: result.status,
          error: result.error,
          rows: result.rows,
          imported: result.imported,
          duplicates: result.duplicates,
          failed,
          skipped: result.duplicates + failed,
          errors: sorted.slice(0, MAX_ROW_ERRORS),
          finishedAt: now,
        })
        .where(eq(importJobs.id, row.id));
      await tx
        .update(syncRuns)
        .set({ status: result.status, finishedAt: now, imported: result.imported, skipped: result.duplicates + failed, error: result.error })
        .where(eq(syncRuns.id, runId));
    });
    // The file has served its purpose; the trades are in the journal.
    await this.storage.delete(row.objectKey).catch((error: unknown) => this.logger.warn(`Import ${row.id}: file not deleted (${String(error)})`));
  }
}
