import { BullModule } from "@nestjs/bullmq";
import { Module } from "@nestjs/common";
import { ENV, type Env } from "../config/env.js";
import { FrankfurterClient } from "./frankfurter.js";
import { FxRatesController } from "./fx-rates.controller.js";
import { FX_QUEUE, FxRatesProcessor, FxRatesScheduler } from "./fx-rates.jobs.js";
import { FxRatesService } from "./fx-rates.service.js";

/** Exchange rates: the daily Frankfurter job (BullMQ) and GET /fx-rates. */
@Module({
  imports: [BullModule.registerQueue({ name: FX_QUEUE })],
  controllers: [FxRatesController],
  providers: [
    { provide: FrankfurterClient, inject: [ENV], useFactory: (env: Env) => new FrankfurterClient(env.FRANKFURTER_URL) },
    FxRatesService,
    FxRatesProcessor,
    FxRatesScheduler,
  ],
  exports: [FxRatesService],
})
export class FxModule {}
