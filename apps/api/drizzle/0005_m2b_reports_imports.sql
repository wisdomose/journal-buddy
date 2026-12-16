ALTER TABLE "journal"."import_jobs" ADD COLUMN "preset" text DEFAULT 'custom' NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "file_name" text;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "bytes" integer DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "rows" integer DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "duplicates" integer DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "failed" integer DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "errors" jsonb DEFAULT '[]'::jsonb NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "sync_run_id" uuid;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "started_at" timestamp with time zone;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "finished_at" timestamp with time zone;--> statement-breakpoint
ALTER TABLE "journal"."user_settings" ADD COLUMN "monthly_reports" boolean DEFAULT true NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD CONSTRAINT "import_jobs_sync_run_id_sync_runs_id_fk" FOREIGN KEY ("sync_run_id") REFERENCES "journal"."sync_runs"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "reports_auto_month_uq" ON "journal"."reports" USING btree ("user_id","period_start") WHERE "journal"."reports"."auto";--> statement-breakpoint
ALTER TABLE "journal"."import_jobs" ADD COLUMN "undone_at" timestamp with time zone;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "import_id" uuid;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD CONSTRAINT "trades_import_id_import_jobs_id_fk" FOREIGN KEY ("import_id") REFERENCES "journal"."import_jobs"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "import_jobs_status_idx" ON "journal"."import_jobs" USING btree ("status","created_at");--> statement-breakpoint
CREATE INDEX "trades_import_idx" ON "journal"."trades" USING btree ("import_id") WHERE "journal"."trades"."import_id" is not null;