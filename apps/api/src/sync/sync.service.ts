import { BadRequestException, Inject, Injectable } from "@nestjs/common";
import { and, eq, inArray, isNull, sql } from "drizzle-orm";
import { tradingDay } from "../calc/index.js";
import { accountDtos, transactionDto } from "../accounts/accounts.controller.js";
import { encodeCursor } from "../common/pagination.js";
import { DATABASE, type Database, type Tx } from "../db/client.js";
import {
  accountTransactions,
  dailyReviews,
  folders,
  instruments,
  setups,
  setupVariants,
  syncCounters,
  tags,
  trades,
  tradingAccounts,
  userSettings,
} from "../db/schema/index.js";
import { folderDtos } from "../folders/folders.controller.js";
import { instrumentDto } from "../instruments/instruments.controller.js";
import { PlaybookService } from "../playbook/playbook.service.js";
import { reviewDto } from "../reviews/reviews.controller.js";
import { settingsDto } from "../settings/settings.controller.js";
import { SettingsService } from "../settings/settings.service.js";
import { tagDto } from "../tags/tags.controller.js";
import { TradeReader } from "../trades/trade-reader.js";
import type { SyncDeletedDto, SyncDto } from "./sync.dto.js";

/**
 * The tables GET /sync reads, each with the column that names the row and the one that names what it
 * belongs to. A change to a child (an exit, a rule) sends its parent again, whole.
 */
const SOURCES = [
  { table: "trading_accounts", id: "id", parent: null },
  { table: "account_transactions", id: "id", parent: "account_id" },
  { table: "instruments", id: "id", parent: null },
  { table: "setups", id: "id", parent: null },
  { table: "setup_rules", id: "id", parent: "setup_id" },
  { table: "setup_variants", id: "id", parent: "setup_id" },
  { table: "variant_rule_changes", id: "id", parent: "variant_id" },
  { table: "trades", id: "id", parent: null },
  { table: "trade_exits", id: "id", parent: "trade_id" },
  { table: "trade_rule_checks", id: "id", parent: "trade_id" },
  { table: "trade_tags", id: "tag_id", parent: "trade_id" },
  { table: "trade_screenshots", id: "id", parent: "trade_id" },
  { table: "trade_events", id: "id", parent: "trade_id" },
  { table: "tags", id: "id", parent: null },
  { table: "folders", id: "id", parent: null },
  { table: "daily_reviews", id: "id", parent: null },
  { table: "user_settings", id: "user_id", parent: null },
] as const;
type Entity = (typeof SOURCES)[number]["table"];
const TRADE_CHILDREN = new Set<Entity>(["trade_exits", "trade_rule_checks", "trade_tags", "trade_screenshots", "trade_events"]);

interface Marker {
  entity: Entity;
  id: string;
  parent: string | null;
  seq: number;
  /** From sync_tombstones: the row was deleted. */
  gone: boolean;
}

/** The cursor: the last sync number sent, and a stamp of the global instruments the client has. */
interface SyncCursor {
  s: number;
  g: string;
}

const badCursor = () => new BadRequestException({ code: "bad_cursor", detail: "Invalid cursor" });

export function decodeSyncCursor(cursor: string | undefined): SyncCursor | null {
  if (cursor == null) return null;
  let value: unknown;
  try {
    value = JSON.parse(Buffer.from(cursor, "base64url").toString("utf8"));
  } catch {
    throw badCursor();
  }
  if (!Array.isArray(value) || value.length !== 2) throw badCursor();
  const [s, g] = value as unknown[];
  if (typeof s !== "number" || !Number.isSafeInteger(s) || s < 0 || typeof g !== "string" || g.length > 100) throw badCursor();
  return { s, g };
}

/**
 * GET /sync (PLAN.md §9): what changed for one user since a cursor, for the app's offline copy.
 *
 * Every write of a user's row takes the next number from that user's counter (a trigger, migration
 * 0004), and a hard delete leaves a tombstone with its own number. The counter row stays locked
 * until the write commits, so numbers become visible in order. A sync reads in one REPEATABLE READ
 * snapshot: it lists the changed rows after the cursor in number order, sends the current state of
 * the things they belong to, and hands back the last number it covered. Nothing written later can
 * carry a smaller number, so nothing is missed, whatever the clocks or however close the writes.
 */
@Injectable()
export class SyncService {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(SettingsService) private readonly settings: SettingsService,
    @Inject(PlaybookService) private readonly playbook: PlaybookService,
    @Inject(TradeReader) private readonly reader: TradeReader,
  ) {}

  async changes(userId: string, since: SyncCursor | null, limit: number): Promise<SyncDto> {
    // Created with the defaults on first read; done here because the snapshot below is read-only.
    await this.settings.get(userId);
    return this.db.transaction((tx) => this.read(tx, userId, since, limit), { isolationLevel: "repeatable read", accessMode: "read only" });
  }

  private async read(tx: Tx, userId: string, since: SyncCursor | null, limit: number): Promise<SyncDto> {
    const after = since?.s ?? 0;
    const [counter] = await tx.select({ seq: syncCounters.seq }).from(syncCounters).where(eq(syncCounters.userId, userId));
    const markers = await this.markers(tx, userId, after, limit + 1);
    const hasMore = markers.length > limit;
    const page = hasMore ? markers.slice(0, limit) : markers;
    // A full page ends at its last row; the last page at the counter, which covers deletes too.
    const upTo = hasMore ? page[page.length - 1]!.seq : Math.max(after, Number(counter?.seq ?? 0));

    const ids = {
      trades: new Set<string>(),
      accounts: new Set<string>(),
      transactions: new Set<string>(),
      setups: new Set<string>(),
      variants: new Set<string>(),
      tags: new Set<string>(),
      folders: new Set<string>(),
      instruments: new Set<string>(),
      reviews: new Set<string>(),
    };
    const deleted: SyncDeletedDto[] = [];
    let settingsChanged = false;
    for (const m of page) {
      if (TRADE_CHILDREN.has(m.entity)) {
        if (m.parent) ids.trades.add(m.parent);
        continue;
      }
      switch (m.entity) {
        case "trades": ids.trades.add(m.id); break;
        case "trading_accounts": ids.accounts.add(m.id); break;
        case "account_transactions":
          if (m.parent) ids.accounts.add(m.parent);
          if (m.gone) deleted.push({ type: "transaction", id: m.id });
          else ids.transactions.add(m.id);
          break;
        case "setups": ids.setups.add(m.id); break;
        case "setup_rules":
        case "setup_variants":
          if (m.parent) ids.setups.add(m.parent);
          break;
        case "variant_rule_changes": if (m.parent) ids.variants.add(m.parent); break;
        case "tags":
          if (m.gone) deleted.push({ type: "tag", id: m.id });
          else ids.tags.add(m.id);
          break;
        case "folders":
          if (m.gone) deleted.push({ type: "folder", id: m.id });
          else ids.folders.add(m.id);
          break;
        case "instruments": ids.instruments.add(m.id); break;
        case "daily_reviews": ids.reviews.add(m.id); break;
        case "user_settings": settingsChanged = true; break;
      }
    }

    const settingsRow = (await tx.select().from(userSettings).where(eq(userSettings.userId, userId)))[0]!;
    const timeZone = settingsRow.timezone;

    // ── Trades: live ones whole; deleted ones (soft or hard) by id ──
    const tradeRows = ids.trades.size
      ? await tx
          .select({ id: trades.id, accountId: trades.accountId, setupId: trades.setupId, openedAt: trades.openedAt, deletedAt: trades.deletedAt })
          .from(trades)
          .where(and(eq(trades.userId, userId), inArray(trades.id, [...ids.trades])))
      : [];
    const liveTrades = tradeRows.filter((t) => t.deletedAt == null);
    for (const id of ids.trades) if (!liveTrades.some((t) => t.id === id)) deleted.push({ type: "trade", id });
    // A trade's P&L moves its account's equity and its setup's results, and an edit can move it from
    // one account or setup to another, so every account and setup goes again (a user has few).
    // Its day's review counts it.
    const allParents = tradeRows.length > 0 || ids.trades.size > 0;
    const tradeDays = [...new Set(tradeRows.map((t) => tradingDay(t.openedAt, timeZone)))];

    if (ids.variants.size) {
      const owners = await tx.select({ setupId: setupVariants.setupId }).from(setupVariants).where(inArray(setupVariants.id, [...ids.variants]));
      for (const o of owners) ids.setups.add(o.setupId);
    }

    const [accountRows, transactionRows, setupRows, tagRows, folderRows, instrumentRows, reviewRows] = [
      allParents
        ? await tx.select().from(tradingAccounts).where(eq(tradingAccounts.userId, userId))
        : ids.accounts.size
          ? await tx.select().from(tradingAccounts).where(and(eq(tradingAccounts.userId, userId), inArray(tradingAccounts.id, [...ids.accounts])))
          : [],
      ids.transactions.size
        ? await tx.select().from(accountTransactions).where(and(eq(accountTransactions.userId, userId), inArray(accountTransactions.id, [...ids.transactions])))
        : [],
      allParents
        ? await tx.select().from(setups).where(eq(setups.userId, userId))
        : ids.setups.size
          ? await tx.select().from(setups).where(and(eq(setups.userId, userId), inArray(setups.id, [...ids.setups])))
          : [],
      ids.tags.size ? await tx.select().from(tags).where(and(eq(tags.userId, userId), inArray(tags.id, [...ids.tags]))) : [],
      // Folder counts follow the trades, so every folder goes again when a trade changed.
      ids.folders.size || allParents
        ? await tx
            .select()
            .from(folders)
            .where(and(eq(folders.userId, userId), allParents ? undefined : inArray(folders.id, [...ids.folders])))
        : [],
      await this.instrumentRows(tx, userId, ids.instruments, since),
      ids.reviews.size || tradeDays.length
        ? await tx
            .select()
            .from(dailyReviews)
            .where(
              and(
                eq(dailyReviews.userId, userId),
                sql`(${ids.reviews.size ? inArray(dailyReviews.id, [...ids.reviews]) : sql`false`} or ${tradeDays.length ? inArray(dailyReviews.date, tradeDays) : sql`false`})`,
              ),
            )
        : [],
    ] as const;
    for (const id of ids.setups) if (!setupRows.some((s) => s.id === id)) deleted.push({ type: "setup", id });
    for (const id of ids.accounts) if (!accountRows.some((a) => a.id === id)) deleted.push({ type: "account", id });
    for (const id of ids.instruments) if (!instrumentRows.rows.some((i) => i.id === id)) deleted.push({ type: "instrument", id });

    const seen = new Set<string>();
    return {
      cursor: encodeCursor([upTo, instrumentRows.stamp]),
      hasMore,
      trades: await this.reader.load(userId, liveTrades.map((t) => t.id), timeZone, tx),
      accounts: await accountDtos(tx, accountRows),
      transactions: transactionRows.map(transactionDto),
      setups: await this.playbook.load(setupRows, tx),
      tags: tagRows.map(tagDto),
      folders: await folderDtos(tx, userId, folderRows, timeZone),
      instruments: instrumentRows.rows.map(instrumentDto),
      settings: settingsChanged || since == null ? settingsDto(settingsRow) : null,
      reviews: await Promise.all(reviewRows.map((r) => reviewDto(tx, userId, r.date, r, timeZone))),
      deleted: deleted.filter((d) => {
        const key = `${d.type}:${d.id}`;
        if (seen.has(key)) return false;
        seen.add(key);
        return true;
      }),
    };
  }

  /** Changed and deleted rows after `after`, in number order. */
  private async markers(tx: Tx, userId: string, after: number, limit: number): Promise<Marker[]> {
    const parts = SOURCES.map(
      (s) =>
        sql`select ${s.table}::text as entity, ${sql.identifier(s.id)}::text as id, ${s.parent ? sql`${sql.identifier(s.parent)}::text` : sql`null::text`} as parent, sync_seq, false as gone from journal.${sql.identifier(s.table)} where user_id = ${userId} and sync_seq > ${after}`,
    );
    parts.push(
      sql`select entity, entity_id::text as id, parent_id::text as parent, sync_seq, true as gone from journal.sync_tombstones where user_id = ${userId} and sync_seq > ${after} and entity in (${sql.join(
        SOURCES.map((s) => sql`${s.table}`),
        sql`, `,
      )})`,
    );
    const result = await tx.execute<{ entity: Entity; id: string; parent: string | null; sync_seq: string; gone: boolean }>(
      sql`select * from (${sql.join(parts, sql` union all `)}) changed order by sync_seq limit ${limit}`,
    );
    return result.rows.map((r) => ({ entity: r.entity, id: r.id, parent: r.parent, seq: Number(r.sync_seq), gone: r.gone }));
  }

  /**
   * The user's changed instruments, plus every global row when the client has none yet or the global
   * list changed since (they change only by migration, and carry no user's numbers).
   */
  private async instrumentRows(tx: Tx, userId: string, ids: Set<string>, since: SyncCursor | null) {
    const [{ stamp }] = (await tx
      .select({ stamp: sql<string>`count(*)::text || ':' || coalesce(sum(${instruments.version}), 0)::text || ':' || coalesce(max(${instruments.updatedAt}), 'epoch')::text` })
      .from(instruments)
      .where(isNull(instruments.userId))) as [{ stamp: string }];
    const globals = since == null || since.g !== stamp;
    const own = ids.size ? await tx.select().from(instruments).where(and(eq(instruments.userId, userId), inArray(instruments.id, [...ids]))) : [];
    const global = globals ? await tx.select().from(instruments).where(isNull(instruments.userId)) : [];
    return { stamp, rows: [...global, ...own] };
  }
}
