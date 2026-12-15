import { Redis } from "ioredis";

export const REDIS = Symbol("REDIS");

export function createRedis(url: string): Redis {
  // Connects on first command, so building the app (e.g. to emit OpenAPI) needs no Redis.
  return new Redis(url, { lazyConnect: true, maxRetriesPerRequest: 3 });
}
