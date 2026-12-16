import { RequestMethod, ValidationPipe } from "@nestjs/common";
import { NestFactory } from "@nestjs/core";
import { FastifyAdapter, type NestFastifyApplication } from "@nestjs/platform-fastify";
import { DocumentBuilder, type OpenAPIObject, SwaggerModule } from "@nestjs/swagger";
import { AppModule } from "./app.module.js";
import { ETAG_EXTENSION } from "./common/concurrency.js";
import { ProblemDto } from "./common/problem.dto.js";
import { ProblemFilter } from "./common/problem.filter.js";
import type { Env } from "./config/env.js";
import type { Mailer } from "./auth/email/mailer.js";

export const API_PREFIX = "api/v1";

/** Builds the app without listening, so main, the tests and the OpenAPI script share one setup. */
export async function createApp(
  env: Env,
  options: { logger?: false; mailer?: Mailer } = {},
): Promise<NestFastifyApplication> {
  const app = await NestFactory.create<NestFastifyApplication>(
    AppModule.forRoot(env, { mailer: options.mailer }),
    // Coolify's Traefik (behind Cloudflare) is the only thing that reaches the container.
    new FastifyAdapter({ trustProxy: true }),
    // The Better Auth integration re-adds body parsing for every route except /api/auth/*,
    // which reads the raw request itself.
    { bodyParser: false, ...(options.logger === false ? { logger: false } : {}) },
  );
  app.setGlobalPrefix(API_PREFIX, {
    exclude: [
      { path: ".well-known/assetlinks.json", method: RequestMethod.GET },
      { path: "auth/verify", method: RequestMethod.GET },
      { path: "auth/reset", method: RequestMethod.GET },
    ],
  });
  app.useGlobalPipes(new ValidationPipe({ whitelist: true, forbidNonWhitelisted: true, transform: true }));
  app.useGlobalFilters(new ProblemFilter());
  app.enableShutdownHooks();
  return app;
}

export function buildOpenApiDocument(app: NestFastifyApplication) {
  const config = new DocumentBuilder()
    .setTitle("Journal Buddy API")
    .setDescription(
      "The journal API under /api/v1. Sign-in lives in Better Auth under /api/auth and is not described here.",
    )
    .setVersion("0.1.0")
    .addServer("https://journal.wisdomose.com")
    .addBearerAuth({ type: "http", scheme: "bearer", description: "Better Auth session token (set-auth-token header)" })
    .build();
  return wholeNumbers(describeErrorsAndETags(SwaggerModule.createDocument(app, config, {
        extraModels: [ProblemDto],
        // tradesPut, reportsCsv: the generated Kotlin client's method names (unique: controller + method).
        operationIdFactory: (controller: string, method: string) =>
          `${controller.replace(/Controller$/, "").replace(/^./, (c) => c.toLowerCase())}${method.replace(/^./, (c) => c.toUpperCase())}`,
      })));
}

/**
 * Every JSON number this API sends or takes is whole (counts, versions, positions, sync numbers):
 * decimals are strings (PLAN.md §2). TypeScript's `number` comes out of the decorators as `type:
 * number`, which generated clients read as a decimal type; it is written as a 64-bit integer instead.
 */
function wholeNumbers(document: OpenAPIObject): OpenAPIObject {
  const visit = (node: unknown): void => {
    if (Array.isArray(node)) {
      for (const item of node) visit(item);
    } else if (node && typeof node === "object") {
      const schema = node as Record<string, unknown>;
      if (schema.type === "number") {
        schema.type = "integer";
        schema.format ??= "int64";
      }
      for (const value of Object.values(schema)) visit(value);
    }
  };
  visit(document);
  return document;
}

const PROBLEM_JSON = "application/problem+json";

/**
 * What the decorators can't say on their own: every error under /api/v1 is `application/problem+json`
 * (the ProblemFilter), with the Problem schema unless a more specific one (a 409 with `current`) is
 * declared; and the operations marked with ApiETag send an ETag header (the version) with success.
 */
function describeErrorsAndETags(document: OpenAPIObject): OpenAPIObject {
  for (const [path, item] of Object.entries(document.paths)) {
    if (!path.startsWith(`/${API_PREFIX}/`)) continue;
    for (const operation of Object.values(item) as { responses?: Record<string, { content?: Record<string, unknown>; headers?: Record<string, unknown> }>; [ETAG_EXTENSION]?: boolean }[]) {
      if (typeof operation !== "object" || !operation.responses) continue;
      const etag = operation[ETAG_EXTENSION] === true;
      delete operation[ETAG_EXTENSION];
      for (const [status, response] of Object.entries(operation.responses)) {
        const code = Number(status);
        if (code >= 400) {
          const schema = (response.content?.["application/json"] as { schema?: unknown } | undefined)?.schema ?? { $ref: "#/components/schemas/ProblemDto" };
          response.content = { [PROBLEM_JSON]: { schema } };
        } else if (etag && code >= 200 && code < 300) {
          response.headers = {
            ...response.headers,
            ETag: { description: 'The version, as `"3"`; send it back as If-Match', schema: { type: "string", example: '"3"' } },
          };
        }
      }
    }
  }
  return document;
}
