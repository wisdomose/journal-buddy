import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";
import { Type } from "class-transformer";
import { IsInt, IsOptional, IsString, Max, MaxLength, Min } from "class-validator";
import { AccountDto, TransactionDto } from "../accounts/accounts.controller.js";
import { FolderDto } from "../folders/folders.controller.js";
import { InstrumentDto } from "../instruments/instruments.controller.js";
import { SetupDto } from "../playbook/playbook.dto.js";
import { DailyReviewDto } from "../reviews/reviews.controller.js";
import { SettingsDto } from "../settings/settings.controller.js";
import { TagDto } from "../tags/tags.controller.js";
import { TradeDto } from "../trades/trade.dto.js";

export const DEFAULT_SYNC_LIMIT = 500;
export const MAX_SYNC_LIMIT = 1000;

export class SyncQuery {
  @ApiPropertyOptional({ description: "The cursor the last sync returned; left out, everything is sent (a first sync)" })
  @IsOptional()
  @IsString()
  @MaxLength(512)
  since?: string;

  @ApiPropertyOptional({ minimum: 1, maximum: MAX_SYNC_LIMIT, default: DEFAULT_SYNC_LIMIT, description: "Changed rows read per page (a trade's exits, checks and so on count one each)" })
  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(MAX_SYNC_LIMIT)
  limit?: number;
}

export const SYNC_DELETED_TYPES = ["trade", "account", "transaction", "setup", "tag", "folder", "instrument", "review"] as const;
export type SyncDeletedType = (typeof SYNC_DELETED_TYPES)[number];

export class SyncDeletedDto {
  @ApiProperty({ enum: SYNC_DELETED_TYPES }) type!: SyncDeletedType;
  @ApiProperty({ format: "uuid" }) id!: string;
}

/**
 * Everything of the user's that changed after the cursor, each item whole as its own endpoint returns
 * it (PLAN.md §9). Lists hold only what changed; a missing list item means "unchanged", and `deleted`
 * names what went.
 */
export class SyncDto {
  @ApiProperty({ description: "Pass as `since` next time; opaque" }) cursor!: string;
  @ApiProperty({ description: "true: more changes are waiting; ask again with `cursor` straight away" }) hasMore!: boolean;
  @ApiProperty({ type: [TradeDto], description: "Live trades, with exits, checklist, tags, screenshots (metadata and read URLs), events and rule breaks" }) trades!: TradeDto[];
  @ApiProperty({ type: [AccountDto], description: "With their equity now" }) accounts!: AccountDto[];
  @ApiProperty({ type: [TransactionDto] }) transactions!: TransactionDto[];
  @ApiProperty({ type: [SetupDto], description: "With their Base rules and variants (effective rules, limits, results)" }) setups!: SetupDto[];
  @ApiProperty({ type: [TagDto] }) tags!: TagDto[];
  @ApiProperty({ type: [FolderDto], description: "All folders whenever a trade changed, so their counts stay right" }) folders!: FolderDto[];
  @ApiProperty({ type: [InstrumentDto], description: "The user's own rows, and every global row on a first sync or when the global list changed. A user row shadows the global row of its symbol" }) instruments!: InstrumentDto[];
  @ApiProperty({ type: SettingsDto, nullable: true, description: "null: unchanged" }) settings!: SettingsDto | null;
  @ApiProperty({ type: [DailyReviewDto], description: "Changed reviews, and saved reviews of days whose trades changed" }) reviews!: DailyReviewDto[];
  @ApiProperty({ type: [SyncDeletedDto], description: "Removed since the cursor (a deleted trade included)" }) deleted!: SyncDeletedDto[];
}
