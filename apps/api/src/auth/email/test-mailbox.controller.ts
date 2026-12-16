import { Controller, Get, Inject, NotFoundException, Query } from "@nestjs/common";
import { ApiExcludeController } from "@nestjs/swagger";
import { AllowAnonymous } from "@thallesp/nestjs-better-auth";
import { Mailer } from "./mailer.js";
import { TestMailbox } from "./test-mailbox.js";

/**
 * The latest email code sent to an address, for the Android end-to-end tests, which sign up through
 * the real app and need the code the user would have read. AppModule registers this controller only
 * when NODE_ENV is "test" (test/test-mailbox.test.ts proves production has no such route), and it
 * stays out of the OpenAPI document.
 */
@ApiExcludeController()
@Controller("test/mailbox")
@AllowAnonymous()
export class TestMailboxController {
  constructor(@Inject(Mailer) private readonly mailer: Mailer) {}

  @Get("latest")
  latest(@Query("to") to: string): { code: string; link: string } {
    // Belt and braces: even if registered by mistake, nothing is served unless emails are being kept.
    if (!(this.mailer instanceof TestMailbox)) throw new NotFoundException();
    const found = to ? this.mailer.find(to) : undefined;
    if (!found) throw new NotFoundException({ code: "no_email", detail: "No email sent to that address" });
    return { code: found.code, link: found.link };
  }
}
