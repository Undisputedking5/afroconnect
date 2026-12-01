/**
 * SMS via Africa's Talking. Configure in functions/.env (never commit real keys):
 *   AT_USERNAME=your_username      ("sandbox" for the free test environment)
 *   AT_API_KEY=your_api_key
 *   AT_SENDER_ID=                  optional registered sender ID / shortcode
 *
 * Without a username and key the message is not sent; it is only written to
 * smsOutbox with status "not_sent", so the pilot still works end to end.
 */
import { getDatabase, ServerValue } from "firebase-admin/database";

/** Kenyan numbers: 07XXXXXXXX, 01XXXXXXXX, 7XXXXXXXX, 2547…, +2547… → +2547XXXXXXXX. */
export function normalizePhone(raw: string): string | null {
  const d = raw.replace(/[^\d+]/g, "");
  let m: RegExpExecArray | null;
  if ((m = /^\+?254([17]\d{8})$/.exec(d))) return `+254${m[1]}`;
  if ((m = /^0([17]\d{8})$/.exec(d))) return `+254${m[1]}`;
  if ((m = /^([17]\d{8})$/.exec(d))) return `+254${m[1]}`;
  return null;
}

export async function sendSms(to: string[], message: string, context: Record<string, string>): Promise<void> {
  const recipients = to.filter(Boolean);
  if (recipients.length === 0) return;
  const username = process.env.AT_USERNAME || "";
  const apiKey = process.env.AT_API_KEY || "";
  const log = getDatabase().ref("smsOutbox").push();
  const entry: Record<string, unknown> = {
    to: recipients, message, ...context,
    createdAt: ServerValue.TIMESTAMP,
  };

  if (!username || !apiKey) {
    await log.set({ ...entry, status: "not_sent", note: "SMS is not configured (AT_USERNAME / AT_API_KEY)" });
    return;
  }
  const host = username === "sandbox" ? "api.sandbox.africastalking.com" : "api.africastalking.com";
  const body = new URLSearchParams({ username, to: recipients.join(","), message });
  if (process.env.AT_SENDER_ID) body.set("from", process.env.AT_SENDER_ID);
  try {
    const res = await fetch(`https://${host}/version1/messaging`, {
      method: "POST",
      headers: { apiKey, Accept: "application/json", "Content-Type": "application/x-www-form-urlencoded" },
      body,
    });
    const text = await res.text();
    await log.set({ ...entry, status: res.ok ? "sent" : "failed", httpStatus: res.status, response: text.slice(0, 2000) });
  } catch (e) {
    await log.set({ ...entry, status: "failed", error: String(e) });
  }
}
