# Capri for Android

The launcher opens Fast. Choose SkyDive from the model menu for the original WebRTC controller. Fast and SkyDive store independent credentials. This build uses com.wyndrix.carpi, separate from the earlier com.wyndrix.carpi.debug app.

## Fast

Continue with ChatGPT opens the system browser. Approve the account registration and return to Capri. The app verifies the OpenID token and checks plan scopes. The picker loads visible models for this account. Default selection prefers labels containing Instant, Fast, Mini or Nano, then the first available entry. These are name hints, not a measured speed guarantee. Plan limits apply.

Fast sends the latest 12 exchanges from local preferences plus the new message to the Responses endpoint. New chat clears history. Sign out attempts to revoke the refresh token and clears local credentials and history. The installation keeps its registration for reauthorization. Speech recognition and speech synthesis use Android providers, which may use a network connection.

Phone commands require confirmation. App launch, settings, web and map search, dialer, SMS composer, timer and Home use Android intents. Back, scroll and exact-label taps require Capri Controls. After confirming, bring the destination app forward and tap the action strip within 30 seconds. Ambiguous controls are rejected. Fast sends no screen pixels or node text. It does not autonomously operate a series of screens. SkyDive uses separate screen and microphone permissions.

## Building

Supply your own PNGs under private-art/res/drawable-nodpi named capri_face.png, capri_neutral.png, capri_attentive.png, capri_thinking.png and capri_happy.png. The public workflow supplies fallback images. Run ./gradlew :app:testDebugUnitTest :app:assembleDebug. The private portrait pack uses the images capri-neutral.png and capri-idle-{attentive,happy,thinking}.png from [CapriCore](https://github.com/CapriChooms/CapriCore/tree/29bb5a05ddfa6fa5a082f1b092f698e4b73c6950/assets/capri/sprites/v1). The icon crops the neutral portrait. Review the [artwork notice](https://github.com/CapriChooms/CapriCore/blob/main/docs/character-assets.md) before redistribution.

[OpenAI sign-in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) · [Plan limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)
