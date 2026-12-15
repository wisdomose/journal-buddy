CREATE TABLE "journal"."account_deletions" (
	"user_id" uuid PRIMARY KEY NOT NULL,
	"requested_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "journal"."sync_counters" (
	"user_id" uuid PRIMARY KEY NOT NULL,
	"seq" bigint DEFAULT 0 NOT NULL
);
--> statement-breakpoint
CREATE TABLE "journal"."sync_tombstones" (
	"id" bigserial PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"entity" text NOT NULL,
	"entity_id" uuid NOT NULL,
	"parent_id" uuid,
	"sync_seq" bigint NOT NULL,
	"deleted_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
ALTER TABLE "journal"."account_transactions" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."comparisons" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."daily_reviews" ADD COLUMN "client_updated_at" timestamp with time zone;--> statement-breakpoint
ALTER TABLE "journal"."daily_reviews" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."folders" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."instruments" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."reports" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."setup_rules" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."setup_variants" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."setups" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."sync_runs" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."tags" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trade_events" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trade_exits" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trade_rule_checks" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trade_screenshots" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trade_tags" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "pip_size" numeric(24, 10);--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "contract_size" numeric(24, 8);--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "size_step" numeric(24, 8);--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "price_precision" smallint;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "base_ccy" text;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "quote_ccy" text;--> statement-breakpoint
-- Trades logged before this migration take their instrument's specs as they are now.
UPDATE "journal"."trades" t SET "pip_size" = i."pip_size", "contract_size" = i."contract_size", "size_step" = i."size_step", "price_precision" = i."price_precision", "base_ccy" = i."base_ccy", "quote_ccy" = i."quote_ccy" FROM "journal"."instruments" i WHERE i."id" = t."instrument_id";--> statement-breakpoint
ALTER TABLE "journal"."trades" ALTER COLUMN "pip_size" SET NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trades" ALTER COLUMN "contract_size" SET NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trades" ALTER COLUMN "size_step" SET NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trades" ALTER COLUMN "price_precision" SET NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trades" ALTER COLUMN "quote_ccy" SET NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trading_accounts" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."user_settings" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."variant_rule_changes" ADD COLUMN "sync_seq" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."account_deletions" ADD CONSTRAINT "account_deletions_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "sync_tombstones_user_seq_idx" ON "journal"."sync_tombstones" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "account_transactions_sync_idx" ON "journal"."account_transactions" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "comparisons_sync_idx" ON "journal"."comparisons" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "daily_reviews_sync_idx" ON "journal"."daily_reviews" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "folders_sync_idx" ON "journal"."folders" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "import_jobs_sync_idx" ON "journal"."import_jobs" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "instruments_sync_idx" ON "journal"."instruments" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "reports_sync_idx" ON "journal"."reports" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "setup_rules_sync_idx" ON "journal"."setup_rules" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "setup_variants_sync_idx" ON "journal"."setup_variants" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "setups_sync_idx" ON "journal"."setups" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "sync_runs_sync_idx" ON "journal"."sync_runs" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "tags_sync_idx" ON "journal"."tags" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "trade_events_sync_idx" ON "journal"."trade_events" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "trade_exits_sync_idx" ON "journal"."trade_exits" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "trade_rule_checks_sync_idx" ON "journal"."trade_rule_checks" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "trade_screenshots_sync_idx" ON "journal"."trade_screenshots" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "trade_tags_sync_idx" ON "journal"."trade_tags" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "trades_sync_idx" ON "journal"."trades" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "trading_accounts_sync_idx" ON "journal"."trading_accounts" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "user_settings_sync_idx" ON "journal"."user_settings" USING btree ("user_id","sync_seq");--> statement-breakpoint
CREATE INDEX "variant_rule_changes_sync_idx" ON "journal"."variant_rule_changes" USING btree ("user_id","sync_seq");--> statement-breakpoint

-- ── Sync numbers (PLAN.md §9) ──
-- Every write of a user's row takes the next number of that user's counter. The counter row stays
-- locked until the transaction commits, so a user's numbers become visible in order: a reader that
-- sees number N has seen every number below it.
CREATE FUNCTION "journal"."next_sync_seq"(uid uuid) RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE seq_value bigint;
BEGIN
  IF uid IS NULL THEN RETURN 0; END IF;
  INSERT INTO "journal"."sync_counters" AS c ("user_id", "seq") VALUES (uid, 1)
  ON CONFLICT ("user_id") DO UPDATE SET "seq" = c."seq" + 1
  RETURNING c."seq" INTO seq_value;
  RETURN seq_value;
END $$;--> statement-breakpoint
CREATE FUNCTION "journal"."stamp_sync_seq"() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  NEW."sync_seq" := "journal"."next_sync_seq"(NEW."user_id");
  RETURN NEW;
END $$;--> statement-breakpoint
-- A hard delete leaves a tombstone: the table, the row's id (TG_ARGV[0]) and its parent (TG_ARGV[1]).
CREATE FUNCTION "journal"."record_tombstone"() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE old_row jsonb := to_jsonb(OLD);
BEGIN
  IF OLD."user_id" IS NOT NULL THEN
    INSERT INTO "journal"."sync_tombstones" ("user_id", "entity", "entity_id", "parent_id", "sync_seq")
    VALUES (
      OLD."user_id",
      TG_TABLE_NAME,
      (old_row ->> TG_ARGV[0])::uuid,
      CASE WHEN TG_NARGS > 1 THEN (old_row ->> TG_ARGV[1])::uuid END,
      "journal"."next_sync_seq"(OLD."user_id")
    );
  END IF;
  RETURN OLD;
END $$;--> statement-breakpoint
-- A trade's response carries names from the rows it points at; renaming one re-sends its trades.
CREATE FUNCTION "journal"."touch_trades"() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  EXECUTE format('UPDATE "journal"."trades" SET "sync_seq" = 0 WHERE %I = $1', TG_ARGV[0]) USING NEW."id";
  RETURN NULL;
END $$;--> statement-breakpoint
-- A trade's tags carry their names too: renaming a tag re-sends the trades that wear it.
CREATE FUNCTION "journal"."touch_tag_uses"() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  UPDATE "journal"."trade_tags" SET "sync_seq" = 0 WHERE "tag_id" = NEW."id";
  RETURN NULL;
END $$;--> statement-breakpoint
CREATE TRIGGER "trading_accounts_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."trading_accounts" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "trading_accounts_tombstone" AFTER DELETE ON "journal"."trading_accounts" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "account_transactions_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."account_transactions" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "account_transactions_tombstone" AFTER DELETE ON "journal"."account_transactions" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'account_id');--> statement-breakpoint
CREATE TRIGGER "instruments_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."instruments" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "instruments_tombstone" AFTER DELETE ON "journal"."instruments" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "setups_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."setups" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "setups_tombstone" AFTER DELETE ON "journal"."setups" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "setup_rules_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."setup_rules" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "setup_rules_tombstone" AFTER DELETE ON "journal"."setup_rules" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'setup_id');--> statement-breakpoint
CREATE TRIGGER "setup_variants_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."setup_variants" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "setup_variants_tombstone" AFTER DELETE ON "journal"."setup_variants" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'setup_id');--> statement-breakpoint
CREATE TRIGGER "variant_rule_changes_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."variant_rule_changes" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "variant_rule_changes_tombstone" AFTER DELETE ON "journal"."variant_rule_changes" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'variant_id');--> statement-breakpoint
CREATE TRIGGER "comparisons_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."comparisons" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "comparisons_tombstone" AFTER DELETE ON "journal"."comparisons" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "trades_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."trades" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "trades_tombstone" AFTER DELETE ON "journal"."trades" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "trade_exits_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."trade_exits" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "trade_exits_tombstone" AFTER DELETE ON "journal"."trade_exits" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'trade_id');--> statement-breakpoint
CREATE TRIGGER "trade_rule_checks_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."trade_rule_checks" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "trade_rule_checks_tombstone" AFTER DELETE ON "journal"."trade_rule_checks" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'trade_id');--> statement-breakpoint
CREATE TRIGGER "tags_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."tags" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "tags_tombstone" AFTER DELETE ON "journal"."tags" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "trade_tags_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."trade_tags" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "trade_tags_tombstone" AFTER DELETE ON "journal"."trade_tags" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('tag_id', 'trade_id');--> statement-breakpoint
CREATE TRIGGER "trade_screenshots_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."trade_screenshots" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "trade_screenshots_tombstone" AFTER DELETE ON "journal"."trade_screenshots" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'trade_id');--> statement-breakpoint
CREATE TRIGGER "trade_events_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."trade_events" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "trade_events_tombstone" AFTER DELETE ON "journal"."trade_events" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'trade_id');--> statement-breakpoint
CREATE TRIGGER "daily_reviews_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."daily_reviews" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "daily_reviews_tombstone" AFTER DELETE ON "journal"."daily_reviews" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "folders_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."folders" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "folders_tombstone" AFTER DELETE ON "journal"."folders" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "user_settings_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."user_settings" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "user_settings_tombstone" AFTER DELETE ON "journal"."user_settings" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('user_id');--> statement-breakpoint
CREATE TRIGGER "reports_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."reports" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "reports_tombstone" AFTER DELETE ON "journal"."reports" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id');--> statement-breakpoint
CREATE TRIGGER "sync_runs_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."sync_runs" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "sync_runs_tombstone" AFTER DELETE ON "journal"."sync_runs" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'account_id');--> statement-breakpoint
CREATE TRIGGER "import_jobs_sync_seq" BEFORE INSERT OR UPDATE ON "journal"."import_jobs" FOR EACH ROW EXECUTE FUNCTION "journal"."stamp_sync_seq"();--> statement-breakpoint
CREATE TRIGGER "import_jobs_tombstone" AFTER DELETE ON "journal"."import_jobs" FOR EACH ROW EXECUTE FUNCTION "journal"."record_tombstone"('id', 'account_id');--> statement-breakpoint
CREATE TRIGGER "setups_touch_trades" AFTER UPDATE OF "name" ON "journal"."setups" FOR EACH ROW WHEN (OLD."name" IS DISTINCT FROM NEW."name") EXECUTE FUNCTION "journal"."touch_trades"('setup_id');--> statement-breakpoint
CREATE TRIGGER "setup_variants_touch_trades" AFTER UPDATE OF "key", "name" ON "journal"."setup_variants" FOR EACH ROW WHEN (OLD."key" IS DISTINCT FROM NEW."key" OR OLD."name" IS DISTINCT FROM NEW."name") EXECUTE FUNCTION "journal"."touch_trades"('variant_id');--> statement-breakpoint
CREATE TRIGGER "trading_accounts_touch_trades" AFTER UPDATE OF "name", "account_currency" ON "journal"."trading_accounts" FOR EACH ROW WHEN (OLD."name" IS DISTINCT FROM NEW."name" OR OLD."account_currency" IS DISTINCT FROM NEW."account_currency") EXECUTE FUNCTION "journal"."touch_trades"('account_id');--> statement-breakpoint
CREATE TRIGGER "instruments_touch_trades" AFTER UPDATE OF "symbol" ON "journal"."instruments" FOR EACH ROW WHEN (OLD."symbol" IS DISTINCT FROM NEW."symbol") EXECUTE FUNCTION "journal"."touch_trades"('instrument_id');--> statement-breakpoint
CREATE TRIGGER "tags_touch_trades" AFTER UPDATE OF "name", "kind" ON "journal"."tags" FOR EACH ROW WHEN (OLD."name" IS DISTINCT FROM NEW."name" OR OLD."kind" IS DISTINCT FROM NEW."kind") EXECUTE FUNCTION "journal"."touch_tag_uses"();--> statement-breakpoint
-- Rows written before this migration get their numbers now.
UPDATE "journal"."trading_accounts" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."account_transactions" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."instruments" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."setups" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."setup_rules" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."setup_variants" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."variant_rule_changes" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."comparisons" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."trades" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."trade_exits" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."trade_rule_checks" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."tags" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."trade_tags" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."trade_screenshots" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."trade_events" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."daily_reviews" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."folders" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."user_settings" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."reports" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."sync_runs" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;--> statement-breakpoint
UPDATE "journal"."import_jobs" SET "sync_seq" = 0 WHERE "user_id" IS NOT NULL;
