import { InjectQueue, Processor, WorkerHost } from "@nestjs/bullmq";
import { Injectable, Logger, type OnApplicationBootstrap } from "@nestjs/common";
import type { Job, JobsOptions, Queue } from "bullmq";
import { type FxRunResult, FxRatesService } from "./fx-rates.service.js";

export const FX_QUEUE = "fx-rates";
export const FX_JOB = "fetch";
/** Daily at 22:30 UTC (PLAN.md §7), after the day's reference rates are out. */
export const FX_SCHEDULE = { id: "fx-rates-daily", pattern: "30 22 * * *", tz: "UTC" } as const;

/** Five tries over about half an hour (1, 2, 4, 8 minutes apart) before a run is given up. */
export const FX_JOB_OPTIONS: JobsOptions = {
  attempts: 5,
  backoff: { type: "exponential", delay: 60_000 },
  removeOnComplete: { count: 30 },
  removeOnFail: { count: 30 },
};

@Processor(FX_QUEUE)
export class FxRatesProcessor extends WorkerHost {
  constructor(private readonly rates: FxRatesService) {
    super();
  }

  /** Throws on any failure, so BullMQ retries with the backoff above. */
  async process(_job: Job): Promise<FxRunResult> {
    return this.rates.run();
  }
}

/**
 * Registers the daily run (an upsert, so restarts don't duplicate it) and, while no rate is stored
 * yet, a one-off run now that backfills the last 30 days.
 */
@Injectable()
export class FxRatesScheduler implements OnApplicationBootstrap {
  private readonly logger = new Logger(FxRatesScheduler.name);

  constructor(
    @InjectQueue(FX_QUEUE) private readonly queue: Queue,
    private readonly rates: FxRatesService,
  ) {}

  async onApplicationBootstrap(): Promise<void> {
    await this.queue.upsertJobScheduler(
      FX_SCHEDULE.id,
      { pattern: FX_SCHEDULE.pattern, tz: FX_SCHEDULE.tz },
      { name: FX_JOB, opts: FX_JOB_OPTIONS },
    );
    if (await this.rates.isEmpty()) {
      // A fixed id, so several instances starting together queue one backfill.
      await this.queue.add(FX_JOB, {}, { ...FX_JOB_OPTIONS, jobId: "fx-rates-backfill", removeOnComplete: true, removeOnFail: true });
      this.logger.log("No FX rates stored yet: backfill queued");
    }
  }
}
