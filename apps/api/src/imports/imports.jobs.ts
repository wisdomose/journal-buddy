import { InjectQueue, Processor, WorkerHost } from "@nestjs/bullmq";
import { Inject, Injectable, Logger, type OnApplicationBootstrap } from "@nestjs/common";
import type { Job, Queue } from "bullmq";
import { IMPORTS_QUEUE, ImportsService } from "./imports.service.js";

export const IMPORTS_SWEEP_QUEUE = "imports-sweep";
export const SWEEP_JOB = "sweep-imports";
/**
 * Every 15 minutes (PLAN.md §7): imports never started are removed with their files after a day, and
 * runs stuck for half an hour are marked failed. Its own queue, so it never waits behind an import.
 */
export const SWEEP_SCHEDULE = { id: "imports-sweep", pattern: "*/15 * * * *", tz: "UTC" } as const;

/** One import at a time per worker: each row is a full trade write. */
@Processor(IMPORTS_QUEUE, { concurrency: 1 })
export class ImportsProcessor extends WorkerHost {
  private readonly logger = new Logger(ImportsProcessor.name);

  constructor(@Inject(ImportsService) private readonly imports: ImportsService) {
    super();
  }

  async process(job: Job<{ importId: string }>): Promise<void> {
    try {
      await this.imports.run(job.data.importId);
    } catch (error) {
      // The last try: a run that got going is marked failed; the next tries would have resumed it.
      if (job.attemptsMade + 1 >= (job.opts.attempts ?? 1)) {
        await this.imports.fail(job.data.importId, "Import stopped").catch((e: unknown) => this.logger.error(`Import ${job.data.importId} not marked failed: ${String(e)}`));
      }
      throw error;
    }
  }
}

@Processor(IMPORTS_SWEEP_QUEUE)
export class ImportsSweepProcessor extends WorkerHost {
  constructor(@Inject(ImportsService) private readonly imports: ImportsService) {
    super();
  }

  process(_job: Job): Promise<{ removed: number; failed: number }> {
    return this.imports.sweep();
  }
}

@Injectable()
export class ImportsScheduler implements OnApplicationBootstrap {
  constructor(@InjectQueue(IMPORTS_SWEEP_QUEUE) private readonly queue: Queue) {}

  async onApplicationBootstrap(): Promise<void> {
    await this.queue.upsertJobScheduler(
      SWEEP_SCHEDULE.id,
      { pattern: SWEEP_SCHEDULE.pattern, tz: SWEEP_SCHEDULE.tz },
      { name: SWEEP_JOB, opts: { attempts: 3, backoff: { type: "exponential", delay: 60_000 }, removeOnComplete: { count: 30 }, removeOnFail: { count: 30 } } },
    );
  }
}
