# QR-writer Android app

Native Android version of Scan & Write: scan a QR code, tap an NFC card, the link is written, the camera comes back.

## Install on the phone
1. On the phone, open the repo's **Releases** page and download `QR-writer.apk` from the newest release.
2. Open the file. Android asks to allow installs from your browser or Files app: allow it, then **Install**.
3. Open **Scan & Write**, allow the camera. Turn NFC on if the red banner asks.

New versions install over the old one (same signing key, higher version number).

## Use
- Point at a QR code with a link. The screen says **Tap your card**: hold the card on the back of the phone.
- Green **Written** = done; it vibrates, beeps, and goes back to the camera after 1.5 s.
- **Write failed**: tap **Retry** and tap the card again, or **Cancel**.
- Instructions are at the top. Bottom buttons switch mode: **QR code** or **ISIC number** (reads the card number with OCR).
- **⋮ menu** (top right): **Read card** (type, serial, ATQA/SAK, size, writable, records, like NFC Tools), **Erase card** (empty NDEF message), **Format memory** (clears all user memory and sets up NDEF; NTAG/Ultralight). Pick one, then tap the card.
- Only what's inside the white box is scanned (its centre must be in the box). Tap the preview to focus, pinch to zoom.
- ISIC mode: the box becomes a wide strip for the number line. The number (letter, 12 digits, letter) must read the same twice in a row; then it is written as `https://membro.mn/isic/<number>`, same as a QR link.

## Code (app/src/main/java/app/scanwrite/)
| File | What |
|---|---|
| `MainActivity.kt` | the screen and its states (scanning → tap card → writing → written / failed) |
| `CameraScanner.kt` | camera preview + recognition in two modes, QR or text (CameraX controller + ML Kit, bundled models, offline); positions come back in screen coordinates for the aim-box check |
| `NfcTools.kt` | the menu's tools: read card details, erase, format memory |
| `Isic.kt` | finds the ISIC number in OCR text, and `linkFor(number)`, the link to write |
| `NfcWriter.kt` | writes the link as an NDEF URI record; formats blank cards; retries once; reads back to check; if that fails, falls back to `NtagFormatter` |
| `NtagFormatter.kt` | "format memory, then write" for NTAG213/215/216 and Ultralight cards: rewrites the NDEF header and writes the link page by page, then reads it back |
| `Links.kt` | decides whether QR text is a link |
| `Prefs.kt` | remembered settings (add new ones here) |
| `Feedback.kt` | vibrate and beep |

Why it's simpler than the web app: the app holds NFC in **reader mode** while it's open, so Android's "choose an app" popup never takes the card, and camera and NFC don't fight like they do in Chrome. No reloads, no screen tap.

## Build
Push to GitHub: `.github/workflows/android-apk.yml` builds and publishes a release (main = latest; other branches = pre-release). Locally with the Android SDK: `cd android && ./gradlew assembleRelease`.

Signing: `app/scanwrite.keystore` (password `scanwrite`) is in the repo so every build can update the installed app. That's fine for a private app; to keep the key private, add repo secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` (the workflow uses them when present). Changing keys means uninstalling the old app once.
