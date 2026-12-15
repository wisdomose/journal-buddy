/**
 * The Android app's identity, derived from the SHA-256 of its signing certificate.
 *
 * One value feeds two places that must agree: Digital Asset Links (which takes the colon hex form)
 * and the WebAuthn origin Credential Manager puts in a passkey's clientDataJSON, which is
 * `android:apk-key-hash:` followed by the certificate digest in base64url without padding.
 */
export const ANDROID_PACKAGE_NAME = "com.wisdomose.journalbuddy";

export function fingerprintToBytes(colonHex: string): Buffer {
  const hex = colonHex.trim().replaceAll(":", "");
  if (!/^[0-9a-fA-F]{64}$/.test(hex)) throw new Error("Expected a 32-byte SHA-256 fingerprint in hex");
  return Buffer.from(hex, "hex");
}

/** Normalises to the upper-case colon form Digital Asset Links expects. */
export function normaliseFingerprint(colonHex: string): string {
  return [...fingerprintToBytes(colonHex)].map((b) => b.toString(16).padStart(2, "0").toUpperCase()).join(":");
}

export function androidApkKeyHashOrigin(colonHex: string): string {
  return `android:apk-key-hash:${fingerprintToBytes(colonHex).toString("base64url")}`;
}

export function assetLinks(colonHex: string) {
  return [
    {
      relation: ["delegate_permission/common.handle_all_urls", "delegate_permission/common.get_login_creds"],
      target: {
        namespace: "android_app",
        package_name: ANDROID_PACKAGE_NAME,
        sha256_cert_fingerprints: [normaliseFingerprint(colonHex)],
      },
    },
  ];
}
