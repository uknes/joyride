# Capri for Android

Fast starts a foreground microphone session with a movable Accessibility overlay, rather than a chat transcript. Tap Mic for hands-free turn-taking; Pause stops recognition and speech, and × ends the session. Screen + mic explicitly shares a single screenshot with the next utterance. Protected/unsupported screens fail closed. Screenshot pixels are not retained in local history. Android speech recognition and TTS may use the installed provider's network. Fast stops when the screen locks or Controls disconnect.

Fast uses the documented Sign in with ChatGPT OSS plan route with independent OAuth credentials. The account model list determines available models; Instant/Fast/Mini/Nano name hints prioritize speed but do not guarantee entitlement. The supported API does not provide live audio/video or native computer use with this grant, so local speech and one-shot screen context replace streaming transport. SkyDive remains an independent WebRTC option. Quotas apply.

Phone actions require confirmation; native intent actions open apps, settings, search, maps, timer, dialer and SMS draft. Back, scrolling and exact-label taps use the existing separately confirmed and target-validated accessibility controls. Fast is not an autonomous multi-step computer-use model.

The character renderer uses the authored blink and speech clips from CapriCore's runtime-sprite-set.json, with native state-driven glow effects. Original images must be supplied privately under private-art/res/drawable-nodpi: capri_face, capri_neutral, capri_happy, capri_attentive, capri_thinking, capri_blink_half, capri_blink_closed, capri_mouth_small, capri_mouth_round and capri_mouth_wide, all PNG. Public CI substitutes distinguishable fallback PNGs. Review CapriCore artwork rights before redistribution.

[CapriCore animation catalog](https://github.com/CapriChooms/CapriCore/blob/main/assets/capri/sprites/v1/runtime-sprite-set.json) · [Asset terms](https://github.com/CapriChooms/CapriCore/blob/main/docs/character-assets.md) · [Plan limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)
