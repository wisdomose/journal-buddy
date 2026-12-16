import { InjectQueue, Processor, WorkerHost } from "@nestjs/bullmq";
import { Inject, Injectable, type OnApplicationBootstrap } from "@nestjs/common";
import type { Job, Queue } from "bullmq";
import { ReportsService } from "./reports.service.js";

export const REPORTS_QUEUE = "reports";
export const MONTHLY_JOB = "monthly-reports";
/**
 * Hourly (PLAN.md §7, monthly auto-report): users' 1sts start at different hours, so the job runs
 * every hour and makes last month's report for whoever has none yet.
 */
export const MONTHLY_SCHEDULE = { id: "reports-monthly-hourly", pattern: "7 * * * *", tz: "UTC" } as const;

@Processor(REPORTS_QUEUE)
export class ReportsProcessor extends WorkerHost {
  constructor(@Inject(ReportsService) private readonly reports: ReportsService) {
    super();
  }

  async process(_job: Job): Promise<{ created: number }> {
    return { created: await this.reports.createMonthly() };
  }
}

@Injectable()
export class ReportsScheduler implements OnApplicationBootstrap {
  constructor(@InjectQueue(REPORTS_QUEUE) private readonly queue: Queue) {}

  async onApplicationBootstrap(): Promise<void> {
    await this.queue.upsertJobScheduler(
      MONTHLY_SCHEDULE.id,
      { pattern: MONTHLY_SCHEDULE.pattern, tz: MONTHLY_SCHEDULE.tz },
      { name: MONTHLY_JOB, opts: { attempts: 3, backoff: { type: "exponential", delay: 60_000 }, removeOnComplete: { count: 30 }, removeOnFail: { count: 30 } } },
    );
  }
}
