// Single-process adapter for a VPS behind a local TLS reverse proxy.
import { createServer } from "node:http";
import { WebSocketServer } from "ws";
import { PairingHub } from "./index.js";

const hub = new PairingHub();
const server = createServer((req, res) => {
  res.writeHead(req.url === "/" ? 200 : 404, {
    "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store"
  });
  res.end(req.url === "/" ? "AURA Link Signaling Service (WebSocket only)" : "Unknown route");
});
const sockets = new WebSocketServer({ noServer: true, maxPayload: 65536, perMessageDeflate: false });
const attempts = new Map();
setInterval(() => attempts.clear(), 60000).unref();

server.on("upgrade", (req, socket, head) => {
  const origin = req.headers.origin;
  const ip = req.headers["x-real-ip"] || socket.remoteAddress;
  const count = (attempts.get(ip) || 0) + 1;
  attempts.set(ip, count);
  if (req.url !== "/" || (origin && origin !== "https://aura.hawkfranklin.eu") ||
      count > 30 || sockets.clients.size >= 1024) {
    socket.end("HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n");
    return;
  }
  sockets.handleUpgrade(req, socket, head, ws => hub.attach(ws));
});
server.listen(Number(process.env.PORT || 8787), "127.0.0.1");
