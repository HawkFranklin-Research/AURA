# AURA 1.0.8 (26) release candidate

This release enables hosted AURA Link and adds AURA 4 E2B IT (Abliterated) as a 5.07 GB download. The Developer API and its browser helper remain debug-only while the intermittent chat hang is investigated. The model runs on the phone. AURA Link uses the website and Cloudflare for pairing, then sends chat directly over WebRTC.

## Personal smoke test

1. Use the signed bundle via a Play testing track to exercise the release package. The debug APK can run alongside the existing installation for a quick local check.
2. Find the new E2B entry in the local model picker. Download it, switch offline and generate a reply. If memory is tight, record whether download completed and whether initialization or generation failed. Repeat separately for E4B.
3. Share Chat 1B through AURA Link. Scan a physical QR code, approve the matching computer and stream a reply. Lock during a reply, then send another request while the screen is off. Use the notification to stop sharing.
4. Before sharing, record a distinct phrase in a fresh phone chat. Use a different phrase in the browser. After stopping, send a simple exact-word prompt in the phone chat. Verify the first reply and confirm the phone retains only its own chat context.
5. Open a new OpenRouter chat on the Play-distributed build. Check browser authorization, return to AURA and generation with a free model. Verify the Developer API tab is absent in the release build.

## Play Console foreground service declaration

**Connected device — AURA Link.** The user starts sharing in AURA and approves a specific computer. The Android phone runs a downloaded model in response to browser requests and streams results to that computer. This service keeps the approved session responsive while the user works at the computer, including when the phone screen is locked. Deferral delays pairing. Interruption can terminate a reply and require pairing again. A persistent notification identifies the running session and offers Stop. The in-app Stop button ends the same session. AURA also stops sharing after inactivity.

Demonstrate the in-app start, phone approval, browser reply, notification and Stop in the declaration video. Use a synthetic prompt and hide temporary pairing values. The existing model-download foreground service uses a separate data sync declaration. Review the live listing, hosted privacy policy and Data safety disclosures before rollout. [Play Console foreground service requirements](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en-EN)
