import { InjectQueue, Processor, WorkerHost } from "@nestjs/bullmq";
import { Inject, Injectable, Logger, type OnApplicationBootstrap } from "@nestjs/common";
import { AuthService } from "@thallesp/nestjs-better-auth";
import type { Job, JobsOptions, Queue } from "bullmq";
import { eq } from "drizzle-orm";
import type { Auth } from "../auth/auth.js";
import { DATABASE, type Database } from "../db/client.js";
import { accountDeletions, syncCounters, syncTombstones, trades } from "../db/schema/index.js";
import { ObjectStorage, userPrefix } from "../storage/object-storage.js";

export const ACCOUNT_DELETION_QUEUE = "account-deletion";
export const DELETE_ACCOUNT_JOB = "delete-account";
export const RETRY_DELETIONS_JOB = "retry-deletions";
/** Daily: deletions asked for but not finished (every try failed, or the job was lost) are queued again. */
export const RETRY_SCHEDULE = { id: "account-deletion-retry-daily", pattern: "43 4 * * *", tz: "UTC" } as const;

const jobId = (userId: string) => `delete-${userId}`;

/**
 * Removes a user and everything of theirs (PLAN.md §4): every R2 object under their prefix, their
 * trades (first: trades reference accounts, setups and rules without cascade), then the Better Auth
 * user, whose deletion cascades to every other journal row, sessions, credentials and passkeys.
 * Each step can run again, so a retried job finishes the work.
 */
@Injectable()
export class AccountDeletionService {
  private readonly logger = new Logger(AccountDeletionService.name);

  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(ObjectStorage) private readonly storage: ObjectStorage,
    @Inject(AuthService) private readonly auth: AuthService<Auth>,
  ) {}

  /** Five tries, 30 s, 1, 2 and 4 minutes apart; a field so a test can shorten it. */
  retry: Pick<JobsOptions, "attempts" | "backoff"> = { attempts: 5, backoff: { type: "exponential", delay: 30_000 } };

  /**
   * Marks the account as being deleted (no new session from then on), signs the user out everywhere
   * and queues the deletion.
   */
  async request(queue: Queue, userId: string): Promise<void> {
    await this.db.insert(accountDeletions).values({ userId }).onConflictDoNothing();
    const ctx = await this.auth.instance.$context;
    await ctx.internalAdapter.deleteUserSessions(userId);
    await this.enqueue(queue, userId);
  }

  /**
   * Adds the deletion job. BullMQ ignores an add whose id is still stored, so a job left from an
   * earlier request that failed every try (kept for inspection) or finished is removed first; one
   * waiting or running is left alone. The job can run any number of times.
   */
  async enqueue(queue: Queue, userId: string): Promise<void> {
    const previous = await queue.getJob(jobId(userId));
    if (previous) {
      const state = await previous.getState();
      if (state === "failed" || state === "completed") await previous.remove();
    }
    await queue.add(DELETE_ACCOUNT_JOB, { userId }, { jobId: jobId(userId), ...this.retry, removeOnComplete: true, removeOnFail: { count: 50 } });
  }

  /** Queues again every deletion asked for that hasn't finished. */
  async retryPending(queue: Queue): Promise<number> {
    const pending = await this.db.select({ userId: accountDeletions.userId }).from(accountDeletions);
    for (const { userId } of pending) await this.enqueue(queue, userId);
    return pending.length;
  }

  async deleteEverything(userId: string): Promise<{ objects: number }> {
    const objects = await this.storage.deletePrefix(userPrefix(userId));
    await this.db.delete(trades).where(eq(trades.userId, userId));
    const ctx = await this.auth.instance.$context;
    if (await ctx.internalAdapter.findUserById(userId)) await ctx.internalAdapter.deleteUser(userId);
    // The sync bookkeeping has no foreign key (the cascade writes to it as the rows go).
    await this.db.delete(syncTombstones).where(eq(syncTombstones.userId, userId));
    await this.db.delete(syncCounters).where(eq(syncCounters.userId, userId));
    this.logger.log(`Deleted user ${userId} and ${objects} stored objects`);
    return { objects };
  }
}

/** For the controller and the processor: the queue deletion jobs go on. */
@Injectable()
export class AccountDeletionQueue {
  constructor(@InjectQueue(ACCOUNT_DELETION_QUEUE) readonly queue: Queue) {}
}

@Processor(ACCOUNT_DELETION_QUEUE)
export class AccountDeletionProcessor extends WorkerHost {
  constructor(
    @Inject(AccountDeletionService) private readonly deletion: AccountDeletionService,
    @Inject(AccountDeletionQueue) private readonly queue: AccountDeletionQueue,
  ) {
    super();
  }

  async process(job: Job<{ userId?: string }>): Promise<{ objects: number } | { queued: number }> {
    if (job.name === RETRY_DELETIONS_JOB) return { queued: await this.deletion.retryPending(this.queue.queue) };
    return this.deletion.deleteEverything(job.data.userId!);
  }
}

/** Schedules the daily retry of unfinished deletions. */
@Injectable()
export class AccountDeletionScheduler implements OnApplicationBootstrap {
  constructor(@Inject(AccountDeletionQueue) private readonly queue: AccountDeletionQueue) {}

  async onApplicationBootstrap(): Promise<void> {
    await this.queue.queue.upsertJobScheduler(
      RETRY_SCHEDULE.id,
      { pattern: RETRY_SCHEDULE.pattern, tz: RETRY_SCHEDULE.tz },
      { name: RETRY_DELETIONS_JOB, opts: { attempts: 3, backoff: { type: "exponential", delay: 60_000 }, removeOnComplete: { count: 30 }, removeOnFail: { count: 30 } } },
    );
  }
}
