import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  Logger,
  NotFoundException,
  PayloadTooLargeException,
} from "@nestjs/common";
import { and, asc, eq, isNull, lt, ne, sql } from "drizzle-orm";
import { imageSize } from "image-size";
import { versionConflict } from "../common/concurrency.js";
import { userTransaction } from "../common/user-lock.js";
import { DATABASE, type Database, type Tx } from "../db/client.js";
import { trades, tradeScreenshots } from "../db/schema/index.js";
import { deletionPending } from "../me/deletion-pending.js";
import { ObjectStorage, UPLOAD_URL_SECONDS, userPrefix } from "../storage/object-storage.js";
import type { ScreenshotDto } from "../trades/trade.dto.js";
import { TradeReader } from "../trades/trade-reader.js";

export const MAX_SCREENSHOT_BYTES = 10 * 1024 * 1024;
/** Screenshots one trade can hold, pending ones included. */
export const MAX_SCREENSHOTS_PER_TRADE = 20;
/** Bytes of screenshots one user can keep in R2, pending ones counted at their declared size. */
export const USER_SCREENSHOT_QUOTA_BYTES = 2 * 1024 * 1024 * 1024;
export const SCREENSHOT_TYPES = { "image/png": "png", "image/jpeg": "jpg", "image/webp": "webp" } as const;
export type ScreenshotType = keyof typeof SCREENSHOT_TYPES;
/** Enough of the file for image-size to read the dimensions of PNG, JPEG (EXIF first) and WebP. */
const HEADER_BYTES = 128 * 1024;
/** Uploads never confirmed are removed after this long. */
export const PENDING_MAX_AGE_HOURS = 24;

const notFound = () => new NotFoundException({ code: "screenshot_not_found", detail: "No such screenshot" });

/**
 * Trade screenshots in R2 (PLAN.md §7): the phone asks for a presigned PUT with its own id (so an
 * offline screenshot keeps its id), uploads, then confirms; the server checks the object and reads
 * its dimensions. Reads hand out short-lived presigned GET URLs.
 */
@Injectable()
export class ScreenshotsService {
  private readonly logger = new Logger(ScreenshotsService.name);
  /** Bytes one user may store; a field so a test can reach it without uploading 2 GB. */
  quotaBytes = USER_SCREENSHOT_QUOTA_BYTES;

  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(ObjectStorage) private readonly storage: ObjectStorage,
    @Inject(TradeReader) private readonly reader: TradeReader,
  ) {}

  private async liveTrade(userId: string, tradeId: string, tx: Tx = this.db) {
    const [trade] = await tx
      .select({ id: trades.id })
      .from(trades)
      .where(and(eq(trades.id, tradeId), eq(trades.userId, userId), isNull(trades.deletedAt)));
    if (!trade) throw new NotFoundException({ code: "trade_not_found", detail: "No such trade" });
  }

  private async row(userId: string, tradeId: string, id: string, tx: Tx = this.db) {
    const [row] = await tx
      .select()
      .from(tradeScreenshots)
      .where(and(eq(tradeScreenshots.id, id), eq(tradeScreenshots.userId, userId), eq(tradeScreenshots.tradeId, tradeId)));
    return row ?? null;
  }

  /**
   * A pending row and a presigned PUT for it. Runs under the user's lock, so two requests for the same
   * new id make one row, and the trade's count, the user's quota and the new position are read and
   * written without another request in between.
   */
  async uploadUrl(
    userId: string,
    tradeId: string,
    input: { id: string; contentType: ScreenshotType; bytes: number; timeframeLabel?: string | null },
  ): Promise<{ screenshot: ScreenshotDto; uploadUrl: string; expiresAt: string }> {
    if (input.bytes > MAX_SCREENSHOT_BYTES) throw new BadRequestException({ code: "too_large", detail: "Over 10 MB" });
    const key = `${userPrefix(userId)}trades/${tradeId}/${input.id}.${SCREENSHOT_TYPES[input.contentType]}`;

    const { row, replacedKey } = await userTransaction(this.db, userId, async (tx) => {
      if (await deletionPending(tx, userId)) throw new ForbiddenException({ code: "account_deleting", detail: "Account is being deleted" });
      await this.liveTrade(userId, tradeId, tx);
      const [existing] = await tx.select().from(tradeScreenshots).where(eq(tradeScreenshots.id, input.id));
      // Someone else's id, or this user's screenshot of another trade.
      if (existing && (existing.userId !== userId || existing.tradeId !== tradeId)) throw notFound();
      if (existing?.status === "ready") {
        throw new ConflictException({ code: "screenshot_ready", detail: "Already uploaded", current: await this.reader.screenshotDto(existing) });
      }

      const [{ used }] = (await tx
        .select({ used: sql<string>`coalesce(sum(${tradeScreenshots.bytes}), 0)::text` })
        .from(tradeScreenshots)
        .where(and(eq(tradeScreenshots.userId, userId), existing ? ne(tradeScreenshots.id, existing.id) : undefined))) as [{ used: string }];
      if (Number(used) + input.bytes > this.quotaBytes) {
        throw new PayloadTooLargeException({ code: "storage_quota_exceeded", detail: "Screenshot storage is full" });
      }

      if (!existing) {
        const [{ n }] = (await tx
          .select({ n: sql<number>`count(*)::int` })
          .from(tradeScreenshots)
          .where(eq(tradeScreenshots.tradeId, tradeId))) as [{ n: number }];
        if (n >= MAX_SCREENSHOTS_PER_TRADE) throw new ConflictException({ code: "too_many_screenshots", detail: `At most ${MAX_SCREENSHOTS_PER_TRADE} per trade` });
        const [row] = await tx
          .insert(tradeScreenshots)
          .values({
            id: input.id,
            userId,
            tradeId,
            objectKey: key,
            contentType: input.contentType,
            bytes: input.bytes,
            timeframeLabel: input.timeframeLabel ?? null,
            // Positions are 0…n−1 (each delete closes its gap), so the next one is the count.
            position: n,
            status: "pending",
          })
          .returning();
        return { row: row!, replacedKey: null };
      }
      // Asking again (the first URL expired): the type and size may change, the key follows the type.
      const [row] = await tx
        .update(tradeScreenshots)
        .set({ objectKey: key, contentType: input.contentType, bytes: input.bytes, version: sql`${tradeScreenshots.version} + 1` })
        .where(eq(tradeScreenshots.id, existing.id))
        .returning();
      return { row: row!, replacedKey: existing.objectKey !== key ? existing.objectKey : null };
    });
    // A file already sent under the old type's key would otherwise stay in R2 with no row.
    if (replacedKey) await this.storage.delete(replacedKey);
    return {
      screenshot: await this.reader.screenshotDto(row),
      uploadUrl: await this.storage.uploadUrl(key, input.contentType, input.bytes),
      expiresAt: new Date(Date.now() + UPLOAD_URL_SECONDS * 1000).toISOString(),
    };
  }

  /** Checks the uploaded object (there, the size promised, at most 10 MB, an image) and marks it ready. */
  async confirm(userId: string, tradeId: string, id: string): Promise<ScreenshotDto> {
    const row = await this.row(userId, tradeId, id);
    if (!row) throw notFound();
    if (row.status === "ready") return this.reader.screenshotDto(row);
    const head = await this.storage.head(row.objectKey);
    if (!head) throw new BadRequestException({ code: "upload_missing", detail: "Nothing uploaded yet" });
    if (head.bytes > MAX_SCREENSHOT_BYTES || head.bytes !== row.bytes) {
      await this.storage.delete(row.objectKey);
      throw new BadRequestException({ code: "upload_size_mismatch", detail: "Upload size doesn't match" });
    }
    let size: { width?: number; height?: number; type?: string };
    try {
      size = imageSize(await this.storage.readStart(row.objectKey, Math.min(HEADER_BYTES, head.bytes)));
    } catch {
      size = {};
    }
    const expected = SCREENSHOT_TYPES[row.contentType as ScreenshotType];
    const type = size.type === "jpg" || size.type === "jpeg" ? "jpg" : size.type;
    if (!size.width || !size.height || type !== expected) {
      await this.storage.delete(row.objectKey);
      throw new BadRequestException({ code: "not_an_image", detail: "Not a PNG, JPEG or WebP image" });
    }
    const [ready] = await userTransaction(this.db, userId, (tx) =>
      tx
        .update(tradeScreenshots)
        .set({ status: "ready", bytes: head.bytes, width: size.width, height: size.height, version: sql`${tradeScreenshots.version} + 1` })
        .where(eq(tradeScreenshots.id, id))
        .returning(),
    );
    return this.reader.screenshotDto(ready!);
  }

  /** Timeframe label, and/or a new position: the others shift to make room. */
  async update(
    userId: string,
    tradeId: string,
    id: string,
    patch: { timeframeLabel?: string | null; position?: number },
    ifMatch: number | null,
  ): Promise<ScreenshotDto> {
    return userTransaction(this.db, userId, async (tx) => {
      const [row] = await tx
        .select()
        .from(tradeScreenshots)
        .where(and(eq(tradeScreenshots.id, id), eq(tradeScreenshots.userId, userId), eq(tradeScreenshots.tradeId, tradeId)));
      if (!row) throw notFound();
      if (ifMatch != null && ifMatch !== row.version) throw versionConflict(await this.reader.screenshotDto(row));
      if (patch.position !== undefined) {
        const siblings = await tx
          .select({ id: tradeScreenshots.id })
          .from(tradeScreenshots)
          .where(eq(tradeScreenshots.tradeId, tradeId))
          .orderBy(asc(tradeScreenshots.position), asc(tradeScreenshots.id));
        const order = siblings.map((s) => s.id).filter((s) => s !== id);
        order.splice(Math.min(patch.position, order.length), 0, id);
        for (const [position, sid] of order.entries()) {
          if (sid !== id) await tx.update(tradeScreenshots).set({ position }).where(and(eq(tradeScreenshots.id, sid), sql`${tradeScreenshots.position} <> ${position}`));
        }
        patch = { ...patch, position: order.indexOf(id) };
      }
      const [updated] = await tx
        .update(tradeScreenshots)
        .set({
          ...(patch.timeframeLabel !== undefined ? { timeframeLabel: patch.timeframeLabel } : {}),
          ...(patch.position !== undefined ? { position: patch.position } : {}),
          version: sql`${tradeScreenshots.version} + 1`,
        })
        .where(eq(tradeScreenshots.id, id))
        .returning();
      return this.reader.screenshotDto(updated!);
    });
  }

  /** Removes the row and its R2 object; later screenshots move up. */
  async delete(userId: string, tradeId: string, id: string, ifMatch: number | null): Promise<void> {
    const row = await userTransaction(this.db, userId, async (tx) => {
      const row = await this.row(userId, tradeId, id, tx);
      if (!row) throw notFound();
      if (ifMatch != null && ifMatch !== row.version) throw versionConflict(await this.reader.screenshotDto(row));
      await this.removeRow(tx, row);
      return row;
    });
    await this.storage.delete(row.objectKey);
  }

  /** Deletes the row and closes the gap in its trade's positions. */
  private async removeRow(tx: Tx, row: { id: string; tradeId: string; position: number }): Promise<void> {
    await tx.delete(tradeScreenshots).where(eq(tradeScreenshots.id, row.id));
    await tx
      .update(tradeScreenshots)
      .set({ position: sql`${tradeScreenshots.position} - 1` })
      .where(and(eq(tradeScreenshots.tradeId, row.tradeId), sql`${tradeScreenshots.position} > ${row.position}`));
  }

  /** Uploads never confirmed within a day: their objects (if any) and rows go. */
  async removeStalePending(now = new Date()): Promise<number> {
    const cutoff = new Date(now.getTime() - PENDING_MAX_AGE_HOURS * 3600_000);
    const stale = await this.db
      .select()
      .from(tradeScreenshots)
      .where(and(eq(tradeScreenshots.status, "pending"), lt(tradeScreenshots.createdAt, cutoff)));
    for (const row of stale) {
      await this.storage.delete(row.objectKey);
      await userTransaction(this.db, row.userId, async (tx) => {
        // Read again under the lock: the position may have moved since the list above.
        const [current] = await tx.select().from(tradeScreenshots).where(and(eq(tradeScreenshots.id, row.id), eq(tradeScreenshots.status, "pending")));
        if (current) await this.removeRow(tx, current);
      });
    }
    if (stale.length) this.logger.log(`Removed ${stale.length} screenshots never confirmed`);
    return stale.length;
  }
}
