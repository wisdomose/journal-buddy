export interface OutgoingEmail {
  to: string;
  subject: string;
  html: string;
  text: string;
}

/** Sends transactional email. Resend in production; tests swap in a recording stub. */
export abstract class Mailer {
  abstract send(email: OutgoingEmail): Promise<void>;
}

export const EMAIL_FROM = "Journal Buddy <journal@wisdomose.com>";
