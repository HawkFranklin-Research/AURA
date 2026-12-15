# AURA

**Android Utility for Runtime AI** by HawkFranklin Research

AURA is an ad-free Android app for chatting with AI models on your phone. Download a model once and run it offline with LiteRT-LM. You can also connect your own OpenRouter account for optional online text chat.

AURA 1.0.8 adds AI Hotspot to the release candidate. Use the debug APK for a side-by-side install with the [Play Store app](https://play.google.com/store/apps/details?id=com.hawkfranklin.aura). Developer API remains a debug feature.

## Choose how to chat

| Mode | Where the model runs | What you need |
| --- | --- | --- |
| On this device | Android phone | A downloaded model. Chat works offline. |
| Online · OpenRouter | Third-party inference provider | Internet and an OpenRouter account |
| AI Hotspot · AURA Link | Android phone, with chat in a computer browser | AURA 1.0.8, a downloaded model, internet for pairing and a direct network path |
| AI Hotspot · Developer API | Android phone, with a local API on the computer | AURA Debug, a downloaded model, a trusted local network and the desktop helper |

On the phone, use **Chat** for conversations, **Ask Image** with a compatible model, or **Prompt Lab** to experiment with prompts. Search saved chats, rename conversations or export Markdown. Online chat supports streaming, Stop, Retry and continuation when the output limit cuts an answer short. A context budget limits how much history accompanies each online request.

## Start with a local model

Use Android 12 or newer. We recommend at least 8 GB of RAM and a recent processor such as Tensor G2 or Snapdragon 8 Gen 1. Model size on disk does not predict peak RAM. Start with Chat 1B on memory-constrained devices.

Open the chat model picker, choose **On this device**, download a model and wait for completion. Select it and send a message. Only completed downloads can be shared.

| Model | Approximate download | File in the model repository |
| --- | ---: | --- |
| AURA Chat 1B | 584 MB | `aura-chat-1b-int4.litertlm` |
| AURA Vision 2B | 3.66 GB | `aura-vision-2b-int4.litertlm` |
| Gemma 4 E2B | 2.59 GB | `aura-gemma-4-e2b-it.litertlm` |
| AURA 4 E2B IT (Abliterated) | 5.07 GB | `aura-4-E2B-it-abliterated.litertlm` |
| AURA 4 E4B IT (Abliterated) | 3.66 GB | `aura-4-E4B-it-abliterated.litertlm` |

The [bundled catalog](android/app/src/main/assets/model_allowlist.json) selects files from [HawkFranklin-Research/AURA-models](https://huggingface.co/HawkFranklin-Research/AURA-models). Each entry uses `modelId` for the repository, `commitHash` for the revision and `modelFile` for the path. The download URL follows `https://huggingface.co/{modelId}/resolve/{commitHash}/{modelFile}`. The abliterated E2B and E4B variants use `aura-4-e2b-it-abliterated-v1` and `aura-4-e4b-it-abliterated-v1`, respectively. The other three use `main`. Upload and verify a new file before adding its catalog entry. Uploading weights alone does not update an installed app’s bundled list.

## Connect a computer with AURA Link

1. Start with the computer and phone on the same trusted Wi-Fi network or connect the computer to the phone’s hotspot. Both devices need internet during setup.
2. On the computer, open **[aura.hawkfranklin.eu](https://aura.hawkfranklin.eu/)**. Wait for a QR code. Leave the tab open.
3. In AURA, open the chat model picker → **AI Hotspot** → **AURA Link**. Choose a downloaded model. Enable notifications if prompted so you can stop sharing.
4. Tap **Scan QR code** and point the phone at the computer. Alternatively, display the six-character code on the website, enter it on the phone and tap **Connect with code**.
5. Approve only the computer you expect. Once connected, type in the browser. No terminal, API key or second browser login is required.
6. Use **Stop** in the browser to interrupt a reply and **New chat** to start over. End the session with **Stop sharing** on the phone or Stop in its notification.

Sharing reserves the local model for one computer. Phone chat pauses while sharing. Computer conversations stay separate from phone history. The foreground service supports screen-off use, subject to Android power management. Sharing has a 15-minute idle limit and battery and temperature safeguards.

### How pairing works

The [GitHub Pages frontend](https://github.com/HawkFranklin-Research/aura.github.io) and [Android peer](android/app/src/main/java/com/hawkfranklin/aura/hotspot/WebRtcLinkSession.kt) contact the [Cloudflare signaling Worker](signaling-worker/README.md) at `wss://aura-link-signaling.vatsal1804.workers.dev/`. A Durable Object matches short-lived sessions and forwards approval and WebRTC connection details. Pairing expires after two minutes.

After approval, the browser and phone negotiate an encrypted, ordered WebRTC DataChannel named `aura-chat-v1`. Chat text and streamed replies travel directly between peers. There is no TURN relay fallback. Direct connectivity depends on network conditions. The phone performs inference. The hosted page can cache its interface, but fresh pairing still needs the signaling service.

### If connection fails

| Symptom | What to check |
| --- | --- |
| No QR code | Reload the HTTPS page. Check the Worker and WebSocket registration. A cached page or HTTP 200 alone cannot confirm pairing. |
| Phone still contacts the old signaling hostname | Install the latest preview APK and reopen the site. Both clients need the same endpoint. |
| Expired code or rejected request | Request a fresh session in the browser. Never share pairing details in a report. |
| Approval succeeds but chat never connects | Check whether guest Wi-Fi, client isolation or firewall rules block direct connections. Try a trusted network that permits peer traffic. |
| Phone too warm or model unavailable | Let the device cool, check battery and finish the model download. Try Chat 1B first. |
| No internet during setup | Use the Developer API on a trusted local network after downloading the model and helper. |

## Developer API and offline desktop chat

Choose **Developer API** in AI Hotspot, select the network interface and tap **Start local API sharing**. On the computer, run the [desktop helper](desktop/aura-link/README.md) with Python 3.10 or newer.

```bash
cd desktop/aura-link
python3 bridge.py
```

Paste the phone invitation into the helper. Compare the six digits and approve on the phone. The browser opens and signs in automatically. Same-tab reloads reuse the session. Keep the terminal private and running. The developer invitation and comparison digits are separate from the hosted website’s six-character code.

The helper exposes a loopback API with bearer authentication. Use `GET /v1/models` for the shared model ID and `POST /v1/chat/completions` for a single JSON reply or a stream with `stream: true`. The stream uses server-sent events and ends with `[DONE]`. Only one generation runs at a time. See the [API examples](desktop/aura-link/README.md#api-use) for request formats and limits. Stop sharing and quit the helper with Ctrl+C when finished.

## OpenRouter and privacy

Choose **Online · OpenRouter**, review the disclosure, sign in through the browser and authorize the connection. AURA uses PKCE and Android Keystore-backed credential storage. Choose `openrouter/free` for automatic selection or a listed `:free` model. AURA requests zero price ceilings. Availability, rate limits and the model serving a request can vary.

- **Local chat** runs on the phone. Model downloads contact Hugging Face.
- **Online chat** sends the prompt and selected online history to OpenRouter and its inference provider. Provider retention and training policies vary. AURA does not require zero data retention.
- **AURA Link** uses GitHub Pages for the site, Cloudflare for pairing and STUN services for connectivity. Setup can reveal IP addresses, device and model labels, pairing data and network details. The approved computer receives replies and can save them. Sharing does not expose your OpenRouter credentials.
- **Developer API** uses a temporary certificate fingerprint for the phone connection. Keep invitations, login links and local keys private. Ending sharing cannot remove copies saved on the computer.

Read [AURA’s privacy policy](PRIVACY_POLICY.md), [OpenRouter’s privacy policy](https://openrouter.ai/privacy), [authentication setup](docs/openrouter-integration.md) and the [release privacy checklist](docs/openrouter-privacy-and-release.md).

## Build and verify

Use JDK 17, Android SDK 36 and the Gradle wrapper. The preview package is `com.hawkfranklin.aura.debug`. Production uses `com.hawkfranklin.aura`.

```bash
cd android
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. Record the commit and SHA-256 when testing. The 1.0.8 build uses version code 26. With the release keystore configured, `./gradlew :app:bundleRelease` produces the signed bundle at `android/app/build/outputs/bundle/release/app-release.aab`.

### Preview status on 15 December 2026

- Previous Pixel 7 checks covered local chat after backgrounding, desktop helper auto-login, same-tab reloads, API calls and brief locked-screen use through the helper.
- The hosted website and Cloudflare Worker are deployed. Synthetic clients passed manual-code and QR-secret signaling, including simulated offer and answer exchange. These checks do not exercise a camera, WebRTC DataChannel connectivity or model inference.
- **Pending on the updated APK** — complete both hosted pairing paths on a phone, stream a real reply, test cancellation, lock and resume, confirm isolation and stop sharing. Verify E2B and E4B separately. Follow the [device checklist](docs/ai-hotspot-device-test.md). The explicit website demo is simulated.

## Operations and release

The frontend deploys through GitHub Actions. Its DNS record points to GitHub Pages. The Worker has its own free Cloudflare hostname and requires no extra Hostinger DNS record. See the [deployment and monitoring guide](signaling-worker/README.md) for quotas, smoke checks and the optional VPS setup. Cloudflare account totals include unrelated projects. Filter by Worker before attributing usage to AURA.

For Play releases, review [the 1.0.7 release notes](docs/release-1.0.7.md), signing and App Links, the store listing and screenshots, content rating, Data safety, permissions and target API requirements. Verify a Play-signed build on a testing track. Follow the [1.0.8 release checklist](docs/release-1.0.8.md) before publishing AI Hotspot.

## Roadmap

Possible future work includes document chat with retrieval, multilingual translation, voice actions and a floating assistant. These are proposals. See the [original Hotspot plan](docs/plans/ai-hotspot.md) for design history.
