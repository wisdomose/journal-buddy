import { BullModule } from "@nestjs/bullmq";
import { Module } from "@nestjs/common";
import { AccountsController } from "./accounts/accounts.controller.js";
import { AnalyticsController } from "./analytics/analytics.controller.js";
import { AnalyticsService } from "./analytics/analytics.service.js";
import { JournalData } from "./analytics/journal-data.js";
import { CalendarController } from "./calendar/calendar.controller.js";
import { CompareController } from "./compare/compare.controller.js";
import { DashboardController } from "./dashboard/dashboard.controller.js";
import { FoldersController } from "./folders/folders.controller.js";
import { FxModule } from "./fx/fx.module.js";
import { ImportsController } from "./imports/imports.controller.js";
import { ImportsProcessor, ImportsScheduler, IMPORTS_SWEEP_QUEUE, ImportsSweepProcessor } from "./imports/imports.jobs.js";
import { IMPORTS_QUEUE, ImportsService } from "./imports/imports.service.js";
import { InstrumentsController } from "./instruments/instruments.controller.js";
import { AccountDeletionProcessor, AccountDeletionQueue, AccountDeletionScheduler, AccountDeletionService, ACCOUNT_DELETION_QUEUE } from "./me/account-deletion.js";
import { MeController } from "./me/me.controller.js";
import { PlaybookService } from "./playbook/playbook.service.js";
import { SetupsController } from "./playbook/setups.controller.js";
import { SetupVariantsController, VariantsController } from "./playbook/variants.controller.js";
import { ReportsController } from "./reports/reports.controller.js";
import { REPORTS_QUEUE, ReportsProcessor, ReportsScheduler } from "./reports/reports.jobs.js";
import { ReportsService } from "./reports/reports.service.js";
import { ReviewsController } from "./reviews/reviews.controller.js";
import { ScreenshotsController } from "./screenshots/screenshots.controller.js";
import { SCREENSHOTS_QUEUE, ScreenshotsProcessor, ScreenshotsScheduler } from "./screenshots/screenshots.jobs.js";
import { ScreenshotsService } from "./screenshots/screenshots.service.js";
import { SearchController } from "./search/search.controller.js";
import { SettingsController } from "./settings/settings.controller.js";
import { SettingsService } from "./settings/settings.service.js";
import { ObjectStorage } from "./storage/object-storage.js";
import { SyncController } from "./sync/sync.controller.js";
import { SyncService } from "./sync/sync.service.js";
import { TagsController } from "./tags/tags.controller.js";
import { RuleBreaksService } from "./trades/rule-breaks.service.js";
import { TradeReader } from "./trades/trade-reader.js";
import { TradesController } from "./trades/trades.controller.js";
import { TradesService } from "./trades/trades.service.js";

/** The journal API under /api/v1 (PLAN.md §7) and its background jobs. */
@Module({
  imports: [
    FxModule,
    BullModule.registerQueue({ name: SCREENSHOTS_QUEUE }, { name: ACCOUNT_DELETION_QUEUE }, { name: REPORTS_QUEUE }, { name: IMPORTS_QUEUE }, { name: IMPORTS_SWEEP_QUEUE }),
  ],
  controllers: [
    MeController,
    SettingsController,
    AccountsController,
    InstrumentsController,
    SetupsController,
    SetupVariantsController,
    VariantsController,
    TagsController,
    FoldersController,
    TradesController,
    ScreenshotsController,
    ReviewsController,
    SyncController,
    DashboardController,
    AnalyticsController,
    CalendarController,
    CompareController,
    SearchController,
    ReportsController,
    ImportsController,
  ],
  providers: [
    ObjectStorage,
    SettingsService,
    RuleBreaksService,
    TradeReader,
    TradesService,
    PlaybookService,
    ScreenshotsService,
    ScreenshotsProcessor,
    ScreenshotsScheduler,
    AccountDeletionService,
    AccountDeletionProcessor,
    AccountDeletionQueue,
    AccountDeletionScheduler,
    SyncService,
    JournalData,
    AnalyticsService,
    ReportsService,
    ReportsProcessor,
    ReportsScheduler,
    ImportsService,
    ImportsProcessor,
    ImportsSweepProcessor,
    ImportsScheduler,
  ],
})
export class JournalModule {}
