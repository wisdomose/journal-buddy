import { BullModule } from "@nestjs/bullmq";
import { type DynamicModule, Module } from "@nestjs/common";
import { AuthModule } from "@thallesp/nestjs-better-auth";
import type { Redis } from "ioredis";
import { createAuth } from "./auth/auth.js";
import { EmailCodeLedger } from "./auth/email/code-ledger.js";
import { Mailer } from "./auth/email/mailer.js";
import { TestMailboxController } from "./auth/email/test-mailbox.controller.js";
import { EmailLinkController, EmailLinkPagesController } from "./auth/email-link/email-link.controller.js";
import { EmailLinkService } from "./auth/email-link/email-link.service.js";
import { ENV, type Env } from "./config/env.js";
import { CoreModule } from "./core.module.js";
import { DATABASE, type Database } from "./db/client.js";
import { FxModule } from "./fx/fx.module.js";
import { HealthController } from "./health/health.controller.js";
import { JournalModule } from "./journal.module.js";
import { REDIS } from "./redis/redis.js";
import { AssetLinksController } from "./well-known/assetlinks.controller.js";

@Module({})
export class AppModule {
  static forRoot(env: Env, overrides: { mailer?: Mailer } = {}): DynamicModule {
    return {
      module: AppModule,
      imports: [
        CoreModule.forRoot(env, overrides),
        // Background jobs (PLAN.md §7) run in this process, on their own Redis connections.
        BullModule.forRoot({ connection: { url: env.REDIS_URL }, prefix: "jb" }),
        FxModule,
        JournalModule,
        // Better Auth on /api/auth/*, served through Fastify middleware by the Nest integration, with
        // its session guard registered globally: every route needs a session unless marked
        // @AllowAnonymous().
        AuthModule.forRootAsync({
          inject: [ENV, DATABASE, REDIS, Mailer, EmailCodeLedger],
          useFactory: (env: Env, db: Database, redis: Redis, mailer: Mailer, ledger: EmailCodeLedger) => ({
            auth: createAuth({ env, db, redis, mailer, ledger }),
            // Better Auth's own origin check covers its routes; the app is the only client and sends no CORS.
            disableTrustedOriginsCors: true,
            bodyParser: { json: { limit: "1mb" }, urlencoded: { enabled: false } },
          }),
        }),
      ],
      controllers: [
        HealthController,
        EmailLinkController,
        EmailLinkPagesController,
        AssetLinksController,
        // Only in tests: the Android end-to-end run reads email codes through it.
        ...(env.NODE_ENV === "test" ? [TestMailboxController] : []),
      ],
      providers: [EmailLinkService],
    };
  }
}
