# Request - native Android app (APK)

Status: agreed

## What the owner asked
"lets make the app ourselves. Design is whatever. As long as it works, it works. ... There is no reason to publish to app stores since its our own private app. Just downloadable apk will do." (2026-12-14)

## What changes
- New native Android app in `android/` (Kotlin, CameraX + ML Kit for QR, Android NFC reader mode for writing). Same flow as the web app, without the Chrome limits: no page reloads and no "tap the screen" step.
- GitHub Actions (`.github/workflows/android-apk.yml`) builds the APK on every push that touches `android/` and publishes it as a GitHub release.
- The web app stays live on Vercel unchanged.

## Requirements touched
Rules 2-9, 11, 13 carry over to the app. Rule 1 (web page), 10 (Vercel) and 12 (Refresh) are web-only.

## Done when
- The APK installs on the owner's phone, and scanning a QR code then tapping a card writes the link and returns to the camera.
