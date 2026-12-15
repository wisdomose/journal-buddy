import { Body, Controller, Delete, ForbiddenException, Get, HttpCode, Inject } from "@nestjs/common";
import { ApiAcceptedResponse, ApiBearerAuth, ApiForbiddenResponse, ApiOkResponse, ApiProperty, ApiPropertyOptional, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { AuthService, Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { IsString, MaxLength } from "class-validator";
import type { Auth } from "../auth/auth.js";
import { ProblemDto } from "../common/problem.dto.js";
import { IsOptionalNotNull } from "../common/validation.js";
import { AccountDeletionQueue, AccountDeletionService } from "./account-deletion.js";

export class MeDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "email" }) email!: string;
  @ApiProperty() name!: string;
  @ApiProperty() emailVerified!: boolean;
}

export class DeleteMeDto {
  @ApiPropertyOptional({ description: "The account password. Not needed when the session is less than a day old" })
  @IsOptionalNotNull()
  @IsString()
  @MaxLength(128)
  password?: string;
}

export class DeletionDto {
  @ApiProperty({ enum: ["deleting"], description: "Signed out everywhere; the data goes in the background" }) status!: "deleting";
}

@ApiTags("me")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("me")
export class MeController {
  constructor(
    @Inject(AuthService) private readonly auth: AuthService<Auth>,
    @Inject(AccountDeletionService) private readonly deletion: AccountDeletionService,
    @Inject(AccountDeletionQueue) private readonly deletionQueue: AccountDeletionQueue,
  ) {}

  @Get()
  @ApiOkResponse({ type: MeDto })
  me(@Session() session: UserSession): MeDto {
    const { id, email, name, emailVerified } = session.user;
    return { id, email, name, emailVerified };
  }

  /**
   * Deletes the account and everything in it (Delete account · Confirm). Checked as Better Auth's
   * own delete-user is: the password, or else a session younger than Better Auth's `freshAge` (a
   * day). Every session ends at once; trades, screenshots (R2 objects too), setups, reviews and the
   * user are removed by a background job.
   */
  @Delete()
  @HttpCode(202)
  @ApiAcceptedResponse({ type: DeletionDto })
  @ApiForbiddenResponse({ type: ProblemDto, description: "wrong_password, or session_not_fresh: sign in again or send the password" })
  async delete(@Session() session: UserSession, @Body() body: DeleteMeDto = {}): Promise<DeletionDto> {
    const ctx = await this.auth.instance.$context;
    const userId = session.user.id;
    if (body?.password) {
      const account = await ctx.internalAdapter.findCredentialAccount(userId);
      if (!account?.password || !(await ctx.password.verify({ hash: account.password, password: body.password }))) {
        throw new ForbiddenException({ code: "wrong_password", detail: "Wrong password" });
      }
    } else if (ctx.sessionConfig.freshAge !== 0) {
      const age = Date.now() - new Date(session.session.createdAt).getTime();
      if (age >= ctx.sessionConfig.freshAge * 1000) throw new ForbiddenException({ code: "session_not_fresh", detail: "Sign in again" });
    }
    await this.deletion.request(this.deletionQueue.queue, userId);
    return { status: "deleting" };
  }
}
