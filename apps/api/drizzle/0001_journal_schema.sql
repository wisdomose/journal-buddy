CREATE TYPE "journal"."asset_class" AS ENUM('fx', 'metal', 'index', 'crypto');--> statement-breakpoint
CREATE TYPE "journal"."data_source" AS ENUM('manual', 'csv', 'bybit', 'binance', 'ctrader', 'mt4', 'mt5');--> statement-breakpoint
CREATE TYPE "journal"."display_unit" AS ENUM('r', 'money', 'pips');--> statement-breakpoint
CREATE TYPE "journal"."risk_mode" AS ENUM('pct', 'amount');--> statement-breakpoint
CREATE TYPE "journal"."rule_change_action" AS ENUM('replace', 'add', 'remove');--> statement-breakpoint
CREATE TYPE "journal"."rule_kind" AS ENUM('entry', 'skip');--> statement-breakpoint
CREATE TYPE "journal"."run_status" AS ENUM('pending', 'running', 'succeeded', 'failed');--> statement-breakpoint
CREATE TYPE "journal"."screenshot_status" AS ENUM('pending', 'ready');--> statement-breakpoint
CREATE TYPE "journal"."tag_kind" AS ENUM('mood', 'mistake');--> statement-breakpoint
CREATE TYPE "journal"."trade_direction" AS ENUM('long', 'short');--> statement-breakpoint
CREATE TYPE "journal"."trade_event_kind" AS ENUM('opened', 'stop_moved', 'partial', 'closed', 'note');--> statement-breakpoint
CREATE TYPE "journal"."trade_status" AS ENUM('open', 'closed');--> statement-breakpoint
CREATE TYPE "journal"."trading_session" AS ENUM('asia', 'london', 'new_york', 'overlap');--> statement-breakpoint
CREATE TYPE "journal"."transaction_kind" AS ENUM('deposit', 'withdrawal');--> statement-breakpoint
CREATE TYPE "journal"."variant_status" AS ENUM('main', 'testing', 'retired');--> statement-breakpoint
CREATE TABLE "journal"."account_transactions" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"account_id" uuid NOT NULL,
	"kind" "journal"."transaction_kind" NOT NULL,
	"amount" numeric(20, 2) NOT NULL,
	"at" timestamp with time zone NOT NULL,
	"note" text,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "account_transactions_amount_ck" CHECK ("journal"."account_transactions"."amount" > 0)
);
--> statement-breakpoint
CREATE TABLE "journal"."comparisons" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"name" text NOT NULL,
	"items" jsonb NOT NULL,
	"period_from" date,
	"period_to" date,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "comparisons_items_ck" CHECK (jsonb_typeof("journal"."comparisons"."items") = 'array' and jsonb_array_length("journal"."comparisons"."items") between 2 and 4)
);
--> statement-breakpoint
CREATE TABLE "journal"."daily_reviews" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"date" date NOT NULL,
	"plan_bias" text,
	"plan_news" text,
	"plan_limits" text,
	"went_well" text,
	"went_wrong" text,
	"do_differently" text,
	"sleep" smallint,
	"focus" smallint,
	"patience" smallint,
	"reviewed_at" timestamp with time zone,
	"search" "tsvector" GENERATED ALWAYS AS (to_tsvector('english'::regconfig, coalesce("plan_bias", '') || ' ' || coalesce("plan_news", '') || ' ' || coalesce("plan_limits", '') || ' ' || coalesce("went_well", '') || ' ' || coalesce("went_wrong", '') || ' ' || coalesce("do_differently", ''))) STORED,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "daily_reviews_scores_ck" CHECK (("journal"."daily_reviews"."sleep" is null or "journal"."daily_reviews"."sleep" between 1 and 5) and ("journal"."daily_reviews"."focus" is null or "journal"."daily_reviews"."focus" between 1 and 5) and ("journal"."daily_reviews"."patience" is null or "journal"."daily_reviews"."patience" between 1 and 5))
);
--> statement-breakpoint
CREATE TABLE "journal"."folders" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"name" text NOT NULL,
	"filter" jsonb DEFAULT '{}'::jsonb NOT NULL,
	"position" integer DEFAULT 0 NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL
);
--> statement-breakpoint
CREATE TABLE "journal"."fx_rates" (
	"id" uuid PRIMARY KEY NOT NULL,
	"date" date NOT NULL,
	"base" text NOT NULL,
	"quote" text NOT NULL,
	"rate" numeric(30, 16) NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "fx_rates_rate_ck" CHECK ("journal"."fx_rates"."rate" > 0)
);
--> statement-breakpoint
CREATE TABLE "journal"."import_jobs" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"account_id" uuid NOT NULL,
	"object_key" text NOT NULL,
	"mapping" jsonb NOT NULL,
	"status" "journal"."run_status" DEFAULT 'pending' NOT NULL,
	"imported" integer DEFAULT 0 NOT NULL,
	"skipped" integer DEFAULT 0 NOT NULL,
	"error" text,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL
);
--> statement-breakpoint
CREATE TABLE "journal"."instruments" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid,
	"symbol" text NOT NULL,
	"asset_class" "journal"."asset_class" NOT NULL,
	"base_ccy" text,
	"quote_ccy" text NOT NULL,
	"pip_size" numeric(24, 10) NOT NULL,
	"contract_size" numeric(24, 8) NOT NULL,
	"size_step" numeric(24, 8) NOT NULL,
	"price_precision" smallint NOT NULL,
	"needs_broker_check" boolean DEFAULT false NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "instruments_specs_ck" CHECK ("journal"."instruments"."pip_size" > 0 and "journal"."instruments"."contract_size" > 0 and "journal"."instruments"."size_step" > 0 and "journal"."instruments"."price_precision" between 0 and 10),
	CONSTRAINT "instruments_base_ck" CHECK ("journal"."instruments"."base_ccy" ~ '^[A-Z]{3,5}$'),
	CONSTRAINT "instruments_quote_ck" CHECK ("journal"."instruments"."quote_ccy" ~ '^[A-Z]{3,5}$')
);
--> statement-breakpoint
CREATE TABLE "journal"."reports" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"name" text NOT NULL,
	"period_start" date NOT NULL,
	"period_end" date NOT NULL,
	"account_ids" uuid[] DEFAULT '{}' NOT NULL,
	"include" jsonb DEFAULT '{}'::jsonb NOT NULL,
	"snapshot" jsonb,
	"auto" boolean DEFAULT false NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "reports_period_ck" CHECK ("journal"."reports"."period_end" >= "journal"."reports"."period_start")
);
--> statement-breakpoint
CREATE TABLE "journal"."setup_rules" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"setup_id" uuid NOT NULL,
	"kind" "journal"."rule_kind" NOT NULL,
	"text" text NOT NULL,
	"position" integer NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL
);
--> statement-breakpoint
CREATE TABLE "journal"."setup_variants" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"setup_id" uuid NOT NULL,
	"key" text NOT NULL,
	"name" text NOT NULL,
	"parent_variant_id" uuid,
	"status" "journal"."variant_status" NOT NULL,
	"decide_after_trades" integer DEFAULT 20 NOT NULL,
	"risk_mode" "journal"."risk_mode",
	"risk_value" numeric(20, 8),
	"daily_loss_stop_r" numeric(12, 2),
	"max_trades_per_day" integer,
	"cooloff_minutes" integer,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "setup_variants_limits_ck" CHECK (("journal"."setup_variants"."risk_value" is null or "journal"."setup_variants"."risk_value" > 0) and ("journal"."setup_variants"."daily_loss_stop_r" is null or "journal"."setup_variants"."daily_loss_stop_r" > 0) and ("journal"."setup_variants"."max_trades_per_day" is null or "journal"."setup_variants"."max_trades_per_day" > 0) and ("journal"."setup_variants"."cooloff_minutes" is null or "journal"."setup_variants"."cooloff_minutes" > 0)),
	CONSTRAINT "setup_variants_risk_pair_ck" CHECK (("journal"."setup_variants"."risk_mode" is null) = ("journal"."setup_variants"."risk_value" is null)),
	CONSTRAINT "setup_variants_decide_after_ck" CHECK ("journal"."setup_variants"."decide_after_trades" > 0)
);
--> statement-breakpoint
CREATE TABLE "journal"."setups" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"name" text NOT NULL,
	"description" text,
	"sessions" "journal"."trading_session"[] DEFAULT '{}' NOT NULL,
	"instrument_ids" uuid[] DEFAULT '{}' NOT NULL,
	"archived" boolean DEFAULT false NOT NULL,
	"risk_mode" "journal"."risk_mode" NOT NULL,
	"risk_value" numeric(20, 8) NOT NULL,
	"daily_loss_stop_r" numeric(12, 2),
	"max_trades_per_day" integer,
	"cooloff_minutes" integer,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "setups_limits_ck" CHECK (("journal"."setups"."risk_value" is null or "journal"."setups"."risk_value" > 0) and ("journal"."setups"."daily_loss_stop_r" is null or "journal"."setups"."daily_loss_stop_r" > 0) and ("journal"."setups"."max_trades_per_day" is null or "journal"."setups"."max_trades_per_day" > 0) and ("journal"."setups"."cooloff_minutes" is null or "journal"."setups"."cooloff_minutes" > 0))
);
--> statement-breakpoint
CREATE TABLE "journal"."sync_runs" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"account_id" uuid NOT NULL,
	"started_at" timestamp with time zone DEFAULT now() NOT NULL,
	"finished_at" timestamp with time zone,
	"status" "journal"."run_status" DEFAULT 'running' NOT NULL,
	"imported" integer DEFAULT 0 NOT NULL,
	"skipped" integer DEFAULT 0 NOT NULL,
	"error" text,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL
);
--> statement-breakpoint
CREATE TABLE "journal"."tags" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"kind" "journal"."tag_kind" NOT NULL,
	"name" text NOT NULL,
	"position" integer DEFAULT 0 NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL
);
--> statement-breakpoint
CREATE TABLE "journal"."trade_events" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"trade_id" uuid NOT NULL,
	"at" timestamp with time zone NOT NULL,
	"kind" "journal"."trade_event_kind" NOT NULL,
	"data" jsonb DEFAULT '{}'::jsonb NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL
);
--> statement-breakpoint
CREATE TABLE "journal"."trade_exits" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"trade_id" uuid NOT NULL,
	"price" numeric(24, 10) NOT NULL,
	"size" numeric(24, 8) NOT NULL,
	"at" timestamp with time zone NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "trade_exits_size_ck" CHECK ("journal"."trade_exits"."size" > 0 and "journal"."trade_exits"."price" > 0)
);
--> statement-breakpoint
CREATE TABLE "journal"."trade_rule_checks" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"trade_id" uuid NOT NULL,
	"setup_rule_id" uuid,
	"variant_rule_change_id" uuid,
	"rule_kind" "journal"."rule_kind" NOT NULL,
	"rule_text" text NOT NULL,
	"followed" boolean NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "trade_rule_checks_one_rule_ck" CHECK (num_nonnulls("journal"."trade_rule_checks"."setup_rule_id", "journal"."trade_rule_checks"."variant_rule_change_id") = 1)
);
--> statement-breakpoint
CREATE TABLE "journal"."trade_screenshots" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"trade_id" uuid NOT NULL,
	"object_key" text NOT NULL,
	"content_type" text NOT NULL,
	"bytes" integer NOT NULL,
	"width" integer,
	"height" integer,
	"timeframe_label" text,
	"position" integer DEFAULT 0 NOT NULL,
	"status" "journal"."screenshot_status" DEFAULT 'pending' NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "trade_screenshots_bytes_ck" CHECK ("journal"."trade_screenshots"."bytes" > 0 and "journal"."trade_screenshots"."bytes" <= 10485760)
);
--> statement-breakpoint
CREATE TABLE "journal"."trade_tags" (
	"user_id" uuid NOT NULL,
	"trade_id" uuid NOT NULL,
	"tag_id" uuid NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "trade_tags_pk" PRIMARY KEY("trade_id","tag_id")
);
--> statement-breakpoint
CREATE TABLE "journal"."trades" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"account_id" uuid NOT NULL,
	"instrument_id" uuid NOT NULL,
	"setup_id" uuid,
	"variant_id" uuid,
	"direction" "journal"."trade_direction" NOT NULL,
	"entry_price" numeric(24, 10) NOT NULL,
	"stop_price" numeric(24, 10),
	"stop_price_initial" numeric(24, 10),
	"target_price" numeric(24, 10),
	"exit_price" numeric(24, 10),
	"size" numeric(24, 8) NOT NULL,
	"opened_at" timestamp with time zone NOT NULL,
	"closed_at" timestamp with time zone,
	"status" "journal"."trade_status" DEFAULT 'open' NOT NULL,
	"commission" numeric(20, 8) DEFAULT '0' NOT NULL,
	"swap_funding" numeric(20, 8) DEFAULT '0' NOT NULL,
	"leverage" numeric(10, 2),
	"fx_rate_used" numeric(30, 16),
	"session" "journal"."trading_session",
	"risk_mode" "journal"."risk_mode",
	"risk_value" numeric(20, 8),
	"risk_amount" numeric(20, 2),
	"planned_r" numeric(12, 2),
	"realized_r" numeric(12, 2),
	"gross_pnl" numeric(20, 2),
	"net_pnl" numeric(20, 2),
	"broker_pnl" numeric(20, 2),
	"notes" text,
	"source" "journal"."data_source" DEFAULT 'manual' NOT NULL,
	"external_id" text,
	"client_updated_at" timestamp with time zone,
	"deleted_at" timestamp with time zone,
	"search" "tsvector" GENERATED ALWAYS AS (to_tsvector('english'::regconfig, coalesce("notes", ''))) STORED,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "trades_size_ck" CHECK ("journal"."trades"."size" > 0 and "journal"."trades"."entry_price" > 0),
	CONSTRAINT "trades_closed_ck" CHECK ("journal"."trades"."status" = 'open' or ("journal"."trades"."closed_at" is not null and "journal"."trades"."exit_price" is not null)),
	CONSTRAINT "trades_variant_needs_setup_ck" CHECK ("journal"."trades"."variant_id" is null or "journal"."trades"."setup_id" is not null),
	CONSTRAINT "trades_stops_ck" CHECK (("journal"."trades"."stop_price" is null) = ("journal"."trades"."stop_price_initial" is null)),
	CONSTRAINT "trades_risk_pair_ck" CHECK (("journal"."trades"."risk_mode" is null) = ("journal"."trades"."risk_value" is null))
);
--> statement-breakpoint
CREATE TABLE "journal"."trading_accounts" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"name" text NOT NULL,
	"broker" text,
	"platform" text,
	"account_currency" text NOT NULL,
	"source" "journal"."data_source" DEFAULT 'manual' NOT NULL,
	"external_account_id" text,
	"starting_balance" numeric(20, 2) DEFAULT '0' NOT NULL,
	"archived" boolean DEFAULT false NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "trading_accounts_currency_ck" CHECK ("journal"."trading_accounts"."account_currency" ~ '^[A-Z]{3,5}$')
);
--> statement-breakpoint
CREATE TABLE "journal"."user_settings" (
	"user_id" uuid PRIMARY KEY NOT NULL,
	"timezone" text DEFAULT 'Africa/Lagos' NOT NULL,
	"display_unit" "journal"."display_unit" DEFAULT 'r' NOT NULL,
	"base_currency" text DEFAULT 'USD' NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "user_settings_base_currency_ck" CHECK ("journal"."user_settings"."base_currency" ~ '^[A-Z]{3,5}$')
);
--> statement-breakpoint
CREATE TABLE "journal"."variant_rule_changes" (
	"id" uuid PRIMARY KEY NOT NULL,
	"user_id" uuid NOT NULL,
	"variant_id" uuid NOT NULL,
	"setup_rule_id" uuid,
	"action" "journal"."rule_change_action" NOT NULL,
	"kind" "journal"."rule_kind",
	"text" text,
	"position" integer,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"version" integer DEFAULT 1 NOT NULL,
	CONSTRAINT "variant_rule_changes_shape_ck" CHECK (case "journal"."variant_rule_changes"."action" when 'add' then "journal"."variant_rule_changes"."setup_rule_id" is null and "journal"."variant_rule_changes"."kind" is not null and "journal"."variant_rule_changes"."text" is not null and "journal"."variant_rule_changes"."position" is not null when 'replace' then "journal"."variant_rule_changes"."setup_rule_id" is not null and "journal"."variant_rule_changes"."text" is not null else "journal"."variant_rule_changes"."setup_rule_id" is not null end)
);
--> statement-breakpoint
ALTER TABLE "journal"."account_transactions" ADD CONSTRAINT "account_transactions_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."account_transactions" ADD CONSTRAINT "account_transactions_account_id_trading_accounts_id_fk" FOREIGN KEY ("account_id") REFERENCES "journal"."trading_accounts"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."comparisons" ADD CONSTRAINT "comparisons_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."daily_reviews" ADD CONSTRAINT "daily_reviews_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."folders" ADD CONSTRAINT "folders_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD CONSTRAINT "import_jobs_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD CONSTRAINT "import_jobs_account_id_trading_accounts_id_fk" FOREIGN KEY ("account_id") REFERENCES "journal"."trading_accounts"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."instruments" ADD CONSTRAINT "instruments_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."reports" ADD CONSTRAINT "reports_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."setup_rules" ADD CONSTRAINT "setup_rules_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."setup_rules" ADD CONSTRAINT "setup_rules_setup_id_setups_id_fk" FOREIGN KEY ("setup_id") REFERENCES "journal"."setups"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."setup_variants" ADD CONSTRAINT "setup_variants_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."setup_variants" ADD CONSTRAINT "setup_variants_setup_id_setups_id_fk" FOREIGN KEY ("setup_id") REFERENCES "journal"."setups"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."setup_variants" ADD CONSTRAINT "setup_variants_parent_variant_id_setup_variants_id_fk" FOREIGN KEY ("parent_variant_id") REFERENCES "journal"."setup_variants"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."setups" ADD CONSTRAINT "setups_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."sync_runs" ADD CONSTRAINT "sync_runs_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."sync_runs" ADD CONSTRAINT "sync_runs_account_id_trading_accounts_id_fk" FOREIGN KEY ("account_id") REFERENCES "journal"."trading_accounts"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."tags" ADD CONSTRAINT "tags_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_events" ADD CONSTRAINT "trade_events_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_events" ADD CONSTRAINT "trade_events_trade_id_trades_id_fk" FOREIGN KEY ("trade_id") REFERENCES "journal"."trades"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_exits" ADD CONSTRAINT "trade_exits_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_exits" ADD CONSTRAINT "trade_exits_trade_id_trades_id_fk" FOREIGN KEY ("trade_id") REFERENCES "journal"."trades"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_rule_checks" ADD CONSTRAINT "trade_rule_checks_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_rule_checks" ADD CONSTRAINT "trade_rule_checks_trade_id_trades_id_fk" FOREIGN KEY ("trade_id") REFERENCES "journal"."trades"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_rule_checks" ADD CONSTRAINT "trade_rule_checks_setup_rule_id_setup_rules_id_fk" FOREIGN KEY ("setup_rule_id") REFERENCES "journal"."setup_rules"("id") ON DELETE no action ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_rule_checks" ADD CONSTRAINT "trade_rule_checks_variant_rule_change_id_variant_rule_changes_id_fk" FOREIGN KEY ("variant_rule_change_id") REFERENCES "journal"."variant_rule_changes"("id") ON DELETE no action ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_screenshots" ADD CONSTRAINT "trade_screenshots_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_screenshots" ADD CONSTRAINT "trade_screenshots_trade_id_trades_id_fk" FOREIGN KEY ("trade_id") REFERENCES "journal"."trades"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_tags" ADD CONSTRAINT "trade_tags_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_tags" ADD CONSTRAINT "trade_tags_trade_id_trades_id_fk" FOREIGN KEY ("trade_id") REFERENCES "journal"."trades"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trade_tags" ADD CONSTRAINT "trade_tags_tag_id_tags_id_fk" FOREIGN KEY ("tag_id") REFERENCES "journal"."tags"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD CONSTRAINT "trades_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD CONSTRAINT "trades_account_id_trading_accounts_id_fk" FOREIGN KEY ("account_id") REFERENCES "journal"."trading_accounts"("id") ON DELETE no action ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD CONSTRAINT "trades_instrument_id_instruments_id_fk" FOREIGN KEY ("instrument_id") REFERENCES "journal"."instruments"("id") ON DELETE no action ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD CONSTRAINT "trades_setup_id_setups_id_fk" FOREIGN KEY ("setup_id") REFERENCES "journal"."setups"("id") ON DELETE no action ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD CONSTRAINT "trades_variant_id_setup_variants_id_fk" FOREIGN KEY ("variant_id") REFERENCES "journal"."setup_variants"("id") ON DELETE no action ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."trading_accounts" ADD CONSTRAINT "trading_accounts_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."user_settings" ADD CONSTRAINT "user_settings_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."variant_rule_changes" ADD CONSTRAINT "variant_rule_changes_user_id_user_id_fk" FOREIGN KEY ("user_id") REFERENCES "auth"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."variant_rule_changes" ADD CONSTRAINT "variant_rule_changes_variant_id_setup_variants_id_fk" FOREIGN KEY ("variant_id") REFERENCES "journal"."setup_variants"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "journal"."variant_rule_changes" ADD CONSTRAINT "variant_rule_changes_setup_rule_id_setup_rules_id_fk" FOREIGN KEY ("setup_rule_id") REFERENCES "journal"."setup_rules"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "account_transactions_account_at_idx" ON "journal"."account_transactions" USING btree ("account_id","at");--> statement-breakpoint
CREATE INDEX "comparisons_user_idx" ON "journal"."comparisons" USING btree ("user_id");--> statement-breakpoint
CREATE UNIQUE INDEX "daily_reviews_date_uq" ON "journal"."daily_reviews" USING btree ("user_id","date");--> statement-breakpoint
CREATE INDEX "daily_reviews_search_idx" ON "journal"."daily_reviews" USING gin ("search");--> statement-breakpoint
CREATE INDEX "folders_user_idx" ON "journal"."folders" USING btree ("user_id","position");--> statement-breakpoint
CREATE UNIQUE INDEX "fx_rates_pair_date_uq" ON "journal"."fx_rates" USING btree ("base","quote","date");--> statement-breakpoint
CREATE INDEX "fx_rates_date_idx" ON "journal"."fx_rates" USING btree ("date");--> statement-breakpoint
CREATE INDEX "import_jobs_user_idx" ON "journal"."import_jobs" USING btree ("user_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE UNIQUE INDEX "instruments_global_symbol_uq" ON "journal"."instruments" USING btree ("symbol") WHERE "journal"."instruments"."user_id" is null;--> statement-breakpoint
CREATE UNIQUE INDEX "instruments_user_symbol_uq" ON "journal"."instruments" USING btree ("user_id","symbol") WHERE "journal"."instruments"."user_id" is not null;--> statement-breakpoint
CREATE INDEX "reports_user_period_idx" ON "journal"."reports" USING btree ("user_id","period_start" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "setup_rules_setup_idx" ON "journal"."setup_rules" USING btree ("setup_id","position");--> statement-breakpoint
CREATE UNIQUE INDEX "setup_variants_key_uq" ON "journal"."setup_variants" USING btree ("setup_id","key");--> statement-breakpoint
CREATE UNIQUE INDEX "setup_variants_one_main_uq" ON "journal"."setup_variants" USING btree ("setup_id") WHERE "journal"."setup_variants"."status" = 'main';--> statement-breakpoint
CREATE INDEX "setups_user_idx" ON "journal"."setups" USING btree ("user_id");--> statement-breakpoint
CREATE INDEX "sync_runs_account_idx" ON "journal"."sync_runs" USING btree ("account_id","started_at" DESC NULLS LAST);--> statement-breakpoint
CREATE UNIQUE INDEX "tags_name_uq" ON "journal"."tags" USING btree ("user_id","kind","name");--> statement-breakpoint
CREATE INDEX "trade_events_trade_idx" ON "journal"."trade_events" USING btree ("trade_id","at");--> statement-breakpoint
CREATE INDEX "trade_exits_trade_idx" ON "journal"."trade_exits" USING btree ("trade_id","at");--> statement-breakpoint
CREATE UNIQUE INDEX "trade_rule_checks_rule_uq" ON "journal"."trade_rule_checks" USING btree ("trade_id","setup_rule_id") WHERE "journal"."trade_rule_checks"."setup_rule_id" is not null;--> statement-breakpoint
CREATE UNIQUE INDEX "trade_rule_checks_change_uq" ON "journal"."trade_rule_checks" USING btree ("trade_id","variant_rule_change_id") WHERE "journal"."trade_rule_checks"."variant_rule_change_id" is not null;--> statement-breakpoint
CREATE INDEX "trade_rule_checks_setup_rule_idx" ON "journal"."trade_rule_checks" USING btree ("setup_rule_id");--> statement-breakpoint
CREATE INDEX "trade_rule_checks_change_idx" ON "journal"."trade_rule_checks" USING btree ("variant_rule_change_id");--> statement-breakpoint
CREATE UNIQUE INDEX "trade_screenshots_object_key_uq" ON "journal"."trade_screenshots" USING btree ("object_key");--> statement-breakpoint
CREATE INDEX "trade_screenshots_trade_idx" ON "journal"."trade_screenshots" USING btree ("trade_id","position");--> statement-breakpoint
CREATE INDEX "trade_screenshots_pending_idx" ON "journal"."trade_screenshots" USING btree ("created_at") WHERE "journal"."trade_screenshots"."status" = 'pending';--> statement-breakpoint
CREATE INDEX "trade_tags_tag_idx" ON "journal"."trade_tags" USING btree ("tag_id");--> statement-breakpoint
CREATE UNIQUE INDEX "trades_external_uq" ON "journal"."trades" USING btree ("account_id","external_id") WHERE "journal"."trades"."external_id" is not null;--> statement-breakpoint
CREATE INDEX "trades_user_opened_idx" ON "journal"."trades" USING btree ("user_id","opened_at" DESC NULLS LAST,"id" DESC NULLS LAST) WHERE "journal"."trades"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "trades_account_opened_idx" ON "journal"."trades" USING btree ("user_id","account_id","opened_at" DESC NULLS LAST) WHERE "journal"."trades"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "trades_instrument_opened_idx" ON "journal"."trades" USING btree ("user_id","instrument_id","opened_at" DESC NULLS LAST) WHERE "journal"."trades"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "trades_setup_opened_idx" ON "journal"."trades" USING btree ("user_id","setup_id","opened_at" DESC NULLS LAST) WHERE "journal"."trades"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "trades_session_opened_idx" ON "journal"."trades" USING btree ("user_id","session","opened_at" DESC NULLS LAST) WHERE "journal"."trades"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "trades_status_opened_idx" ON "journal"."trades" USING btree ("user_id","status","opened_at" DESC NULLS LAST) WHERE "journal"."trades"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "trades_search_idx" ON "journal"."trades" USING gin ("search");--> statement-breakpoint
CREATE INDEX "trading_accounts_user_idx" ON "journal"."trading_accounts" USING btree ("user_id");--> statement-breakpoint
CREATE UNIQUE INDEX "trading_accounts_external_uq" ON "journal"."trading_accounts" USING btree ("user_id","source","external_account_id") WHERE "journal"."trading_accounts"."external_account_id" is not null;--> statement-breakpoint
CREATE INDEX "variant_rule_changes_variant_idx" ON "journal"."variant_rule_changes" USING btree ("variant_id");--> statement-breakpoint
CREATE UNIQUE INDEX "variant_rule_changes_rule_uq" ON "journal"."variant_rule_changes" USING btree ("variant_id","setup_rule_id") WHERE "journal"."variant_rule_changes"."setup_rule_id" is not null;