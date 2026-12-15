import { type ArgumentsHost, Catch, type ExceptionFilter, HttpException, HttpStatus, Logger } from "@nestjs/common";
import type { FastifyReply } from "fastify";

/**
 * Errors from `/api/v1` as `application/problem+json` (RFC 9457) with a stable `code` (plan §7).
 * Better Auth's routes under `/api/auth` keep Better Auth's own error format.
 */
@Catch()
export class ProblemFilter implements ExceptionFilter {
  private readonly logger = new Logger(ProblemFilter.name);

  catch(exception: unknown, host: ArgumentsHost): void {
    const reply = host.switchToHttp().getResponse<FastifyReply>();
    const status = exception instanceof HttpException ? exception.getStatus() : HttpStatus.INTERNAL_SERVER_ERROR;
    if (!(exception instanceof HttpException)) this.logger.error(exception);

    const response = exception instanceof HttpException ? exception.getResponse() : null;
    const fields = typeof response === "object" && response !== null ? (response as Record<string, unknown>) : {};
    const title = (HttpStatus[status] ?? "ERROR").toLowerCase().replaceAll("_", " ");
    const detail =
      typeof fields.detail === "string"
        ? fields.detail
        : Array.isArray(fields.message)
          ? fields.message.join("; ")
          : typeof fields.message === "string"
            ? fields.message
            : undefined;

    void reply
      .status(status)
      .type("application/problem+json")
      .send({
        type: "about:blank",
        title: title.charAt(0).toUpperCase() + title.slice(1),
        status,
        code: typeof fields.code === "string" ? fields.code : codeFor(status),
        ...(detail && status < 500 ? { detail } : {}),
        // A version conflict carries the server's copy, so the client can show it (PLAN.md §7, §9).
        ...(status === 409 && fields.current !== undefined ? { current: fields.current } : {}),
      });
  }
}

function codeFor(status: number): string {
  switch (status) {
    case 400: return "bad_request";
    case 401: return "unauthorized";
    case 403: return "forbidden";
    case 404: return "not_found";
    case 409: return "conflict";
    case 410: return "gone";
    case 413: return "too_large";
    case 429: return "too_many_requests";
    case 503: return "unavailable";
    default: return status >= 500 ? "internal_error" : "error";
  }
}
