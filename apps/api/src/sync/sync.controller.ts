import { Controller, Get, Inject, Query } from "@nestjs/common";
import { ApiBadRequestResponse, ApiBearerAuth, ApiOkResponse, ApiOperation, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { ProblemDto } from "../common/problem.dto.js";
import { DEFAULT_SYNC_LIMIT, SyncDto, SyncQuery } from "./sync.dto.js";
import { decodeSyncCursor, SyncService } from "./sync.service.js";

@ApiTags("sync")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("sync")
export class SyncController {
  constructor(@Inject(SyncService) private readonly sync: SyncService) {}

  @Get()
  @ApiOperation({
    summary: "Everything changed or deleted since a cursor",
    description:
      "For the app's offline copy (PLAN.md §9). Leave `since` out for a first sync. Each changed thing is sent whole and current; " +
      "deleted things are listed in `deleted`. Keep calling with the returned cursor while `hasMore` is true, then store the cursor for next time.",
  })
  @ApiOkResponse({ type: SyncDto })
  @ApiBadRequestResponse({ type: ProblemDto, description: "bad_cursor: the cursor was not one this endpoint returned" })
  changes(@Session() session: UserSession, @Query() query: SyncQuery): Promise<SyncDto> {
    return this.sync.changes(session.user.id, decodeSyncCursor(query.since), query.limit ?? DEFAULT_SYNC_LIMIT);
  }
}
