# AURA AI Hotspot implementation plan

Design for play-store at `4ad1a83`, following v1.0.7. This document proposes a separate `feature/ai-hotspot` branch. No app, model repository, website or Play release changes are part of this planning step.

## What the user gets

A laptop uses one downloaded phone model for a single prompt or a streaming conversation. The phone does the computation. The text of the request and reply travels between the two devices. The laptop receives neither model weights nor an OpenRouter credential. AURA does not turn tethering on, provide internet service or require a cloud relay.

1. Connect both devices to the same trusted Wi-Fi or connect the laptop to the phone's existing hotspot. Allow operation without internet. Some phones and routers isolate peers. Show a connection diagnostic instead of claiming all tethering works.
2. From the chat model picker, under **On this device**, choose **Share a model with a computer**. Select an installed model and network. With no eligible downloads, offer **Choose a model** in the existing picker. Start with AURA Chat 1B for the first device trial.
3. Show a confirmation naming the model, network, battery implications and temporary pause of local phone inference. Wait for any active phone reply to finish or let the owner stop it. Never silently discard a draft or a running reply.
4. Tap **Start sharing** with AURA visible. Display the address, pairing instructions and a short-lived invitation. The laptop connects, the owner checks the matching code and approves on the unlocked phone. After pairing, lock the phone and continue in the laptop browser or a compatible API client.
5. Show **Sharing · model · connected computer · Stop** on the phone and a generic ongoing notification with Stop. Allow one paired computer, one selected model and one generation at a time. Stop, unpair or change network to revoke access. Changing model starts a new session.
6. Closing the laptop chat clears its in-memory transcript. Stop on the phone prevents further use. It cannot erase copies already saved on the computer. Explain this before first use.

## Transport decision

For the first working version, use an encrypted phone endpoint plus a small desktop helper. The browser experience can still be a simple chat page. The tradeoff is a helper download on the laptop. A plain HTTP page served across Wi-Fi can expose the pairing secret, prompts and responses and can itself be modified in transit. A bearer key alone does not solve this. Do not instruct users to bypass browser certificate warnings.

- Start with a small Python reference client for development. Generate a per-session TLS identity on Android using a vetted library compatible with the chosen engine. The phone displays a QR or copyable invitation containing only protocol version, exact local address, port, session ID and SHA-256 certificate fingerprint. Verify the full fingerprint before sending data, including on reconnect. Never accept a replacement over the network. No redirects, proxies, public DNS or fallback to plaintext.
- The helper creates a random client nonce and sends a pairing request during a 2-minute window. The phone generates a fresh pending challenge and returns a comparison code over that pinned connection. Show the same code on both screens. Approval applies only to the specific pending client, with a high-entropy single-use polling secret, expiry, request cap and rejection button. The code alone cannot authorize a client. Only the approved client retrieves a random 256-bit session bearer. Keep it in memory, keep only its digest on the phone, compare in constant time and rotate on every start. Never put credentials in a URL, command line, notification, logs, backup or analytics.
- The helper listens on laptop loopback only, on a dynamically allocated port. It serves bundled web assets and forwards the narrow API over pinned TLS. Issue a separate random local API key for SDKs. Have the user paste a single-use local code from the helper into the browser and exchange it for an in-memory browser credential. Validate Host and Origin, reject cross-origin browser requests and disable permissive CORS. Require authentication even on loopback. Do not proxy arbitrary hosts, paths or headers.
- For a later zero-install mode, evaluate a browser-trusted HTTPS origin or a separately designed authenticated peer connection. A self-signed IP certificate will make a normal browser flow difficult. Keep the web assets portable. For developers, a USB-only loopback forwarding experiment can isolate the inference pipeline from LAN issues. ADB is never a consumer requirement.
- Before committing to a server dependency, prove TLS identity handling, explicit bind address, bounded parsing, SSE flush, disconnect detection and release shrinking on API 31 and 36. Try Ktor CIO for the HTTP prototype. If inbound TLS is unsupported in the selected version, use an Android-compatible TLS server engine behind the same interface. No insecure production fallback.

## File map

Paths below use **K** for `android/app/src/main/java/com/hawkfranklin/aura/` and **M** for `android/app/src/main/`. All names in the new-file tables are proposed. Prefer constructor injection and app-scoped Hilt singletons for ownership and observable state. The service owns its jobs and sockets.

### Edit existing files

| File | Work |
| --- | --- |
| `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts` | Pin compatible server and TLS dependencies after the spike. Reuse coroutines, Hilt and Gson. Add an initially debug-only build flag and keep the release manifest free of experimental declarations until ready. Measure APK size and verify minified startup. |
| `M/AndroidManifest.xml` | At release readiness merge the debug service declaration, non-exported, with the justified foreground service type and permissions. Existing INTERNET, ACCESS_NETWORK_STATE, WAKE_LOCK, POST_NOTIFICATIONS and FOREGROUND_SERVICE are present. Leave WorkManager's dataSync service unchanged. |
| `K/ui/openrouter/ChatModelPicker.kt` | Add an independent sharing callback and status row beside local downloads. Do not require OpenRouter connection. The existing picker refreshes online models when connected. Ensure the sharing flow itself never calls that refresh and offer direct access from the active sharing banner. |
| `K/ui/llmchat/LlmChatScreen.kt` | Host the sharing sheet above both existing chat modes. Keep local selection and onlineMode intact. Guard restoreLocal and model changes while sharing. Preserve the existing phone session and draft. |
| `K/ui/common/chat/ChatView.kt` | Include ownership in the auto-initialization effect near line 136. Block local send while sharing, show status and Stop, and make back cleanup operate only on phone-owned instances. Restart initialization exactly once on return. |
| `K/ui/modelmanager/ModelManagerViewModel.kt` | Gate initializeModel, cleanupModel, deleteModel and replacement/import operations. Expose a snapshot of eligible downloads and a suspending release operation that awaits actual cleanup. Handle null instance, in-progress initialization, failure and cancellation. Do not pass the ViewModel to a service. |
| `K/ui/llmchat/LlmChatModelHelper.kt` | Extract engine and conversation construction into a factory. Preserve phone callbacks, sampler, image/audio, cache paths and tool behavior. Restore process-wide ExperimentalFlags in finally. Keep remote conversations out of model.instance and cleanUpListeners. |
| `K/ui/llmchat/LlmChatViewModel.kt`, `K/ui/llmsingleturn/LlmSingleTurnViewModel.kt` | Protect direct instance casts, reset, send and cancel paths with the owner check. Keep cancelProcess scoped to the initiating request. Audit task module callbacks for late completions. |
| `K/ui/common/ModelPageAppBar.kt`, `K/ui/common/chat/ModelSelector.kt` | Disable conflicting reconfiguration or switching while reserved. Show why and offer Stop sharing. The manager remains authoritative even if UI actions race. |
| `M/res/values/strings.xml`, `K/ui/home/SettingsDialog.kt` | Localize all sharing controls and errors. Update first-run privacy text and settings help. No pairing secrets in saved Compose state. |
| `PRIVACY_POLICY.md`, `play-console-assets/privacy-policy/PRIVACY_POLICY.md`, `README.md` | Explain local network transfer, retention, pairing, supported API subset, setup and limits. Coordinate the public policy at https://hawkfranklin.eu/products/aura-privacy.html before distribution. |

The navigation graph starts at ROUTE_CHAT and both modes already open ChatModelPicker. A sheet needs no new home route. Reuse Model.getPath and ModelAllowlist conversion. All four bundled entries share one Hugging Face modelId. Use the unique allowlisted modelFile stem as the public API ID, e.g. `aura-chat-1b-int4`. Reject duplicates. No changes to the allowlist, Hugging Face uploads, OpenRouter request policy, auth callbacks, history schema or Termux branch.

### Add Android files under K

| File | Responsibility |
| --- | --- |
| `inference/LocalEngineFactory.kt` | Build and close LiteRT engines and fresh conversations from immutable settings. Clean up partial initialization. |
| `inference/LocalInferenceCoordinator.kt` | Serialize ownership changes with a mutex and generation IDs. Expose read-only StateFlow. Reject stale callbacks. |
| `hotspot/SharedModel.kt` | Snapshot ID, verified path, expected size, context, sampler and backend. Recheck canonical path under app model storage, completed download and size at start. Exclude imports, partial files and remote IDs initially. |
| `hotspot/HotspotController.kt` | Coordinate UI requests, service startup, session expiry and redacted public state. No Activity references. |
| `hotspot/HotspotService.kt`, `hotspot/SharingNotification.kt` | Start foreground promptly, run in the app process, use START_NOT_STICKY, immutable Stop action, channel and privacy-safe lock screen text. |
| `hotspot/NetworkBinding.kt` | Enumerate eligible Wi-Fi and tether addresses, select explicitly, bind a single private IPv4 address, verify peer subnet, monitor topology and stop on loss or change. Exclude cellular, VPN, wildcard and public listeners. |
| `hotspot/SessionIdentity.kt`, `hotspot/PairingManager.kt` | Ephemeral TLS material, pending approvals, bearer verification, expiry, rate limits and revocation. |
| `hotspot/HotspotServer.kt`, `hotspot/ApiRoutes.kt` | Bound listener, authentication before parsing chat bodies, request and connection limits, pairing endpoints and JSON/SSE responses. |
| `hotspot/ChatProtocol.kt`, `hotspot/PromptBudget.kt` | Validate a small API subset, build text input, enforce model-specific context and format errors. |
| `hotspot/RemoteGeneration.kt` | Bridge MessageCallback to a bounded coroutine channel, propagate cancellation, serialize writes and release only after native work ends. |
| `hotspot/PowerGuard.kt` | Monotonic idle timer, request watchdog, battery and thermal checks, bounded wake lock during generation and cleanup. |
| `ui/hotspot/HotspotViewModel.kt`, `ui/hotspot/HotspotSheet.kt`, `ui/hotspot/SharingBanner.kt` | Render setup, approval, active, busy and recoverable error states. Hide invitation on backgrounding. Observe the controller after recreation. |

Add `android/app/src/debug/AndroidManifest.xml` for the prototype service and permissions. Add `K/di/HotspotModule.kt` only for interface bindings and externally constructed dependencies. Keep test doubles injectable for engine, clock, network and power state.

### Add desktop files

- `desktop/aura-link/pairing.py` handles invitation validation, TLS pinning, approval and revocation. Use a maintained TLS/HTTP stack and verify the pin on every connection.
- `desktop/aura-link/bridge.py` starts the authenticated loopback listener, opens the browser and streams without buffering. Cancel upstream when the browser disconnects. Exit on session loss.
- `desktop/aura-link/web/index.html`, `app.js`, `styles.css` provide model name, connection state, transcript, Stop, New chat and clear errors. Use fetch streaming with an incremental UTF-8 decoder and SSE framing across arbitrary chunks. Render plain text, no CDN, service worker or persistent browser storage. Send no-store and a restrictive content security policy.
- `desktop/aura-link/README.md` and `requirements.txt` document setup and pin dependencies. Provide copyable local base URL and examples for curl and Python. Package signed desktop builds after the prototype works.

## Ownership and cancellation

Use the state sequence **Off → Reserving → Starting → Pairing → Ready ⇄ Generating → Stopping → Off**. Any failure takes the stopping path and records a sanitized reason. Refuse concurrent Start. Show Ready only after the listener, approval and engine are ready.

- Reserve local inference atomically before draining the phone engine. Await outstanding initialization and cleanup callbacks. The current cleanupModel can mark cleanUpAfterInit and return early. Merely wrapping that call in withContext does not guarantee release. Never hold the mutex across a callback that needs the same mutex.
- Phone and desktop inference are mutually exclusive in v1. Keep the phone transcript and draft. If unloading loses native context, explicitly tell the user and offer to start a fresh chat or rebuild supported history before resuming. Never silently continue with missing context. OpenRouter remains independently usable on the phone.
- Start a dedicated engine using the selected model's supported configuration. The bundled defaults favor CPU. Do not force GPU. Use a fresh text-only conversation for each request. Disable tools, audio and vision. Never persist laptop turns into ChatHistorySerializer, text input history or analytics.
- On Stop, reject new requests immediately, invalidate credentials, close listeners and cancel the active request. Route client disconnect, slow reader, timeout and thermal cutoff through the same idempotent cancellation handler. Request cancelProcess once, await terminal callback, then close conversation and engine before releasing the reservation. A stuck cancellation leaves inference unavailable with a clear restart instruction. Never race a native close with generation. Ignore old callback IDs.
- Test activity recreation, task removal and process death separately. Activity recreation reconnects to current state. Explicit task removal ends sharing by design. Process death invalidates ephemeral credentials. No boot receiver or automatic restart.

## API contract and constraints

Expose only pairing routes and two authenticated inference API endpoints in the initial prototype. Add the authenticated browser extension in phase 4. Use versioned errors shaped like `{"error":{"code":"busy","message":"Model is busy."}}`. Do not expose exception messages or paths.

| Request | Behavior |
| --- | --- |
| POST /pair/start, POST /pair/status | Available only for pending pairing. Limit attempts globally and by peer. Expire approvals and invalidate on use. |
| GET /v1/models | OpenAI-style list containing only the one shared ID. No phone catalog, storage paths or account details. |
| POST /v1/chat/completions | Required model and messages, optional stream default false. Initially one text user message and optional leading system message where supported. Explicitly reject unsupported roles, parameters and modalities. |
| stream false | Return one chat.completion with stable request ID, model, created, assistant message and an accurate finish reason. |
| stream true | Flush chat.completion.chunk events with assistant role, content deltas and terminal finish reason followed by data: [DONE]. Use JSON escaping, UTF-8 and blank-line framing. A midstream error is a terminal error event, never a successful stop. |

Example request for an installed model

```json
{"model":"aura-chat-1b-int4","messages":[{"role":"user","content":"Draft a short welcome note."}],"stream":true}
```

- Return 400 for unsupported features or context overflow, 401 for expired credentials, 404 for unavailable IDs, 413 for excessive payload, 429 with Retry-After for contention and 503 for unavailable engine. Apply a provisional 64 KiB decoded body cap including chunked input, 32 messages, bounded headers, read timeouts, output buffers and a two-minute generation watchdog. Tune after measurements. No unbounded request queue.
- The pinned LiteRT-LM 0.9.0-alpha01 ConversationConfig exposes system message, tools and sampler, with no history setter in the cached public API inspected. Prove exact template support and token counting before claiming stateless multi-turn compatibility. Do not resend previous assistant answers as new user commands or synthesize previous turns by running inference again.
- Deliver single-turn streaming and one-shot first. For browser multi-turn, add a separate authenticated session endpoint (POST /aura/chat for a new turn and DELETE /aura/chat to reset) with one fresh native conversation per browser chat, a random handle bound to the approved session and explicit reset on New chat, disconnect or interruption. Serialize access with the same engine lock. Close a browser conversation before switching to stateless API mode, with confirmation. If native history import is later verified, accept full messages on the stateless endpoint and remove the need for the extension.
- Use model-specific budgets. Chat 1B and E4B default to 1,024 tokens, Vision 2B and Gemma 4 E2B to 4,096. Reserve space for formatting and output. Use a conservative byte bound with measured template overhead until a matching tokenizer is available. Reject overflow visibly and offer New chat. Never silently trim or invent usage. Verify whether the runtime exposes truncation and enforces output limits. Reject unsupported max_tokens and report uncertain endings explicitly until verified. Document supported client versions and fields.

## Android and Play release checks

- The app targets 36 with minimum 31. Start only from an explicit foreground user action. Evaluate [connectedDevice](https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device) for an active computer connection. It needs FOREGROUND_SERVICE_CONNECTED_DEVICE and an eligible prerequisite. For example, evaluate CHANGE_NETWORK_STATE if explicitly requesting a Wi-Fi network during sharing. ACCESS_NETWORK_STATE alone is insufficient. Validate the actual use case, including tether mode, before selecting the type. If it does not qualify, ship foreground-only initially or separately assess specialUse. Do not borrow the download service type.
- Follow [Play foreground service declarations](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en) for the chosen type, including the demonstration video, user benefit, why interruption matters and visible Stop. Review the listing and Data safety answers against actual flows. No claim of approval in advance.
- Check [local network protections](https://developer.android.com/privacy-and-security/local-network-permission) on Android 16 opt-in and newer platform/target combinations. Incoming TCP is covered where enforced. Handle denial and revocation, including ACCESS_LOCAL_NETWORK when applicable. Never switch to a public address. Do not assume tethering appears as the default Wi-Fi network.
- Screen lock and [Doze](https://developer.android.com/training/monitoring-device-state/doze-standby) are different conditions. A foreground service cannot guarantee network access during deep idle. Request notification permission with context. For this design, require visible notification controls for background sharing. Avoid blanket battery exemptions and continuous Wi-Fi locks. Hold a timed partial wake lock only for active work and release in finally.
- Initial defaults for testing are a 15-minute authenticated idle timeout, stop on severe thermal status and stop below 15% battery when unplugged. Polling and unauthenticated traffic must not prolong sharing. Show reasons for shutdown. Validate thresholds with measured battery and thermal data.

Suggested disclosure

> Sharing lets the computer you approve send text to a downloaded model on this phone and receive its replies over your local network. The computer can keep a copy. AURA does not add these messages to your phone’s chat history or forward them to OpenRouter. Sharing uses battery and may warm your phone. Stop sharing at any time from AURA or the notification.

## Implementation sequence and acceptance tests

1. **Feasibility branch.** Confirm server TLS, release shrinking, pairing and disconnect detection with a fake token producer. Separately run Chat 1B through a fresh conversation and cancel it. Record model initialization time, memory, time to first text and tokens per second. Resolve foreground service eligibility before committing to locked operation.
2. **Ownership refactor.** Add coordinator and factory with sharing disabled. Run existing local chat, Prompt Lab, image/audio, history, model deletion and OpenRouter regression checks. Verify no second engine on rapid switching.
3. **Private API.** Connect the authenticated helper to one real model. Test one-shot, SSE, cancellation and a second request after cancellation. Confirm no phone or online history leaks into the answer.
4. **Phone and browser UI.** Implement setup, approval, Stop, session chat and error recovery. Confirm laptop use without internet. Test separate desktop API and browser modes.
5. **Locked-screen qualification.** Hand a debug APK and `docs/ai-hotspot-device-test.md` to the separate device tester. On Pixel 7 and at least one other Android vendor, test trusted Wi-Fi and mobile hotspot independently. Test a request already running at lock, new requests after 1, 5 and 12 minutes locked, idle expiry after 15 minutes, forced Doze, plugged/unplugged, phone switching network, notification Stop and client loss. Record failures by device/network. Treat USB tethering as experimental until separately verified.
6. **Release review.** Run `cd android && ./gradlew testDebugUnitTest lintDebug assembleDebug`, verify a minified internal Play build, review merged permissions, privacy pages and disclosures. Include no credentials or real transcripts in test evidence. Keep the feature disabled for production until the supported connection paths and recovery cases pass. Decide version and rollout separately.

Proposed new automated test files under `android/app/src/test/java/com/hawkfranklin/aura/`

| File | Required assertions |
| --- | --- |
| `inference/LocalInferenceCoordinatorTest.kt` | Initialization vs Start, phone send vs reserve, stale callbacks, failed cleanup, double Stop, delete while shared. |
| `hotspot/PairingManagerTest.kt`, `hotspot/NetworkBindingTest.kt` | Wrong peer, replay, expired approval, rate limits, key revocation, wildcard/VPN refusal, interface switch. |
| `hotspot/ChatProtocolTest.kt`, `hotspot/PromptBudgetTest.kt` | Model collisions, unsupported fields, excessive input, multilingual boundaries, framing and context overflow. |
| `hotspot/RemoteGenerationTest.kt`, `hotspot/HotspotServerTest.kt` | Slow reader, disconnect, midstream errors, timeout, contention, late callback, isolation, no false success. |
| `hotspot/PowerGuardTest.kt` | Clock changes, idle cutoff, thermal/battery shutdown, release of locks on every exit. |

Add `desktop/aura-link/tests/test_bridge.py` for pin mismatch, redirects, cross-origin requests, missing local auth, fragmented Unicode SSE and cancellation. Add `android/app/src/androidTest/java/com/hawkfranklin/aura/hotspot/HotspotServiceTest.kt` for service lifecycle, notification Stop and recreation with a fake engine. Hardware and deep idle still require physical tests.

Deferred features include mDNS, multiple clients, file access, remote model downloads, OpenRouter forwarding, paid APIs, Termux, MCP and remote shell execution. Each would expand what the paired computer can access.
