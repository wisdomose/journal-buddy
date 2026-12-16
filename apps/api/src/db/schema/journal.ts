import { type SQL, sql } from "drizzle-orm";
import {
  type AnyPgColumn,
  bigint,
  bigserial,
  boolean,
  check,
  customType,
  date,
  index,
  integer,
  jsonb,
  numeric,
  pgSchema,
  primaryKey,
  smallint,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core";
import { v7 as uuidv7 } from "uuid";
import { DIRECTIONS, RISK_MODES, RULE_BREAK_KINDS, RULE_CHANGE_ACTIONS, RULE_KINDS, SESSIONS } from "../../calc/index.js";
import { user } from "./auth.js";

/**
 * Journal data (PLAN.md §6), in its own Postgres schema. Every row belongs to a user and goes with
 * them (cascade), except the global rows: fx_rates, and instruments with no user_id. Numbers that
 * are money, prices, sizes or rates are `numeric` and read as strings, never floats.
 */
export const journalSchema = pgSchema("journal");

// ── Enums ────────────────────────────────────────────────────────────────────────────────────────
// Values the calculation module also uses come from it, so the two can't drift.

export const dataSource = journalSchema.enum("data_source", ["manual", "csv", "bybit", "binance", "ctrader", "mt4", "mt5"]);
export const transactionKind = journalSchema.enum("transaction_kind", ["deposit", "withdrawal"]);
export const assetClass = journalSchema.enum("asset_class", ["fx", "metal", "index", "crypto"]);
export const riskMode = journalSchema.enum("risk_mode", RISK_MODES);
export const ruleKind = journalSchema.enum("rule_kind", RULE_KINDS);
export const variantStatus = journalSchema.enum("variant_status", ["main", "testing", "retired"]);
export const ruleChangeAction = journalSchema.enum("rule_change_action", RULE_CHANGE_ACTIONS);
export const tradeDirection = journalSchema.enum("trade_direction", DIRECTIONS);
export const tradeStatus = journalSchema.enum("trade_status", ["open", "closed"]);
export const tradingSession = journalSchema.enum("trading_session", SESSIONS);
export const ruleBreakKind = journalSchema.enum("rule_break_kind", RULE_BREAK_KINDS);
export const tagKind = journalSchema.enum("tag_kind", ["mood", "mistake"]);
export const screenshotStatus = journalSchema.enum("screenshot_status", ["pending", "ready"]);
export const tradeEventKind = journalSchema.enum("trade_event_kind", ["opened", "stop_moved", "partial", "closed", "note"]);
export const displayUnit = journalSchema.enum("display_unit", ["r", "money", "pips"]);
export const runStatus = journalSchema.enum("run_status", ["pending", "running", "succeeded", "failed"]);

// ── Column kinds ─────────────────────────────────────────────────────────────────────────────────

/**
 * Each kind of number's column size (PLAN.md §6). Request validation reads the same sizes
 * (common/validation.ts), so a value the API takes is stored exactly as sent.
 */
export const DECIMAL_COLUMNS = {
  /** Prices: up to 14 whole digits and 10 decimals (BTC to sub-cent coins). */
  price: { precision: 24, scale: 10 },
  /** Sizes in lots or units: 8 decimals covers crypto quantities. */
  quantity: { precision: 24, scale: 8 },
  /** Money in the account currency, stored rounded (half-even, 2 decimals). */
  money: { precision: 20, scale: 2 },
  /** Fees as entered or imported, before they meet the rounded P&L. */
  fee: { precision: 20, scale: 8 },
  /** Exchange rates: room for 10 significant digits from about 1e-6 to 1e14. */
  rate: { precision: 30, scale: 16 },
  /** R multiples, 2 decimals. */
  r: { precision: 12, scale: 2 },
  /** A risk setting: a percentage (0.5 = 0.5%) or an amount in the account currency. */
  riskValue: { precision: 20, scale: 8 },
  /** Leverage, 30 or 1.5. */
  leverage: { precision: 10, scale: 2 },
} as const;
export type DecimalColumn = keyof typeof DECIMAL_COLUMNS;

const decimal = (kind: DecimalColumn) => (name: string) => numeric(name, DECIMAL_COLUMNS[kind]);
const price = decimal("price");
const quantity = decimal("quantity");
const money = decimal("money");
const fee = decimal("fee");
const rate = decimal("rate");
const rMultiple = decimal("r");
const riskValue = decimal("riskValue");
/** A currency or asset code: USD, JPY, USDT, XAU. */
const currency = (name: string) => text(name);
const currencyCheck = (name: string, column: AnyPgColumn) => check(name, sql`${column} ~ '^[A-Z]{3,5}$'`);

const tsvector = customType<{ data: string }>({ dataType: () => "tsvector" });
/** English full-text search over the given text. Generated, so it is never out of date. */
const searchVector = (expression: SQL) => tsvector("search").generatedAlwaysAs(sql`to_tsvector('english'::regconfig, ${expression})`);

const id = () =>
  uuid("id")
    .primaryKey()
    .$defaultFn(() => uuidv7());
const owner = () =>
  uuid("user_id")
    .notNull()
    .references(() => user.id, { onDelete: "cascade" });
const timestamps = {
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  updatedAt: timestamp("updated_at", { withTimezone: true })
    .notNull()
    .defaultNow()
    .$onUpdate(() => new Date()),
};
/**
 * The user's change counter when the row was last written (PLAN.md §9, GET /sync). Set by a trigger
 * on every insert and update from `journal.sync_counters`, whose row lock is held until commit, so a
 * user's numbers are handed out in commit order and a reader never skips one. 0 on global rows.
 */
const syncSeq = () => bigint("sync_seq", { mode: "number" }).notNull().default(0);
/** Created/updated times, the optimistic-concurrency version sent as If-Match (PLAN.md §7), and the sync number. */
const audit = { ...timestamps, version: integer("version").notNull().default(1), syncSeq: syncSeq() };
/** GET /sync reads each table's rows of one user after a sync number. */
const syncIndex = (name: string, t: { userId: AnyPgColumn; syncSeq: AnyPgColumn }) => index(name).on(t.userId, t.syncSeq);

// ── Accounts ─────────────────────────────────────────────────────────────────────────────────────

export const tradingAccounts = journalSchema.table(
  "trading_accounts",
  {
    id: id(),
    userId: owner(),
    name: text("name").notNull(),
    broker: text("broker"),
    platform: text("platform"),
    accountCurrency: currency("account_currency").notNull(),
    source: dataSource("source").notNull().default("manual"),
    externalAccountId: text("external_account_id"),
    startingBalance: money("starting_balance").notNull().default("0"),
    archived: boolean("archived").notNull().default(false),
    ...audit,
  },
  (t) => [
    syncIndex("trading_accounts_sync_idx", t),
    index("trading_accounts_user_idx").on(t.userId),
    uniqueIndex("trading_accounts_external_uq")
      .on(t.userId, t.source, t.externalAccountId)
      .where(sql`${t.externalAccountId} is not null`),
    currencyCheck("trading_accounts_currency_ck", t.accountCurrency),
  ],
);

export const accountTransactions = journalSchema.table(
  "account_transactions",
  {
    id: id(),
    userId: owner(),
    accountId: uuid("account_id")
      .notNull()
      .references(() => tradingAccounts.id, { onDelete: "cascade" }),
    kind: transactionKind("kind").notNull(),
    amount: money("amount").notNull(),
    at: timestamp("at", { withTimezone: true }).notNull(),
    note: text("note"),
    ...audit,
  },
  (t) => [
    syncIndex("account_transactions_sync_idx", t),
    index("account_transactions_account_at_idx").on(t.accountId, t.at), check("account_transactions_amount_ck", sql`${t.amount} > 0`)],
);

// ── Instruments and rates ────────────────────────────────────────────────────────────────────────

/**
 * Global rows (user_id null) are the seed; a user's row with the same symbol shadows the global one
 * for that user. base_ccy is null for indices.
 */
export const instruments = journalSchema.table(
  "instruments",
  {
    id: id(),
    userId: uuid("user_id").references(() => user.id, { onDelete: "cascade" }),
    symbol: text("symbol").notNull(),
    assetClass: assetClass("asset_class").notNull(),
    baseCcy: currency("base_ccy"),
    quoteCcy: currency("quote_ccy").notNull(),
    pipSize: price("pip_size").notNull(),
    contractSize: quantity("contract_size").notNull(),
    sizeStep: quantity("size_step").notNull(),
    pricePrecision: smallint("price_precision").notNull(),
    /** Seed values are conventional; the owner checks them against their broker. */
    needsBrokerCheck: boolean("needs_broker_check").notNull().default(false),
    ...audit,
  },
  (t) => [
    syncIndex("instruments_sync_idx", t),
    uniqueIndex("instruments_global_symbol_uq")
      .on(t.symbol)
      .where(sql`${t.userId} is null`),
    uniqueIndex("instruments_user_symbol_uq")
      .on(t.userId, t.symbol)
      .where(sql`${t.userId} is not null`),
    check(
      "instruments_specs_ck",
      sql`${t.pipSize} > 0 and ${t.contractSize} > 0 and ${t.sizeStep} > 0 and ${t.pricePrecision} between 0 and 10`,
    ),
    currencyCheck("instruments_base_ck", t.baseCcy),
    currencyCheck("instruments_quote_ck", t.quoteCcy),
  ],
);

/** 1 `base` = `rate` `quote` on `date`. Global, written by the daily Frankfurter job. */
export const fxRates = journalSchema.table(
  "fx_rates",
  {
    id: id(),
    date: date("date").notNull(),
    base: currency("base").notNull(),
    quote: currency("quote").notNull(),
    rate: rate("rate").notNull(),
    ...timestamps,
  },
  (t) => [
    uniqueIndex("fx_rates_pair_date_uq").on(t.base, t.quote, t.date),
    index("fx_rates_date_idx").on(t.date),
    check("fx_rates_rate_ck", sql`${t.rate} > 0`),
  ],
);

// ── Setups, rules and variants ───────────────────────────────────────────────────────────────────

/** The five limit columns; on a variant each may be null, meaning "use the setup's". */
const limitColumns = () => ({
  riskMode: riskMode("risk_mode"),
  riskValue: riskValue("risk_value"),
  dailyLossStopR: rMultiple("daily_loss_stop_r"),
  maxTradesPerDay: integer("max_trades_per_day"),
  cooloffMinutes: integer("cooloff_minutes"),
});
const limitsCheck = (
  name: string,
  t: { riskValue: AnyPgColumn; dailyLossStopR: AnyPgColumn; maxTradesPerDay: AnyPgColumn; cooloffMinutes: AnyPgColumn },
) =>
  check(
    name,
    sql`(${t.riskValue} is null or ${t.riskValue} > 0) and (${t.dailyLossStopR} is null or ${t.dailyLossStopR} > 0) and (${t.maxTradesPerDay} is null or ${t.maxTradesPerDay} > 0) and (${t.cooloffMinutes} is null or ${t.cooloffMinutes} > 0)`,
  );

export const setups = journalSchema.table(
  "setups",
  {
    id: id(),
    userId: owner(),
    name: text("name").notNull(),
    description: text("description"),
    sessions: tradingSession("sessions").array().notNull().default(sql`'{}'`),
    instrumentIds: uuid("instrument_ids").array().notNull().default(sql`'{}'`),
    archived: boolean("archived").notNull().default(false),
    ...limitColumns(),
    // A setup always has a risk per trade; its other limits are optional.
    riskMode: riskMode("risk_mode").notNull(),
    riskValue: riskValue("risk_value").notNull(),
    ...audit,
  },
  (t) => [
    syncIndex("setups_sync_idx", t),
    index("setups_user_idx").on(t.userId), limitsCheck("setups_limits_ck", t)],
);

/** The Base variant's rules. */
export const setupRules = journalSchema.table(
  "setup_rules",
  {
    id: id(),
    userId: owner(),
    setupId: uuid("setup_id")
      .notNull()
      .references(() => setups.id, { onDelete: "cascade" }),
    kind: ruleKind("kind").notNull(),
    text: text("text").notNull(),
    position: integer("position").notNull(),
    /** A rule trades were checked against is archived instead of deleted; it leaves the effective rules. */
    archived: boolean("archived").notNull().default(false),
    ...audit,
  },
  (t) => [
    syncIndex("setup_rules_sync_idx", t),
    index("setup_rules_setup_idx").on(t.setupId, t.position)],
);

export const setupVariants = journalSchema.table(
  "setup_variants",
  {
    id: id(),
    userId: owner(),
    setupId: uuid("setup_id")
      .notNull()
      .references(() => setups.id, { onDelete: "cascade" }),
    key: text("key").notNull(),
    name: text("name").notNull(),
    parentVariantId: uuid("parent_variant_id").references((): AnyPgColumn => setupVariants.id, { onDelete: "set null" }),
    status: variantStatus("status").notNull(),
    decideAfterTrades: integer("decide_after_trades").notNull().default(20),
    ...limitColumns(),
    ...audit,
  },
  (t) => [
    syncIndex("setup_variants_sync_idx", t),
    uniqueIndex("setup_variants_key_uq").on(t.setupId, t.key),
    // Exactly one main variant per setup: the index allows at most one, the API keeps at least one.
    uniqueIndex("setup_variants_one_main_uq")
      .on(t.setupId)
      .where(sql`${t.status} = 'main'`),
    limitsCheck("setup_variants_limits_ck", t),
    check("setup_variants_risk_pair_ck", sql`(${t.riskMode} is null) = (${t.riskValue} is null)`),
    check("setup_variants_decide_after_ck", sql`${t.decideAfterTrades} > 0`),
  ],
);

/**
 * A variant's changes to the Base rules: replace or remove a Base rule (setup_rule_id set), or add
 * one (setup_rule_id null; kind, text and position required). One change per Base rule per variant.
 */
export const variantRuleChanges = journalSchema.table(
  "variant_rule_changes",
  {
    id: id(),
    userId: owner(),
    variantId: uuid("variant_id")
      .notNull()
      .references(() => setupVariants.id, { onDelete: "cascade" }),
    setupRuleId: uuid("setup_rule_id").references(() => setupRules.id, { onDelete: "cascade" }),
    action: ruleChangeAction("action").notNull(),
    /** For add: required. For replace: null keeps the Base rule's kind. */
    kind: ruleKind("kind"),
    text: text("text"),
    /** For add: required. For replace: null keeps the Base rule's position. */
    position: integer("position"),
    /** A change trades were checked against is archived instead of deleted; it no longer applies. */
    archived: boolean("archived").notNull().default(false),
    ...audit,
  },
  (t) => [
    syncIndex("variant_rule_changes_sync_idx", t),
    index("variant_rule_changes_variant_idx").on(t.variantId),
    uniqueIndex("variant_rule_changes_rule_uq")
      .on(t.variantId, t.setupRuleId)
      .where(sql`${t.setupRuleId} is not null and not ${t.archived}`),
    check(
      "variant_rule_changes_shape_ck",
      sql`case ${t.action} when 'add' then ${t.setupRuleId} is null and ${t.kind} is not null and ${t.text} is not null and ${t.position} is not null when 'replace' then ${t.setupRuleId} is not null and ${t.text} is not null else ${t.setupRuleId} is not null end`,
    ),
  ],
);

/** Saved Compare views: 2–4 items of {setup_id, variant_id or null for all variants}. */
export const comparisons = journalSchema.table(
  "comparisons",
  {
    id: id(),
    userId: owner(),
    name: text("name").notNull(),
    items: jsonb("items").$type<{ setup_id: string; variant_id: string | null }[]>().notNull(),
    periodFrom: date("period_from"),
    periodTo: date("period_to"),
    ...audit,
  },
  (t) => [
    syncIndex("comparisons_sync_idx", t),
    index("comparisons_user_idx").on(t.userId),
    check("comparisons_items_ck", sql`jsonb_typeof(${t.items}) = 'array' and jsonb_array_length(${t.items}) between 2 and 4`),
  ],
);

// ── Trades ───────────────────────────────────────────────────────────────────────────────────────

export const trades = journalSchema.table(
  "trades",
  {
    /** Generated by the client (the offline queue PUTs by id), or here for server-made trades. */
    id: id(),
    userId: owner(),
    /**
     * No cascade, by design: a trade never disappears as a side effect. Deleting an account (the
     * account-deletion job, PLAN.md §7) must remove its trades first, or Postgres refuses the delete.
     */
    accountId: uuid("account_id")
      .notNull()
      .references(() => tradingAccounts.id),
    instrumentId: uuid("instrument_id")
      .notNull()
      .references(() => instruments.id),
    setupId: uuid("setup_id").references(() => setups.id),
    /** The setup's main variant unless another is picked. */
    variantId: uuid("variant_id").references(() => setupVariants.id),
    direction: tradeDirection("direction").notNull(),
    entryPrice: price("entry_price").notNull(),
    /** The stop now; it may have been moved since the trade opened. */
    stopPrice: price("stop_price"),
    /** The stop first set on the trade. R is measured against this one (PLAN.md §5). */
    stopPriceInitial: price("stop_price_initial"),
    targetPrice: price("target_price"),
    /** Size-weighted average of the exits once closed. */
    exitPrice: price("exit_price"),
    size: quantity("size").notNull(),
    /**
     * The instrument's specs as the trade uses them (PLAN.md §6): copied from the instrument when the
     * trade is logged or moved to another instrument, and never changed by editing the instrument, so
     * an old trade's numbers stay what they were.
     */
    pipSize: price("pip_size").notNull(),
    contractSize: quantity("contract_size").notNull(),
    sizeStep: quantity("size_step").notNull(),
    pricePrecision: smallint("price_precision").notNull(),
    baseCcy: currency("base_ccy"),
    quoteCcy: currency("quote_ccy").notNull(),
    openedAt: timestamp("opened_at", { withTimezone: true }).notNull(),
    closedAt: timestamp("closed_at", { withTimezone: true }),
    status: tradeStatus("status").notNull().default("open"),
    commission: fee("commission").notNull().default("0"),
    swapFunding: fee("swap_funding").notNull().default("0"),
    leverage: decimal("leverage")("leverage"),
    /** Quote currency → account currency, 10 significant digits, chosen once and kept (PLAN.md §5). */
    fxRateUsed: rate("fx_rate_used"),
    session: tradingSession("session"),
    riskMode: riskMode("risk_mode"),
    riskValue: riskValue("risk_value"),
    riskAmount: money("risk_amount"),
    plannedR: rMultiple("planned_r"),
    realizedR: rMultiple("realized_r"),
    grossPnl: money("gross_pnl"),
    netPnl: money("net_pnl"),
    /** The broker's own P&L on an imported trade; when set, it is the net P&L. */
    brokerPnl: money("broker_pnl"),
    /**
     * Which rules the trade breaks (PLAN.md §5), recomputed by the API whenever this trade or another
     * trade of its setup, account and trading day changes. Empty: none, or no setup.
     */
    ruleBreaks: ruleBreakKind("rule_breaks").array().notNull().default(sql`'{}'`),
    notes: text("notes"),
    source: dataSource("source").notNull().default("manual"),
    externalId: text("external_id"),
    /**
     * The CSV import that made the trade (PLAN.md §7). Undoing that import deletes its trades and
     * clears their external ids, so the file can be imported again. Set null if the import row goes.
     */
    importId: uuid("import_id").references((): AnyPgColumn => importJobs.id, { onDelete: "set null" }),
    clientUpdatedAt: timestamp("client_updated_at", { withTimezone: true }),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
    search: searchVector(sql`coalesce("notes", '')`),
    ...audit,
  },
  (t) => [
    syncIndex("trades_sync_idx", t),
    uniqueIndex("trades_external_uq")
      .on(t.accountId, t.externalId)
      .where(sql`${t.externalId} is not null`),
    // The list filters (PLAN.md §7), newest first, live trades only.
    index("trades_user_opened_idx")
      .on(t.userId, t.openedAt.desc(), t.id.desc())
      .where(sql`${t.deletedAt} is null`),
    index("trades_account_opened_idx")
      .on(t.userId, t.accountId, t.openedAt.desc())
      .where(sql`${t.deletedAt} is null`),
    index("trades_instrument_opened_idx")
      .on(t.userId, t.instrumentId, t.openedAt.desc())
      .where(sql`${t.deletedAt} is null`),
    index("trades_setup_opened_idx")
      .on(t.userId, t.setupId, t.openedAt.desc())
      .where(sql`${t.deletedAt} is null`),
    index("trades_session_opened_idx")
      .on(t.userId, t.session, t.openedAt.desc())
      .where(sql`${t.deletedAt} is null`),
    index("trades_status_opened_idx")
      .on(t.userId, t.status, t.openedAt.desc())
      .where(sql`${t.deletedAt} is null`),
    index("trades_search_idx").using("gin", t.search),
    index("trades_import_idx")
      .on(t.importId)
      .where(sql`${t.importId} is not null`),
    check("trades_size_ck", sql`${t.size} > 0 and ${t.entryPrice} > 0`),
    check("trades_closed_ck", sql`${t.status} = 'open' or (${t.closedAt} is not null and ${t.exitPrice} is not null)`),
    check("trades_variant_needs_setup_ck", sql`${t.variantId} is null or ${t.setupId} is not null`),
    check("trades_stops_ck", sql`(${t.stopPrice} is null) = (${t.stopPriceInitial} is null)`),
    check("trades_risk_pair_ck", sql`(${t.riskMode} is null) = (${t.riskValue} is null)`),
  ],
);

export const tradeExits = journalSchema.table(
  "trade_exits",
  {
    id: id(),
    userId: owner(),
    tradeId: uuid("trade_id")
      .notNull()
      .references(() => trades.id, { onDelete: "cascade" }),
    price: price("price").notNull(),
    size: quantity("size").notNull(),
    at: timestamp("at", { withTimezone: true }).notNull(),
    ...audit,
  },
  (t) => [
    syncIndex("trade_exits_sync_idx", t),
    index("trade_exits_trade_idx").on(t.tradeId, t.at), check("trade_exits_size_ck", sql`${t.size} > 0 and ${t.price} > 0`)],
);

/**
 * Each check is against one EFFECTIVE rule of the trade's variant: a Base rule as it is
 * (setup_rule_id) or a variant change, added or replacing (variant_rule_change_id); exactly one is
 * set. The rule's kind and wording are snapshotted, so editing a rule never rewrites history. A rule
 * with checks on it can't be deleted while those trades exist.
 */
export const tradeRuleChecks = journalSchema.table(
  "trade_rule_checks",
  {
    id: id(),
    userId: owner(),
    tradeId: uuid("trade_id")
      .notNull()
      .references(() => trades.id, { onDelete: "cascade" }),
    setupRuleId: uuid("setup_rule_id").references(() => setupRules.id),
    variantRuleChangeId: uuid("variant_rule_change_id").references(() => variantRuleChanges.id),
    ruleKind: ruleKind("rule_kind").notNull(),
    ruleText: text("rule_text").notNull(),
    followed: boolean("followed").notNull(),
    ...audit,
  },
  (t) => [
    syncIndex("trade_rule_checks_sync_idx", t),
    check("trade_rule_checks_one_rule_ck", sql`num_nonnulls(${t.setupRuleId}, ${t.variantRuleChangeId}) = 1`),
    uniqueIndex("trade_rule_checks_rule_uq")
      .on(t.tradeId, t.setupRuleId)
      .where(sql`${t.setupRuleId} is not null`),
    uniqueIndex("trade_rule_checks_change_uq")
      .on(t.tradeId, t.variantRuleChangeId)
      .where(sql`${t.variantRuleChangeId} is not null`),
    index("trade_rule_checks_setup_rule_idx").on(t.setupRuleId),
    index("trade_rule_checks_change_idx").on(t.variantRuleChangeId),
  ],
);

// ── Tags, screenshots, events ────────────────────────────────────────────────────────────────────

export const tags = journalSchema.table(
  "tags",
  {
    id: id(),
    userId: owner(),
    kind: tagKind("kind").notNull(),
    name: text("name").notNull(),
    position: integer("position").notNull().default(0),
    ...audit,
  },
  (t) => [
    syncIndex("tags_sync_idx", t),
    uniqueIndex("tags_name_uq").on(t.userId, t.kind, t.name)],
);

export const tradeTags = journalSchema.table(
  "trade_tags",
  {
    userId: owner(),
    tradeId: uuid("trade_id")
      .notNull()
      .references(() => trades.id, { onDelete: "cascade" }),
    tagId: uuid("tag_id")
      .notNull()
      .references(() => tags.id, { onDelete: "cascade" }),
    ...audit,
  },
  (t) => [
    syncIndex("trade_tags_sync_idx", t),
    primaryKey({ name: "trade_tags_pk", columns: [t.tradeId, t.tagId] }), index("trade_tags_tag_idx").on(t.tagId)],
);

export const tradeScreenshots = journalSchema.table(
  "trade_screenshots",
  {
    id: id(),
    userId: owner(),
    tradeId: uuid("trade_id")
      .notNull()
      .references(() => trades.id, { onDelete: "cascade" }),
    objectKey: text("object_key").notNull(),
    contentType: text("content_type").notNull(),
    bytes: integer("bytes").notNull(),
    width: integer("width"),
    height: integer("height"),
    timeframeLabel: text("timeframe_label"),
    position: integer("position").notNull().default(0),
    status: screenshotStatus("status").notNull().default("pending"),
    ...audit,
  },
  (t) => [
    syncIndex("trade_screenshots_sync_idx", t),
    uniqueIndex("trade_screenshots_object_key_uq").on(t.objectKey),
    index("trade_screenshots_trade_idx").on(t.tradeId, t.position),
    // The cleanup job looks for uploads still pending after 24 hours.
    index("trade_screenshots_pending_idx")
      .on(t.createdAt)
      .where(sql`${t.status} = 'pending'`),
    check("trade_screenshots_bytes_ck", sql`${t.bytes} > 0 and ${t.bytes} <= 10485760`),
  ],
);

export const tradeEvents = journalSchema.table(
  "trade_events",
  {
    id: id(),
    userId: owner(),
    tradeId: uuid("trade_id")
      .notNull()
      .references(() => trades.id, { onDelete: "cascade" }),
    at: timestamp("at", { withTimezone: true }).notNull(),
    kind: tradeEventKind("kind").notNull(),
    data: jsonb("data").notNull().default(sql`'{}'::jsonb`),
    ...audit,
  },
  (t) => [
    syncIndex("trade_events_sync_idx", t),
    index("trade_events_trade_idx").on(t.tradeId, t.at)],
);

// ── Reviews, folders, settings, reports, imports ─────────────────────────────────────────────────

export const dailyReviews = journalSchema.table(
  "daily_reviews",
  {
    id: id(),
    userId: owner(),
    date: date("date").notNull(),
    planBias: text("plan_bias"),
    planNews: text("plan_news"),
    planLimits: text("plan_limits"),
    wentWell: text("went_well"),
    wentWrong: text("went_wrong"),
    doDifferently: text("do_differently"),
    /** 1–5 each. */
    sleep: smallint("sleep"),
    focus: smallint("focus"),
    patience: smallint("patience"),
    reviewedAt: timestamp("reviewed_at", { withTimezone: true }),
    /** When the phone last changed the review; the same value sent again is a replay (PLAN.md §7). */
    clientUpdatedAt: timestamp("client_updated_at", { withTimezone: true }),
    // concat_ws isn't immutable, so a generated column can't use it; || with coalesce is.
    search: searchVector(
      sql.raw(
        ["plan_bias", "plan_news", "plan_limits", "went_well", "went_wrong", "do_differently"]
          .map((column) => `coalesce("${column}", '')`)
          .join(" || ' ' || "),
      ),
    ),
    ...audit,
  },
  (t) => [
    syncIndex("daily_reviews_sync_idx", t),
    uniqueIndex("daily_reviews_date_uq").on(t.userId, t.date),
    index("daily_reviews_search_idx").using("gin", t.search),
    check(
      "daily_reviews_scores_ck",
      sql`(${t.sleep} is null or ${t.sleep} between 1 and 5) and (${t.focus} is null or ${t.focus} between 1 and 5) and (${t.patience} is null or ${t.patience} between 1 and 5)`,
    ),
  ],
);

export const folders = journalSchema.table(
  "folders",
  {
    id: id(),
    userId: owner(),
    name: text("name").notNull(),
    /** {account_ids, sessions, setup_ids, instrument_ids, tag_ids, result} */
    filter: jsonb("filter").notNull().default(sql`'{}'::jsonb`),
    position: integer("position").notNull().default(0),
    ...audit,
  },
  (t) => [
    syncIndex("folders_sync_idx", t),
    index("folders_user_idx").on(t.userId, t.position)],
);

/** One row per user, keyed by the user. */
export const userSettings = journalSchema.table(
  "user_settings",
  {
    userId: uuid("user_id")
      .primaryKey()
      .references(() => user.id, { onDelete: "cascade" }),
    /** IANA zone name; the trading day starts at midnight here. */
    timezone: text("timezone").notNull().default("Africa/Lagos"),
    displayUnit: displayUnit("display_unit").notNull().default("r"),
    baseCurrency: currency("base_currency").notNull().default("USD"),
    /** Whether last month's report is made on the 1st (the user's time zone) by the monthly job. */
    monthlyReports: boolean("monthly_reports").notNull().default(true),
    ...audit,
  },
  (t) => [
    syncIndex("user_settings_sync_idx", t),
    currencyCheck("user_settings_base_currency_ck", t.baseCurrency)],
);

export const reports = journalSchema.table(
  "reports",
  {
    id: id(),
    userId: owner(),
    name: text("name").notNull(),
    periodStart: date("period_start").notNull(),
    periodEnd: date("period_end").notNull(),
    accountIds: uuid("account_ids").array().notNull().default(sql`'{}'`),
    include: jsonb("include").notNull().default(sql`'{}'::jsonb`),
    snapshot: jsonb("snapshot"),
    auto: boolean("auto").notNull().default(false),
    ...audit,
  },
  (t) => [
    syncIndex("reports_sync_idx", t),
    index("reports_user_period_idx").on(t.userId, t.periodStart.desc()),
    // One monthly report per month from the job, however often it runs.
    uniqueIndex("reports_auto_month_uq")
      .on(t.userId, t.periodStart)
      .where(sql`${t.auto}`),
    check("reports_period_ck", sql`${t.periodEnd} >= ${t.periodStart}`),
  ],
);

export const syncRuns = journalSchema.table(
  "sync_runs",
  {
    id: id(),
    userId: owner(),
    accountId: uuid("account_id")
      .notNull()
      .references(() => tradingAccounts.id, { onDelete: "cascade" }),
    startedAt: timestamp("started_at", { withTimezone: true }).notNull().defaultNow(),
    finishedAt: timestamp("finished_at", { withTimezone: true }),
    status: runStatus("status").notNull().default("running"),
    imported: integer("imported").notNull().default(0),
    skipped: integer("skipped").notNull().default(0),
    error: text("error"),
    ...audit,
  },
  (t) => [
    syncIndex("sync_runs_sync_idx", t),
    index("sync_runs_account_idx").on(t.accountId, t.startedAt.desc())],
);

export const importJobs = journalSchema.table(
  "import_jobs",
  {
    id: id(),
    userId: owner(),
    /** The account the CSV's trades go into. */
    accountId: uuid("account_id")
      .notNull()
      .references(() => tradingAccounts.id, { onDelete: "cascade" }),
    objectKey: text("object_key").notNull(),
    /** The built-in column mapping the file follows (mt4, mt5, ctrader, bybit, binance) or custom. */
    preset: text("preset").notNull().default("custom"),
    fileName: text("file_name"),
    /** The size the upload was signed for. */
    bytes: integer("bytes").notNull().default(0),
    mapping: jsonb("mapping").notNull(),
    status: runStatus("status").notNull().default("pending"),
    /** Data rows read from the file. */
    rows: integer("rows").notNull().default(0),
    imported: integer("imported").notNull().default(0),
    /** Rows not imported: duplicates plus failed. */
    skipped: integer("skipped").notNull().default(0),
    /** Rows whose external id the account already has. */
    duplicates: integer("duplicates").notNull().default(0),
    /** Rows that could not be read or were refused. */
    failed: integer("failed").notNull().default(0),
    /** Per row: {row, code, detail}; the first 500. */
    errors: jsonb("errors").notNull().default(sql`'[]'::jsonb`),
    error: text("error"),
    syncRunId: uuid("sync_run_id").references(() => syncRuns.id, { onDelete: "set null" }),
    startedAt: timestamp("started_at", { withTimezone: true }),
    finishedAt: timestamp("finished_at", { withTimezone: true }),
    /** Set by POST /imports/{id}/undo: the import's trades are deleted and their ids freed. */
    undoneAt: timestamp("undone_at", { withTimezone: true }),
    ...audit,
  },
  (t) => [
    syncIndex("import_jobs_sync_idx", t),
    index("import_jobs_user_idx").on(t.userId, t.createdAt.desc()),
    // The sweeps (PLAN.md §7): pending uploads left a day, runs stuck for half an hour.
    index("import_jobs_status_idx").on(t.status, t.createdAt)],
);

// ── Sync and account deletion ────────────────────────────────────────────────────────────────────

/**
 * Each user's change counter (PLAN.md §9). Every insert or update of a user's row takes the next
 * number from here (a trigger, `journal.next_sync_seq`). No foreign key: the deletion cascade writes
 * here while the user row goes, and the account-deletion job removes the row afterwards.
 */
export const syncCounters = journalSchema.table("sync_counters", {
  userId: uuid("user_id").primaryKey(),
  seq: bigint("seq", { mode: "number" }).notNull().default(0),
});

/**
 * One row per hard-deleted row of a user (a trigger on every table that has a sync number), so GET
 * /sync can say what went. `entity` is the table name; `parent_id` the trade, account, setup or
 * variant it belonged to. No foreign key, for the same reason as sync_counters.
 */
export const syncTombstones = journalSchema.table(
  "sync_tombstones",
  {
    id: bigserial("id", { mode: "number" }).primaryKey(),
    userId: uuid("user_id").notNull(),
    entity: text("entity").notNull(),
    entityId: uuid("entity_id").notNull(),
    parentId: uuid("parent_id"),
    syncSeq: bigint("sync_seq", { mode: "number" }).notNull(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [index("sync_tombstones_user_seq_idx").on(t.userId, t.syncSeq)],
);

/**
 * A user whose account is being deleted (DELETE /me, PLAN.md §4). While the row exists Better Auth
 * refuses to create a session for them and no new uploads are signed; it goes with the user.
 */
export const accountDeletions = journalSchema.table("account_deletions", {
  userId: uuid("user_id")
    .primaryKey()
    .references(() => user.id, { onDelete: "cascade" }),
  requestedAt: timestamp("requested_at", { withTimezone: true }).notNull().defaultNow(),
});
