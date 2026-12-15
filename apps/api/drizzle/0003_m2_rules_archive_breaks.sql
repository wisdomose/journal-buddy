CREATE TYPE "journal"."rule_break_kind" AS ENUM('unchecked_rule', 'risk_above_limit', 'after_daily_loss_stop', 'over_max_trades_per_day', 'in_cooloff');--> statement-breakpoint
DROP INDEX "journal"."variant_rule_changes_rule_uq";--> statement-breakpoint
ALTER TABLE "journal"."setup_rules" ADD COLUMN "archived" boolean DEFAULT false NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."trades" ADD COLUMN "rule_breaks" "journal"."rule_break_kind"[] DEFAULT '{}' NOT NULL;--> statement-breakpoint
ALTER TABLE "journal"."variant_rule_changes" ADD COLUMN "archived" boolean DEFAULT false NOT NULL;--> statement-breakpoint
CREATE UNIQUE INDEX "variant_rule_changes_rule_uq" ON "journal"."variant_rule_changes" USING btree ("variant_id","setup_rule_id") WHERE "journal"."variant_rule_changes"."setup_rule_id" is not null and not "journal"."variant_rule_changes"."archived";