# AI Hotspot handoff

Status — untested on device. Use the [AURA Link guide](../desktop/aura-link/README.md). The separate debug package is com.hawkfranklin.aura.debug. Keep the production installation intact. Record OS, device, build commit, model, transport and result for each check. Use synthetic prompts. Exclude invitations, codes, IPs, keys, terminal output and real chats from screenshots. Pairing controls use screenshot protection.

- Confirm the model picker lists all four local models, including E4B. Confirm sharing only offers completed downloads. Check no OpenRouter account is needed. Start with Chat 1B.
- Try notifications denied and granted. Verify phone chat drafts survive starting and stopping. Check sharing cannot interrupt an active phone reply. Confirm the status banner, notification Stop and re-entry after backgrounding.
- Pair over trusted Wi-Fi, then repeat over the phone’s hotspot without internet. Verify rejection, expiry, fresh invitation after restart, wrong fingerprint, mismatched code and a second computer. Confirm the old API key fails after Stop.
- Run streaming and one-shot calls, a second concurrent request and a browser session with two related turns. Check New chat, browser Stop, a closed tab, a disconnected laptop, emoji, context overflow and an unknown model. Check that laptop messages never appear in phone history and phone text never appears in laptop context.
- Lock during generation, then start new requests after 1, 5 and 12 minutes locked. Separately check 15 minutes idle, Doze, charging, battery saver and network loss. Record time to first token, model load time and any stalls. Avoid deliberately overheating the device.
- Repeat with the E4B download. Document unsupported models and memory failures separately. Verify model deletion, history restoration, Prompt Lab, local images and audio and independent OpenRouter chat after Stop.
- Confirm no sharing controls or service in a release build. Before enabling release distribution, review foreground service eligibility and Play declarations, privacy website, data disclosures, local network permissions and cross-device results. No release approval is implied.
