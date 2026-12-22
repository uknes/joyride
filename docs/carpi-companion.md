# Capri for Android

Package: `com.wyndrix.carpi` (debug: `com.wyndrix.carpi.debug`). The internal
Kotlin namespace remains unchanged to avoid destabilizing the accessibility,
WebRTC and native command runtime. This is an independent install, not an
in-place upgrade of Joyride.

## Artwork

CapriCore's [character asset notice](https://github.com/CapriChooms/CapriCore/blob/main/docs/character-assets.md)
and [licensing policy](https://github.com/CapriChooms/CapriCore/blob/main/docs/licensing.md)
say its code license does not cover character artwork, including the supplied
icon. This branch uses an original monogram and does not redistribute those
assets. If you have the right to use them, download a PNG from
[CapriCore's sprite catalog](https://github.com/CapriChooms/CapriCore/tree/main/assets/capri/sprites/v1)
(e.g. capri-neutral.png or capri-idle-happy.png) and select **Import avatar** on
the welcome screen or **Import Capri artwork** in the home menu. The selected
image is decoded with a bounded size and stored privately on the device.
Reset avatar removes that private copy. Nothing is automatically uploaded.
Pose animation and voice identity are not implemented in this milestone.

## Next controller: subscription-backed ChatGPT

There is now an official [Sign in with ChatGPT open-source flow](https://developers.openai.com/siwc/token-sharing-open-source).
It supports eligible plan-backed Responses requests without a separate API key.
It requires dynamic client registration, its own user consent, and a stable
opaque host ID. Do not reuse the legacy SkyDive token or borrow another
application's OAuth client ID for this flow.

The [preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)
explicitly exclude audio/video inputs and native computer use. Responses supports
text, image inputs when the model supports them, and custom function tools.
It does not grant access to the user's existing ChatGPT chat history.
The official [Realtime WebRTC guide](https://developers.openai.com/api/docs/guides/realtime-webrtc)
requires API project credentials. We therefore cannot simply switch the current
SkyDive SDP endpoint to an Instant model.

Proposed native implementation:

1. Register Capri through official OSS OAuth; store per-account issued client
   ID, refresh token and access token securely, validate ID token and scopes.
2. Discover eligible models and stream Responses over HTTPS/SSE. Persist
   conversation history locally, since preview requests require store=false.
3. Use Android speech recognition/TTS only with user consent; do not assume
   subscription access includes realtime voice.
4. Add custom phone tools to the model. Screen snapshots, when explicitly
   shared, are separate image inputs. Route confirmed, allowlisted tools through
   existing command validation, freshness gates and Accessibility safeguards.
   Stop on screen lock, grant revocation or session timeout.
5. If a separate peer transport is needed, own the signaling and WebRTC
   connection between trusted user-controlled components; the model API itself
   still uses its documented transport. No remote control server is necessary
   for an on-device direct HTTPS design.

Status: legacy SkyDive transport remains unchanged and visibly labeled. The
normal-chat shortcut launches the official site; it is not an integrated model
or controller. No new credentials, inference requests or access bypass were
introduced. A separate `PlanResponses` transport now implements model discovery and text SSE streaming for a scoped SIWC grant, with unit-test fixtures. It is intentionally not wired to the UI until separate OAuth registration, ID-token verification, and encrypted storage are implemented. New provider integration is not complete.
