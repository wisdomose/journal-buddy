import { Global, Inject, Module, type OnApplicationShutdown } from "@nestjs/common";
import type { Redis } from "ioredis";
import type pg from "pg";
import { EmailCodeLedger } from "./auth/email/code-ledger.js";
import { Mailer } from "./auth/email/mailer.js";
import { ResendMailer } from "./auth/email/resend-mailer.js";
import { TestMailbox } from "./auth/email/test-mailbox.js";
import { ENV, type Env } from "./config/env.js";
import { createDatabase, createPool, DATABASE, PG_POOL } from "./db/client.js";
import { createRedis, REDIS } from "./redis/redis.js";

/** Connections and services built from the environment; everything else injects these. */
@Global()
@Module({})
export class CoreModule implements OnApplicationShutdown {
  constructor(
    @Inject(PG_POOL) private readonly pool: pg.Pool,
    @Inject(REDIS) private readonly redis: Redis,
  ) {}

  /**
   * `mailer` replaces Resend, for tests. With NODE_ENV "test" and no override, emails are kept in a
   * TestMailbox rather than sent; production always gets Resend.
   */
  static forRoot(env: Env, overrides: { mailer?: Mailer } = {}) {
    return {
      module: CoreModule,
      providers: [
        { provide: ENV, useValue: env },
        { provide: PG_POOL, useFactory: () => createPool(env.DATABASE_URL) },
        { provide: DATABASE, inject: [PG_POOL], useFactory: createDatabase },
        { provide: REDIS, useFactory: () => createRedis(env.REDIS_URL) },
        {
          provide: Mailer,
          useFactory: () =>
            overrides.mailer ?? (env.NODE_ENV === "test" ? new TestMailbox() : new ResendMailer(env.RESEND_API_KEY)),
        },
        { provide: EmailCodeLedger, inject: [REDIS], useFactory: (redis: Redis) => new EmailCodeLedger(redis) },
      ],
      exports: [ENV, PG_POOL, DATABASE, REDIS, Mailer, EmailCodeLedger],
    };
  }

  async onApplicationShutdown(): Promise<void> {
    await this.pool.end();
    this.redis.disconnect();
  }
}
