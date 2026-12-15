import { Body, Controller, Get, Header, HttpCode, Inject, Post, Query } from "@nestjs/common";
import { ApiExcludeEndpoint, ApiOkResponse, ApiProperty, ApiPropertyOptional, ApiTags } from "@nestjs/swagger";
import { AllowAnonymous } from "@thallesp/nestjs-better-auth";
import { IsEmail, IsIn, Matches } from "class-validator";
import type { EmailKind } from "../email/email-kind.js";
import { EmailLinkService } from "./email-link.service.js";
import { expiredPage, openOnPhonePage } from "./pages.js";

export class CheckEmailLinkDto {
  @ApiProperty({ enum: ["verify", "reset"], description: "Which email the code came from" })
  @IsIn(["verify", "reset"])
  kind!: EmailKind;

  @ApiProperty({ format: "email" })
  @IsEmail()
  email!: string;

  @ApiProperty({ example: "482913", description: "The 6-digit code, as carried by the link" })
  @Matches(/^\d{6}$/)
  code!: string;
}

export class EmailLinkStatusDto {
  @ApiProperty({
    enum: ["valid", "expired", "used"],
    description: "valid: the code still works (it has not been used up by this check). expired: its hour has passed, or it is unknown. used: it was used, or replaced by a newer code.",
  })
  status!: "valid" | "expired" | "used";

  @ApiPropertyOptional({ format: "date-time", nullable: true, type: String })
  expiresAt?: string | null;
}

/** For the app: what to show after an App Link opens it (Email link · Checking → result). */
@ApiTags("auth")
@Controller("auth/email-links")
@AllowAnonymous()
export class EmailLinkController {
  constructor(@Inject(EmailLinkService) private readonly links: EmailLinkService) {}

  @Post("check")
  @HttpCode(200)
  @ApiOkResponse({ type: EmailLinkStatusDto })
  async check(@Body() body: CheckEmailLinkDto): Promise<EmailLinkStatusDto> {
    const result = await this.links.status(body.kind, body.email, body.code);
    return result.status === "valid"
      ? { status: "valid", expiresAt: result.expiresAt?.toISOString() ?? null }
      : { status: result.status };
  }
}

/**
 * `https://journal.wisdomose.com/auth/verify?…` and `/auth/reset?…`, when the link opens in a browser
 * (app not installed, or App Links not verified). Served outside `/api/v1`.
 */
@Controller("auth")
@AllowAnonymous()
export class EmailLinkPagesController {
  constructor(@Inject(EmailLinkService) private readonly links: EmailLinkService) {}

  @Get("verify")
  @ApiExcludeEndpoint()
  @Header("Content-Type", "text/html; charset=utf-8")
  @Header("Cache-Control", "no-store")
  verify(@Query("email") email?: string, @Query("code") code?: string): Promise<string> {
    return this.page("verify", email, code);
  }

  @Get("reset")
  @ApiExcludeEndpoint()
  @Header("Content-Type", "text/html; charset=utf-8")
  @Header("Cache-Control", "no-store")
  reset(@Query("email") email?: string, @Query("code") code?: string): Promise<string> {
    return this.page("reset", email, code);
  }

  private async page(kind: EmailKind, email = "", code = ""): Promise<string> {
    const result = await this.links.status(kind, email, code);
    return result.status === "valid" ? openOnPhonePage(kind, code, result.expiresAt) : expiredPage();
  }
}
