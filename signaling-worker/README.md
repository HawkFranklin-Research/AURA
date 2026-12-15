# AURA Link pairing server

## Cloudflare deployment

The public page stays on GitHub Pages. Both clients use `wss://aura-link-signaling.vatsal1804.workers.dev/`. The Worker accepts the production browser origin and native clients without an Origin header. Origin checks do not authenticate a peer. A short-lived session and explicit phone approval are required. The QR secret or six-character code expires after two minutes. Keep pairing data out of logs.

Use Node.js 22+, Wrangler 4 and an authenticated Cloudflare account. Run from this directory. Review the account and Worker name before deploying. Do not commit credentials.

```bash
npm ci --ignore-scripts
npx wrangler@4 whoami
npx wrangler@4 deploy --dry-run
npx wrangler@4 deploy
curl -fsS https://aura-link-signaling.vatsal1804.workers.dev/
SIGNAL_URL=wss://aura-link-signaling.vatsal1804.workers.dev/ node src/smoke.js
```

The HTTPS response only checks reachability. The synthetic smoke check creates two sessions, one per pairing method, and exchanges simulated WebRTC offers and answers. A real phone test is still required. If moving hosts, update Android’s AuraLinkProtocol.kt and the website’s js/protocol.js together, bump the service worker cache, redeploy the site and rebuild the debug APK.

The `PAIRING_HUB` binding uses a SQLite-backed Durable Object class eligible for Workers Free. Keep migration history intact. Active sessions are in memory and may disappear on restart. There is no scheduled job for AURA. The site’s DNS stays with the existing provider. No separate signaling DNS record is needed on workers.dev.

## Monitoring

In Workers & Pages select **aura-link-signaling** and inspect requests, exceptions and Durable Object usage. The account overview includes other applications, staging and scheduled invocations. An observability event can represent an invocation or an additional application log. Compare the same UTC interval, grouped by service and trigger. Avoid collecting pairing frames or logging credentials. If using Cloudflare API MCP, verify the account with `whoami` first and use only aggregate queries. MCP is optional for deployment and unnecessary for chat.

Check [Workers pricing](https://developers.cloudflare.com/workers/platform/pricing/), [Durable Object limits and pricing](https://developers.cloudflare.com/durable-objects/platform/pricing/) and [Workers Logs](https://developers.cloudflare.com/workers/observability/logs/workers-logs/) before expanding the preview. The free Workers allowance is 100,000 requests per day across the account. Durable Objects have separate request and duration limits. Exhaustion can interrupt new pairing. No paid plan is required for this configuration.

## Hostinger VPS or another Linux server

This alternative requires changing both client endpoints. Use one Node.js 22+ process. Sessions live in memory for up to two minutes. Running multiple independent processes will split pairing state.

1. Copy this directory without node_modules to /opt/aura-signal on a VPS, install dependencies with `npm ci --omit=dev --ignore-scripts`, and run `npm start` under an unprivileged service account. The provided systemd unit assumes the account aura-signal exists and Node is /usr/bin/node.
2. Confirm the local handshake with `node src/smoke.js`. It uses only synthetic sessions and simulated SDP messages.
3. Keep the existing aura CNAME. In the hawkfranklin.eu DNS zone create an A record named `signal.aura` pointing to the VPS public IPv4 address. Add AAAA only for working IPv6. Wait for authoritative resolution.
4. Merge the provided site block into the existing Caddy configuration and validate before reloading. Allow inbound TCP 80 and 443 for certificate issuance and HTTPS. Keep port 8787 loopback only. Preserve other sites. Avoid request body, pairing frame and credential logging.
5. Verify HTTPS and run `SIGNAL_URL=wss://signal.aura.hawkfranklin.eu/ node src/smoke.js` before the physical WebRTC test. A successful handshake does not establish an actual WebRTC connection or a successful model reply.

## Scope

The pairing server receives IPs, pairing codes, device and model labels, SDP and ICE details. The intended chat protocol uses the direct WebRTC channel after approval. The server has no chat inference API. Treat this as a preview pending device testing and operational review.
