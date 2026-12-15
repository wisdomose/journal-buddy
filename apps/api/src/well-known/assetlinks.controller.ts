import { Controller, Get, Header, Inject } from "@nestjs/common";
import { ApiExcludeController } from "@nestjs/swagger";
import { AllowAnonymous } from "@thallesp/nestjs-better-auth";
import { assetLinks } from "../auth/android-origin.js";
import { ENV, type Env } from "../config/env.js";

/** Digital Asset Links: lets the app open journal.wisdomose.com links and use its passkeys. */
@ApiExcludeController()
@Controller(".well-known")
@AllowAnonymous()
export class AssetLinksController {
  private readonly body: ReturnType<typeof assetLinks>;

  constructor(@Inject(ENV) env: Env) {
    this.body = assetLinks(env.ANDROID_APK_CERT_SHA256);
  }

  @Get("assetlinks.json")
  @Header("Content-Type", "application/json")
  @Header("Cache-Control", "public, max-age=3600")
  get() {
    return this.body;
  }
}
