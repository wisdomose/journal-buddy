import { Mailer, type OutgoingEmail } from "./mailer.js";

/**
 * Keeps every email instead of sending it. The mailer whenever NODE_ENV is "test": the API tests
 * read it directly, and the Android end-to-end run reads it over HTTP through TestMailboxController.
 * Never used in production.
 */
export class TestMailbox extends Mailer {
  readonly sent: OutgoingEmail[] = [];

  send(email: OutgoingEmail): Promise<void> {
    this.sent.push(email);
    return Promise.resolve();
  }

  /** The newest email to `to`, with the code and link it carries; undefined when none was sent. */
  find(to: string) {
    const email = this.sent.findLast((e) => e.to.toLowerCase() === to.toLowerCase());
    if (!email) return undefined;
    const code = /Your code: (\d{3}) (\d{3})/.exec(email.text);
    const link = /https?:\/\/\S+\/auth\/(?:verify|reset)\?\S+/.exec(email.text);
    if (!code || !link) throw new Error("Email has no code or link");
    return { email, code: `${code[1]}${code[2]}`, link: link[0] };
  }

  /** As find, but a missing email is an error. */
  latestTo(to: string) {
    const found = this.find(to);
    if (!found) throw new Error(`No email sent to ${to}`);
    return found;
  }
}
