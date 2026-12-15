# AURA Link pairing server

The public page stays on GitHub Pages. The phone and browser both use `wss://signal.aura.hawkfranklin.eu/`. This is a separate service. Pointing that name at the static site cannot handle a WebSocket upgrade.

## Hostinger VPS or another Linux server

Use one Node.js 22+ process. Sessions live in memory for up to two minutes. Running multiple independent processes will split pairing state.

1. Copy this directory without node_modules to /opt/aura-signal on a VPS, install dependencies with `npm ci --omit=dev --ignore-scripts`, and run `npm start` under an unprivileged service account. The provided systemd unit assumes the account aura-signal exists and Node is /usr/bin/node.
2. Confirm the local handshake with `node src/smoke.js`. It uses only synthetic sessions and simulated SDP messages.
3. Keep the existing aura CNAME. In the hawkfranklin.eu DNS zone create an A record named `signal.aura` pointing to the VPS public IPv4 address. Add AAAA only for working IPv6. Wait for authoritative resolution.
4. Merge the provided site block into the existing Caddy configuration and validate before reloading. Allow inbound TCP 80 and 443 for certificate issuance and HTTPS. Keep port 8787 loopback only. Preserve other sites. Avoid request body, pairing frame and credential logging.
5. Verify HTTPS and run `SIGNAL_URL=wss://signal.aura.hawkfranklin.eu/ node src/smoke.js` before the physical WebRTC test. A successful handshake does not establish an actual WebRTC connection or a successful model reply.

## Cloudflare alternative

The existing Worker entry point shares PairingHub with the Node adapter. Use a separate deployment target only when configured for the correct hostname and valid TLS. For a new deployment confirm Durable Object plan and migration support. Do not run two independent hubs behind the same hostname.

## Scope

The pairing server receives IPs, pairing codes, device and model labels, SDP and ICE details. The intended chat protocol uses the direct WebRTC channel after approval. The server has no chat inference API. Treat this as a preview pending device testing and operational review.
