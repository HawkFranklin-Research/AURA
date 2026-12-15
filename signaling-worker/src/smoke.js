// Synthetic protocol check only. No Android app, browser, credentials or inference.
import { WebSocket } from "ws";
import { once } from "node:events";
import { randomBytes } from "node:crypto";
import assert from "node:assert/strict";

const url = process.env.SIGNAL_URL || "ws://127.0.0.1:8787/";
const timer = setTimeout(() => process.exit(1), 10000);
const next = async (socket, type) => {
  const [raw] = await once(socket, "message");
  const data = JSON.parse(raw);
  assert.equal(data.type, type);
};
for (const manual of [true, false]) {
  const browser = new WebSocket(url, { origin: "https://aura.hawkfranklin.eu" });
  const phone = new WebSocket(url);
  try {
    await Promise.all([once(browser, "open"), once(phone, "open")]);
    const sessionId = randomBytes(12).toString("hex");
    const pairCode = randomBytes(3).toString("hex").toUpperCase();
    const pairSecret = randomBytes(16).toString("hex");
    browser.send(JSON.stringify({ type: "create_session", version: 1, sessionId, pairCode, pairSecret }));
    await next(browser, "session_ready");
    const joined = Promise.all([next(phone, "session_joined"), next(browser, "phone_scanned")]);
    phone.send(JSON.stringify({ type: "phone_join", version: 1, ...(manual ? {pairCode} : {sessionId, pairSecret}) }));
    await joined;
    phone.send(JSON.stringify({ type: "phone_approved" }));
    await next(browser, "phone_approved");
    browser.send(JSON.stringify({ type: "sdp_offer", sdp: { type: "offer", sdp: "fixture" } }));
    await next(phone, "sdp_offer");
    phone.send(JSON.stringify({ type: "sdp_answer", sdp: { type: "answer", sdp: "fixture" } }));
    await next(browser, "sdp_answer");
    console.log(manual ? "Code signaling passed" : "QR secret signaling passed");
  } finally {
    phone.close();
    browser.close();
  }
}
clearTimeout(timer);
