// Cloudflare Worker + Durable Object signaling server for AURA Link WebRTC v1.
// Only relays short-lived pairing & SDP/ICE messages. Never receives prompts or replies.

const SESSION_TTL_MS = 120_000;

export default {
  async fetch(request, env) {
    const upgrade = request.headers.get("Upgrade");
    const origin = request.headers.get("Origin");
    if (origin && origin !== "https://aura.hawkfranklin.eu") return new Response("Forbidden", { status: 403 });
    if (new URL(request.url).pathname !== "/") return new Response("Unknown route", { status: 404 });
    if (upgrade !== "websocket") {
      return new Response("AURA Link Signaling Service (WebSocket only)", {
        status: 200,
        headers: { "Content-Type": "text/plain; charset=utf-8" }
      });
    }
    // Single regional hub Durable Object for pairing lookup by sessionId or 6-char pairCode
    const id = env.PAIRING_HUB.idFromName("global-pairing-hub-v1");
    const stub = env.PAIRING_HUB.get(id);
    return stub.fetch(request);
  }
};

export class PairingHub {
  constructor() {
    this.sessions = new Map(); // sessionId -> { pairSecret, pairCode, clientName, browserWs, phoneWs, expiresAt }
    this.byCode = new Map();   // pairCode -> sessionId
  }

  async fetch(request) {
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    server.accept();

    this.attach(server);
    return new Response(null, { status: 101, webSocket: client });
  }

  attach(server) {
    const timeout = setTimeout(() => {
      cleanupSocket();
      try { server.close(1000, "expired"); } catch {}
    }, SESSION_TTL_MS);
    let frames = 0;
    let role = null;
    let boundSessionId = null;

    const send = (ws, obj) => {
      try {
        if (ws && ws.readyState === 1) ws.send(JSON.stringify(obj));
      } catch {}
    };

    const cleanupExpired = () => {
      const now = Date.now();
      for (const [sid, s] of this.sessions.entries()) {
        if (s.expiresAt <= now) {
          this.sessions.delete(sid);
          if (s.pairCode) this.byCode.delete(s.pairCode);
          try { s.browserWs?.close(1000, "expired"); } catch {}
          try { s.phoneWs?.close(1000, "expired"); } catch {}
        }
      }
    };

    const cleanupSocket = () => {
      clearTimeout(timeout);
      if (!boundSessionId) return;
      const s = this.sessions.get(boundSessionId);
      if (!s) return;
      if (role === "browser" && s.browserWs === server) {
        this.sessions.delete(boundSessionId);
        if (s.pairCode) this.byCode.delete(s.pairCode);
        if (!s.approved) try { s.phoneWs?.close(1000, "browser_closed"); } catch {}
      } else if (role === "phone" && s.phoneWs === server) {
        s.phoneWs = null;
        if (!s.approved) {
          // Keep the browser session alive so the user can immediately re-scan the same QR.
          send(s.browserWs, { type: "phone_aborted" });
        } else {
          this.sessions.delete(boundSessionId);
          this.byCode.delete(s.pairCode);
        }
      }
    };

    server.addEventListener("message", event => {
      if (typeof event.data !== "string" || event.data.length > 65536 || ++frames > 256) {
        server.close(1008, "limit");
        return;
      }
      cleanupExpired();
      let msg;
      try {
        msg = JSON.parse(event.data);
      } catch {
        return;
      }

      if (!msg || typeof msg !== "object") return;
      if (msg.type === "create_session" || msg.type === "phone_join") {
        if (role || msg.version !== 1 || frames !== 1) return server.close(1008, "invalid_session");
      }
      switch (msg.type) {
        case "create_session": {
          const sessionId = String(msg.sessionId || "").trim();
          const pairSecret = String(msg.pairSecret || "").trim();
          const pairCode = String(msg.pairCode || "").trim().toUpperCase();
          if (!/^[0-9a-f]{24}$/.test(sessionId) || !/^[0-9a-f]{32}$/.test(pairSecret) ||
              !/^[A-Z0-9]{6}$/.test(pairCode) || this.sessions.size >= 1024 ||
              this.sessions.has(sessionId) || this.byCode.has(pairCode)) {
            return send(server, { type: "error", code: "invalid_session", message: "Invalid session parameters." });
          }
          role = "browser";
          boundSessionId = sessionId;
          this.sessions.set(sessionId, {
            pairSecret,
            pairCode,
            clientName: String(msg.clientName || "Computer").slice(0, 64),
            browserWs: server,
            phoneWs: null,
            expiresAt: Date.now() + SESSION_TTL_MS
          });
          this.byCode.set(pairCode, sessionId);
          send(server, { type: "session_ready", sessionId, pairCode, expiresIn: SESSION_TTL_MS / 1000 });
          break;
        }

        case "phone_join": {
          let sid = msg.sessionId ? String(msg.sessionId).trim() : null;
          if (!sid && msg.pairCode) {
            sid = this.byCode.get(String(msg.pairCode).trim().toUpperCase()) || null;
          }
          const session = sid ? this.sessions.get(sid) : null;
          if (!session) {
            return send(server, { type: "error", code: "not_found", message: "Pairing code not found or expired." });
          }
          if (msg.sessionId && msg.pairSecret !== session.pairSecret) {
            return send(server, { type: "error", code: "unauthorized", message: "Invalid pairing secret." });
          }
          if (session.approved) {
            return send(server, { type: "error", code: "already_claimed", message: "Session already approved by another device." });
          }
          if (session.phoneWs && session.phoneWs !== server) {
            try { session.phoneWs.close(1000, "replaced"); } catch {}
            session.phoneWs = null;
          }
          role = "phone";
          boundSessionId = sid;
          session.phoneWs = server;
          send(server, {
            type: "session_joined",
            sessionId: sid,
            pairCode: session.pairCode,
            clientName: session.clientName
          });
          send(session.browserWs, {
            type: "phone_scanned",
            deviceName: String(msg.deviceName || "Android phone").slice(0, 64)
          });
          break;
        }

        case "phone_approved":
        case "phone_rejected":
        case "sdp_answer": {
          const session = boundSessionId ? this.sessions.get(boundSessionId) : null;
          if (role === "phone" && session?.phoneWs === server && session.browserWs) {
            if (msg.type === "sdp_answer" && !session.approved) return;
            if (msg.type === "phone_approved") session.approved = true;
            send(session.browserWs, msg);
          }
          break;
        }

        case "sdp_offer": {
          const session = boundSessionId ? this.sessions.get(boundSessionId) : null;
          if (role === "browser" && session?.approved && session.browserWs === server && session.phoneWs) {
            send(session.phoneWs, msg);
          }
          break;
        }

        case "ice_candidate": {
          const session = boundSessionId ? this.sessions.get(boundSessionId) : null;
          if (!session?.approved || (server !== session.phoneWs && server !== session.browserWs)) break;
          const target = role === "browser" ? session.phoneWs : session.browserWs;
          if (target) send(target, { type: "ice_candidate", candidate: msg.candidate });
          break;
        }
      }
    });

    server.addEventListener("close", cleanupSocket);
    server.addEventListener("error", cleanupSocket);

  }
}
