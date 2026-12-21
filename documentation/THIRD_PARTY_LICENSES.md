# Third-party licences (first draft - keep this up to date)

APYAAR's own code is original to this project. This file lists what it uses.
Always re-check a licence before you add a new library or copy any code.

## Libraries shipped in the app
| Component | Licence | Notes |
|---|---|---|
| Kotlin, kotlinx.coroutines | Apache-2.0 | |
| AndroidX (core, activity, lifecycle, navigation, Compose, Material 3, MediaRouter) | Apache-2.0 | |
| Firebase Android SDK (Cloud Messaging) | Apache-2.0 | Using the Firebase service is also subject to Google's Firebase terms. |
| Google Cast framework (play-services-cast-framework) | Google proprietary (not open source) | Used under Google's Play services / Cast SDK terms. Needs Google Play services on the phone. |

## Server (Cloudflare)
| Component | Licence | Notes |
|---|---|---|
| Wrangler (deploy tool) | MIT OR Apache-2.0 | Used only to deploy. |
| Cloudflare Workers / Durable Objects | Service under Cloudflare's terms | Free plan has daily limits. |

## Used only for tests (not shipped in the app)
JUnit 4 (EPL-1.0) and org.json. Confirm the org.json licence before any release.

## Studied for ideas, no code copied
- Syncplay (Apache-2.0) - protocol ideas
- Synkplay / syncplay-mobile (AGPL-3.0) - read for ideas only. No code was used, so APYAAR is not AGPL.
- boardgame.io (MIT), LibGDX (Apache-2.0) - not used yet

## To confirm
- The `castcore` casting module: the owner should confirm where it came from (it mentions an earlier "VidCast" project) and that its licence allows use here.
- App icon, fonts and sounds: none added yet (the app uses Android's default icon).

## YouTube
Watch Together plays YouTube videos with YouTube's own IFrame Player API inside the system WebView, and asks
YouTube's public oEmbed endpoint whether a video can be embedded. Use is subject to the YouTube API Services
Terms of Service (https://developers.google.com/youtube/terms/api-services-terms-of-service) and the YouTube
Terms of Service. APYAAR does not download, record or modify YouTube content, and does not remove ads.
