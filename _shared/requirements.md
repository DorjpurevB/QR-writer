# Requirements - what the owner wants the app to do

Every run reads this. Change it only when the owner changes what they want.

## The workflow it replaces
Before: scan with a QR scanner app (auto-copies the link) → paste into an NFC writer app's Custom Link → Write → clear the link → back to the scanner.
Now: scan the QR code and write. Nothing in between.

## Rules
1. Platform: Android, Chrome, as a web page (no app store). Added to the home screen, it opens full screen.
2. Camera opens and scans continuously. A QR code with a link starts a write at once; no confirm step by default.
3. Instructions sit at the top of the screen. No other controls at the top except the ⋮ menu.
4. A scanned link opens a fresh page with the camera off (see `web-nfc.md`). The whole screen says "Tap the screen to write"; tapping it starts the write, then the card is tapped. (Chrome on the owner's phone only listens for NFC after a screen tap.)
5. On success: a clear tick, vibrate and beep, Chrome holds NFC for 1.5 s so the card isn't re-read, then the link is cleared and the camera comes back on by itself.
6. On failure: a **Retry** button in the middle of the screen (and Cancel). Retry writes the same link again.
7. The same QR code still in view must not trigger a second write; it has to leave the camera first.
8. A QR code with no link shows a short warning and keeps scanning.
9. The screen stays awake while the app is open.
10. Hosted on Vercel from this repo; every push to `main` redeploys. Only `index.html` and `manifest.json` are served (see `.vercelignore`).
11. Camera: use the main back lens with continuous autofocus (Samsung Chrome may open the wide lens, which can't focus close).
12. Only a code (or number) whose centre is inside the on-screen box is scanned.
13. Bottom buttons switch mode: **QR code** or **ISIC number**. The mode is remembered.
14. ISIC mode reads the card number (one letter, 12 digits, one letter) and writes `https://membro.mn/isic/<number>`; the same number must be read twice in a row.
15. ⋮ menu: Read card (serial number and records) and Erase card (empty NDEF message). Format memory only exists in the Android app.
16. The Android app (`android/`) has the same features, plus Format memory and full card details.
