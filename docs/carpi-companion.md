# Capri for Android

Fast now starts a transparent, non-touchable companion layer instead of a floating control panel. The microphone starts with the session; there is no per-turn screen button. Routine explicit spoken commands run locally, and cloud turns automatically attach a small current-window screenshot and navigation labels when Android permits it. Protected or unsupported windows are not captured; image-incompatible models fall back to text labels. Say "stop listening" to pause, "end session" to stop, or use the ongoing notification / Quick Settings tile. Screen lock and Accessibility disconnection terminate the session.

The pet moves around the screen independently, sits on bounds reported by visible controls, grips display edges, crouches and sleeps. Native rendering uses CapriCore's registered anchor coordinates for the authored seated, standing, wall, ceiling, sleep, blink and mouth sprites. Movement is visual only and never blocks touch input. During a phone action the pet moves toward the validated control. The local geometry used for idle perches is not uploaded.

The original Joyride design uses an asynchronous WebRTC peer, a non-touchable overlay and Android gesture dispatch. Fast uses the documented Sign in with ChatGPT plan route instead; audio/video input is not supported on that route. The device performs speech recognition and TTS. Common commands bypass the network; speech for normal cloud responses streams in phrases; captures are downscaled and model navigation is bounded to fresh verified targets. Full SkyDive transport latency cannot be guaranteed. The original SkyDive option remains independent. Plan quotas apply.

Routine navigation actions need no confirmation clicks. Exact dictated text may be entered in a non-sensitive focused field; protected screens, permissions, financial and destructive actions and message submission are blocked. Android Accessibility click is attempted first; if it fails, a bounded gesture can target the same verified node. No model-supplied arbitrary coordinates are executed. A manual touch cancels the current task.

Private artwork comes from [CapriCore sprite and pose catalogs](https://github.com/CapriChooms/CapriCore/blob/main/docs/character-assets.md). Review the original asset terms before redistribution. Public CI builds with fallback PNGs and approved private artwork is packaged separately.

[Upstream Joyride](https://github.com/fundotinc/joyride) · [Plan limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)
