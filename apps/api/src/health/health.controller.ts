import { Controller, Get, Inject, ServiceUnavailableException } from "@nestjs/common";
import { ApiOkResponse, ApiProperty, ApiServiceUnavailableResponse, ApiTags } from "@nestjs/swagger";
import { AllowAnonymous } from "@thallesp/nestjs-better-auth";
import type { Redis } from "ioredis";
import type pg from "pg";
import { PG_POOL } from "../db/client.js";
import { REDIS } from "../redis/redis.js";

export class HealthDto {
  @ApiProperty({ enum: ["ok"] }) status!: "ok";
  @ApiProperty({ enum: ["ok"] }) database!: "ok";
  @ApiProperty({ enum: ["ok"] }) redis!: "ok";
}

@ApiTags("health")
@Controller("healthz")
@AllowAnonymous()
export class HealthController {
  constructor(
    @Inject(PG_POOL) private readonly pool: pg.Pool,
    @Inject(REDIS) private readonly redis: Redis,
  ) {}

  @Get()
  @ApiOkResponse({ type: HealthDto })
  @ApiServiceUnavailableResponse({ description: "Postgres or Redis is unreachable" })
  async check(): Promise<HealthDto> {
    const [database, redis] = await Promise.allSettled([
      this.pool.query("select 1"),
      this.redis.ping(),
    ]);
    if (database.status === "rejected" || redis.status === "rejected") {
      throw new ServiceUnavailableException({
        code: "unhealthy",
        detail: `database: ${database.status === "fulfilled" ? "ok" : "down"}, redis: ${redis.status === "fulfilled" ? "ok" : "down"}`,
      });
    }
    return { status: "ok", database: "ok", redis: "ok" };
  }
}
