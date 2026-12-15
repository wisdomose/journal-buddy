import { createHash, generateKeyPairSync, randomBytes, sign, type KeyObject } from "node:crypto";
import { isoCBOR } from "@simplewebauthn/server/helpers";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { androidApkKeyHashOrigin } from "../src/auth/android-origin.js";
import { freshIp, getJson, postJson, startHarness, TEST_CERT_SHA256, type Harness } from "./harness.js";

/**
 * The passkey spike, server side: a software authenticator standing in for Android Credential
 * Manager. Credential Manager signs a clientDataJSON whose origin is the app's
 * `android:apk-key-hash:` origin, not the website's; everything here goes over the same HTTP the app
 * uses (bearer token, the challenge cookie carried from options to verify, an Origin header).
 * What it cannot show is the phone's half: that Credential Manager accepts our options and the
 * assetlinks file. That needs the real phone.
 */
const RP_ID = "journal.wisdomose.com";
const SITE = "https://journal.wisdomose.com";
const ANDROID_ORIGIN = androidApkKeyHashOrigin(TEST_CERT_SHA256);

class SoftwareAuthenticator {
  readonly credentialId = randomBytes(16);
  private readonly keys = generateKeyPairSync("ec", { namedCurve: "P-256" });
  private counter = 0;

  constructor(private readonly origin: string) {}

  private cosePublicKey(): Uint8Array {
    const jwk = this.keys.publicKey.export({ format: "jwk" }) as { x: string; y: string };
    return isoCBOR.encode(
      new Map<number, number | Uint8Array>([
        [1, 2], // kty: EC2
        [3, -7], // alg: ES256
        [-1, 1], // crv: P-256
        [-2, Buffer.from(jwk.x, "base64url")],
        [-3, Buffer.from(jwk.y, "base64url")],
      ]),
    );
  }

  private authData(attested: boolean): Buffer {
    const rpIdHash = createHash("sha256").update(RP_ID).digest();
    // UP | UV | BE | BS, plus AT when a credential is attached.
    const flags = 0x01 | 0x04 | 0x08 | 0x10 | (attested ? 0x40 : 0);
    const count = Buffer.alloc(4);
    count.writeUInt32BE(this.counter);
    if (!attested) return Buffer.concat([rpIdHash, Buffer.from([flags]), count]);
    const idLength = Buffer.alloc(2);
    idLength.writeUInt16BE(this.credentialId.length);
    const aaguid = Buffer.from("ea9b8d664d011d213ce4b6b48cb575d4", "hex"); // Google Password Manager
    return Buffer.concat([rpIdHash, Buffer.from([flags]), count, aaguid, idLength, this.credentialId, this.cosePublicKey()]);
  }

  private clientData(type: string, challenge: string): Buffer {
    return Buffer.from(JSON.stringify({ type, challenge, origin: this.origin, androidPackageName: "com.wisdomose.journalbuddy" }));
  }

  create(challenge: string) {
    const attestationObject = isoCBOR.encode(
      new Map<string, unknown>([
        ["fmt", "none"],
        ["attStmt", new Map()],
        ["authData", this.authData(true)],
      ]) as never,
    );
    const id = this.credentialId.toString("base64url");
    return {
      id,
      rawId: id,
      type: "public-key",
      authenticatorAttachment: "platform",
      clientExtensionResults: {},
      response: {
        clientDataJSON: this.clientData("webauthn.create", challenge).toString("base64url"),
        attestationObject: Buffer.from(attestationObject).toString("base64url"),
        transports: ["internal", "hybrid"],
      },
    };
  }

  get(challenge: string, signingKey: KeyObject = this.keys.privateKey) {
    this.counter += 1;
    const authenticatorData = this.authData(false);
    const clientDataJSON = this.clientData("webauthn.get", challenge);
    const signature = sign("sha256", Buffer.concat([authenticatorData, createHash("sha256").update(clientDataJSON).digest()]), signingKey);
    const id = this.credentialId.toString("base64url");
    return {
      id,
      rawId: id,
      type: "public-key",
      authenticatorAttachment: "platform",
      clientExtensionResults: {},
      response: {
        clientDataJSON: clientDataJSON.toString("base64url"),
        authenticatorData: authenticatorData.toString("base64url"),
        signature: signature.toString("base64url"),
      },
    };
  }
}

/** `name=value` of the challenge cookie Better Auth sets with the options, for the verify call. */
function challengeCookie(res: Response): string {
  const cookie = res.headers.getSetCookie().find((c) => c.includes("better-auth-passkey"));
  if (!cookie) throw new Error("No passkey challenge cookie");
  return cookie.split(";")[0]!;
}

let h: Harness;
let token: string;
const email = "passkey@example.com";
const phone = new SoftwareAuthenticator(ANDROID_ORIGIN);

beforeAll(async () => {
  h = await startHarness();
  const ip = freshIp();
  await postJson(h, "/api/auth/sign-up/email", { email, password: "correct horse battery", name: "Pat" }, { "cf-connecting-ip": ip });
  const { code } = h.mailer.latestTo(email);
  const verified = await postJson(h, "/api/auth/email-otp/verify-email", { email, otp: code }, { "cf-connecting-ip": ip });
  token = verified.res.headers.get("set-auth-token")!;
});
afterAll(async () => {
  await h?.close();
});

describe("passkeys for a native Android client (spike)", () => {
  it("derives the Android origin from the signing certificate", () => {
    expect(ANDROID_ORIGIN).toBe("android:apk-key-hash:FG3pg8VzBlDY7rmVLzT8ZBagg0LmHb6oigSWsj_PROU");
  });

  it("registers a passkey made with the app's origin, over bearer auth", async () => {
    const options = await getJson(h, "/api/auth/passkey/generate-register-options", { authorization: `Bearer ${token}` });
    expect(options.res.status).toBe(200);
    expect(options.body.rp).toEqual({ name: "Journal Buddy", id: RP_ID });
    expect(options.body.authenticatorSelection).toMatchObject({ residentKey: "required" });

    const verify = await postJson(
      h,
      "/api/auth/passkey/verify-registration",
      { response: phone.create(options.body.challenge), name: "Pixel 8" },
      { authorization: `Bearer ${token}`, cookie: challengeCookie(options.res), origin: SITE },
    );
    expect(verify.res.status).toBe(200);
    expect(verify.body).toMatchObject({ name: "Pixel 8", credentialID: phone.credentialId.toString("base64url") });

    const list = await getJson(h, "/api/auth/passkey/list-user-passkeys", { authorization: `Bearer ${token}` });
    expect(list.body).toHaveLength(1);
  });

  it("refuses verification without the challenge cookie", async () => {
    const options = await getJson(h, "/api/auth/passkey/generate-register-options", { authorization: `Bearer ${token}` });
    const verify = await postJson(h, "/api/auth/passkey/verify-registration", { response: new SoftwareAuthenticator(ANDROID_ORIGIN).create(options.body.challenge) }, { authorization: `Bearer ${token}`, origin: SITE });
    expect(verify.res.status).toBe(400);
    expect(verify.body?.code).toBe("CHALLENGE_NOT_FOUND");
  });

  it("refuses a verify call without an Origin header (Better Auth's CSRF check)", async () => {
    const options = await getJson(h, "/api/auth/passkey/generate-authenticate-options");
    const verify = await postJson(h, "/api/auth/passkey/verify-authentication", { response: phone.get(options.body.challenge) }, { cookie: challengeCookie(options.res), origin: "" });
    expect(verify.res.status).toBe(403);
    expect(verify.body?.code).toBe("MISSING_OR_NULL_ORIGIN");
  });

  it("signs in with the passkey with no session, and returns a bearer token", async () => {
    const options = await getJson(h, "/api/auth/passkey/generate-authenticate-options");
    expect(options.res.status).toBe(200);
    expect(options.body.rpId).toBe(RP_ID);
    expect(options.body.allowCredentials ?? []).toEqual([]); // discoverable: the phone offers its passkeys

    const verify = await postJson(
      h,
      "/api/auth/passkey/verify-authentication",
      { response: phone.get(options.body.challenge) },
      { cookie: challengeCookie(options.res), origin: SITE, "cf-connecting-ip": freshIp() },
    );
    expect(verify.res.status).toBe(200);
    const passkeyToken = verify.res.headers.get("set-auth-token");
    expect(passkeyToken).toBeTruthy();
    const me = await getJson(h, "/api/v1/me", { authorization: `Bearer ${passkeyToken}` });
    expect(me.body).toMatchObject({ email, emailVerified: true });
  });

  it("refuses an assertion from an origin that isn't ours", async () => {
    const options = await getJson(h, "/api/auth/passkey/generate-authenticate-options");
    const stranger = Object.assign(Object.create(Object.getPrototypeOf(phone)), phone, { origin: "android:apk-key-hash:AAAA" }) as SoftwareAuthenticator;
    const verify = await postJson(h, "/api/auth/passkey/verify-authentication", { response: stranger.get(options.body.challenge) }, { cookie: challengeCookie(options.res), origin: SITE });
    expect(verify.res.status).toBe(400);
    expect(verify.body?.code).toBe("AUTHENTICATION_FAILED");
  });

  it("refuses a signature from a different key", async () => {
    const options = await getJson(h, "/api/auth/passkey/generate-authenticate-options");
    const otherKey = generateKeyPairSync("ec", { namedCurve: "P-256" }).privateKey;
    const verify = await postJson(h, "/api/auth/passkey/verify-authentication", { response: phone.get(options.body.challenge, otherKey) }, { cookie: challengeCookie(options.res), origin: SITE });
    expect(verify.res.status).not.toBe(200);
  });
});
