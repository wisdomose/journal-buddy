import { Body, Controller, Delete, Headers, HttpCode, Inject, Param, Patch, Post, Res } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiProperty,
  ApiPropertyOptional,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { IsIn, IsInt, IsOptional, IsString, IsUUID, Max, MaxLength, Min } from "class-validator";
import type { FastifyReply } from "fastify";
import { ApiETag, ApiIfMatch, ifMatchVersion } from "../common/concurrency.js";
import { ConflictOf, ProblemDto } from "../common/problem.dto.js";
import { IsOptionalNotNull, UUID } from "../common/validation.js";
import { ScreenshotDto } from "../trades/trade.dto.js";
import { MAX_SCREENSHOT_BYTES, SCREENSHOT_TYPES, type ScreenshotType, ScreenshotsService } from "./screenshots.service.js";

const TYPES = Object.keys(SCREENSHOT_TYPES) as ScreenshotType[];

export class ScreenshotUploadRequestDto {
  @ApiProperty({ format: "uuid", description: "Client-generated UUIDv7, kept for the screenshot's life" }) @IsUUID() id!: string;
  @ApiProperty({ enum: TYPES }) @IsIn(TYPES) contentType!: ScreenshotType;
  @ApiProperty({ minimum: 1, maximum: MAX_SCREENSHOT_BYTES, description: "Exact file size; the upload must match it" })
  @IsInt()
  @Min(1)
  @Max(MAX_SCREENSHOT_BYTES)
  bytes!: number;
  @ApiPropertyOptional({ type: String, nullable: true, example: "M15" }) @IsOptional() @IsString() @MaxLength(40) timeframeLabel?: string | null;
}

export class ScreenshotUploadDto {
  @ApiProperty({ type: ScreenshotDto }) screenshot!: ScreenshotDto;
  @ApiProperty({ description: "PUT the file here with exactly the Content-Type and Content-Length given" }) uploadUrl!: string;
  @ApiProperty({ format: "date-time" }) expiresAt!: string;
}

export class UpdateScreenshotDto {
  @ApiPropertyOptional({ type: String, nullable: true, example: "H4" }) @IsOptional() @IsString() @MaxLength(40) timeframeLabel?: string | null;
  @ApiPropertyOptional({ minimum: 0, description: "New place among the trade's screenshots, 0 first; the others shift" })
  @IsOptionalNotNull()
  @IsInt()
  @Min(0)
  @Max(1000)
  position?: number;
}

@ApiTags("screenshots")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("trades/:tradeId/screenshots")
export class ScreenshotsController {
  constructor(@Inject(ScreenshotsService) private readonly service: ScreenshotsService) {}

  /** A presigned R2 PUT (Content-Type and size signed, 10 minutes). Asking again for a pending screenshot gives a fresh URL. */
  @Post("upload-url")
  @HttpCode(200)
  @ApiOkResponse({ type: ScreenshotUploadDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiConflictResponse({ type: ConflictOf(ScreenshotDto), description: "screenshot_ready: already uploaded and confirmed" })
  uploadUrl(@Session() session: UserSession, @Param("tradeId", UUID) tradeId: string, @Body() body: ScreenshotUploadRequestDto): Promise<ScreenshotUploadDto> {
    return this.service.uploadUrl(session.user.id, tradeId, body);
  }

  /** Checks the upload and records its size and dimensions. Confirming again returns it unchanged. */
  @Post(":id/confirm")
  @HttpCode(200)
  @ApiOkResponse({ type: ScreenshotDto })
  @ApiBadRequestResponse({ type: ProblemDto, description: "upload_missing, upload_size_mismatch or not_an_image" })
  @ApiNotFoundResponse({ type: ProblemDto })
  confirm(@Session() session: UserSession, @Param("tradeId", UUID) tradeId: string, @Param("id", UUID) id: string): Promise<ScreenshotDto> {
    return this.service.confirm(session.user.id, tradeId, id);
  }

  @Patch(":id")
  @ApiETag()
  @ApiOkResponse({ type: ScreenshotDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(ScreenshotDto)
  async update(
    @Session() session: UserSession,
    @Param("tradeId", UUID) tradeId: string,
    @Param("id", UUID) id: string,
    @Body() body: UpdateScreenshotDto,
    @Headers("if-match") ifMatch: string | undefined,
    @Res({ passthrough: true }) reply: FastifyReply,
  ): Promise<ScreenshotDto> {
    const shot = await this.service.update(session.user.id, tradeId, id, body, ifMatchVersion(ifMatch));
    void reply.header("etag", `"${shot.version}"`);
    return shot;
  }

  /** Removes the screenshot and its R2 object. */
  @Delete(":id")
  @HttpCode(204)
  @ApiNoContentResponse({ description: "Removed" })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(ScreenshotDto)
  async delete(
    @Session() session: UserSession,
    @Param("tradeId", UUID) tradeId: string,
    @Param("id", UUID) id: string,
    @Headers("if-match") ifMatch: string | undefined,
  ): Promise<void> {
    await this.service.delete(session.user.id, tradeId, id, ifMatchVersion(ifMatch));
  }
}
