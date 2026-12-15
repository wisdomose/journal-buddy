import { InjectQueue, Processor, WorkerHost } from "@nestjs/bullmq";
import { Inject, Injectable, type OnApplicationBootstrap } from "@nestjs/common";
import type { Job, Queue } from "bullmq";
import { ScreenshotsService } from "./screenshots.service.js";

export const SCREENSHOTS_QUEUE = "screenshots";
export const CLEANUP_JOB = "remove-pending";
/** Daily (PLAN.md §7): uploads still pending after 24 hours are removed. */
export const CLEANUP_SCHEDULE = { id: "screenshots-cleanup-daily", pattern: "17 3 * * *", tz: "UTC" } as const;

@Processor(SCREENSHOTS_QUEUE)
export class ScreenshotsProcessor extends WorkerHost {
  constructor(@Inject(ScreenshotsService) private readonly screenshots: ScreenshotsService) {
    super();
  }

  async process(_job: Job): Promise<{ removed: number }> {
    return { removed: await this.screenshots.removeStalePending() };
  }
}

@Injectable()
export class ScreenshotsScheduler implements OnApplicationBootstrap {
  constructor(@InjectQueue(SCREENSHOTS_QUEUE) private readonly queue: Queue) {}

  async onApplicationBootstrap(): Promise<void> {
    await this.queue.upsertJobScheduler(
      CLEANUP_SCHEDULE.id,
      { pattern: CLEANUP_SCHEDULE.pattern, tz: CLEANUP_SCHEDULE.tz },
      { name: CLEANUP_JOB, opts: { attempts: 3, backoff: { type: "exponential", delay: 60_000 }, removeOnComplete: { count: 30 }, removeOnFail: { count: 30 } } },
    );
  }
}
