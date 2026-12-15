import { Logger } from "@nestjs/common";
import { Resend } from "resend";
import { EMAIL_FROM, Mailer, type OutgoingEmail } from "./mailer.js";

export class ResendMailer extends Mailer {
  private readonly client: Resend;
  private readonly logger = new Logger(ResendMailer.name);

  constructor(apiKey: string) {
    super();
    this.client = new Resend(apiKey);
  }

  async send(email: OutgoingEmail): Promise<void> {
    const { error } = await this.client.emails.send({
      from: EMAIL_FROM,
      to: email.to,
      subject: email.subject,
      html: email.html,
      text: email.text,
    });
    if (error) {
      this.logger.error(`Resend refused "${email.subject}": ${error.name}: ${error.message}`);
      throw new Error(`Email not sent: ${error.message}`);
    }
  }
}
