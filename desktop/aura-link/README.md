# Developer API desktop helper

For browser-only pairing, use [AURA Link](../../README.md#connect-a-computer-with-aura-link). The steps below are for the separate Developer API mode.

This preview pairs one computer with one downloaded model in **AURA Debug**. Python 3.10+ with SSL and a modern browser are sufficient. No pip packages, ADB connection, cloud account or internet access are needed after download. Keep all files in this directory together.

## Pair the computer

1. Use the same trusted Wi-Fi or connect the computer to your phone’s existing mobile hotspot. Avoid guest networks with peer isolation. Allow notifications for AURA Debug.
2. Open the chat model picker → **AI Hotspot · Share with a computer**. Select a completed download and the private address on the computer’s subnet. Start with Chat 1B. E4B is available after its larger download completes, subject to device memory and runtime support.
3. Select **Developer API** and choose **Start local API sharing**. If Android prompts for notification access, grant it and tap Start again. Wait for the invitation. The two-minute pairing window starts when the listener is created.
4. From this directory on the computer run `python3 bridge.py` (Windows can use `py -3 bridge.py`). Paste the entire `aura1://…` invitation into the terminal. Copy directly from the phone using a trusted clipboard or use a QR reader that outputs text. The helper accepts text and has no camera dependency.
5. Compare the six digits shown in the terminal with the phone. Reject an unexpected request or mismatch. Approve on the unlocked phone only when both match.
6. The helper opens a browser tab and signs in automatically. If the tab does not open, use the printed loopback URL and enter the unused **one-time browser code** from the terminal. Keep the helper running and the terminal private. The API key is separate. Do not paste the invitation into a browser or use certificates from other sources.
7. Use **New chat** to release the current browser conversation. Stop an active response with **Stop**, then choose **New chat**. To end sharing, tap Stop in AURA or its notification and quit the helper with Ctrl+C. Same-tab reloads reuse the session. After a disconnect, restart sharing and the helper for a fresh pairing.

The phone uses a fresh TLS certificate per session. The helper checks the invitation fingerprint before each HTTP request. Only the local browser-to-helper hop uses HTTP on loopback. Anyone with the local API key on your computer can use the running helper. Avoid recording the terminal. The browser code works once. No chat database is created by the helper. The paired computer can still save content.

## API use

Before using a script, choose **New chat** if the browser already has an active conversation. In another Bash terminal set the base and the private local key printed by AURA Link. Use the exact model ID returned by the list request.

```bash
read -rp 'Local API base URL including /v1 > ' AURA_BASE
read -rsp 'Local API key > ' AURA_KEY
echo
curl --noproxy '*' -sS "$AURA_BASE/models" -H "Authorization: Bearer $AURA_KEY"
```

Example for AURA Chat 1B

```bash
curl --noproxy '*' -N "$AURA_BASE/chat/completions" \
  -H "Authorization: Bearer $AURA_KEY" \
  -H 'Content-Type: application/json' \
  -d '{"model":"aura-chat-1b-int4","stream":true,"messages":[{"role":"user","content":"Write a short welcome note."}]}'
unset AURA_KEY
```

Use `"stream":false` for a single JSON response. Use these commands on a trusted single-user machine because curl can expose arguments to local process viewers. The E4B ID is case-sensitive, `aura-4-E4B-it-abliterated`.

- This is a subset of OpenAI Chat Completions. Each API call has one user message, optionally preceded by a system message. No previous assistant turns, files, tools, sampling flags or `max_tokens`. SSE ends with `[DONE]` on success. An error event or an incomplete stream is a failed request.
- The browser uses its own in-memory multi-turn session. The phone keeps a single conversation and accepts one generation at a time. HTTP 409 means clear the browser chat first. HTTP 429 means busy. Wait for native cleanup before retrying.
- Requests are limited to 64 KiB, with a smaller model-specific context budget. Input bytes, template allowance and runtime decode counts provide an estimate. A length indication is approximate. Shorten the prompt or start a new chat when the context fills.
- The service stops on address loss, notification denial, severe heat, low battery while unplugged, task removal or 15 minutes idle. Locking the screen is supported by design. Deep sleep, network isolation and device power management can interrupt sessions. Generation has a two-minute watchdog. If native cancellation stalls, restart AURA before pairing again.
- A missing address can indicate an unsupported interface, VPN, blocked network permission or IPv6-only connection. No public, wildcard or remote relay mode is provided.
