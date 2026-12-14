# Scan & Write

Scan a QR code with the camera and write its link to an NFC card.

- Works in **Chrome on Android** with NFC turned on (Web NFC needs https). Hosted on Vercel from this repo.
- Flow: Start → point at a QR code (or an ISIC card number in ISIC mode) inside the box → tap the screen → tap the card → green tick, and it goes back to the camera.
- If a write fails, tap **Retry** in the middle of the screen.
- Bottom buttons: **QR code** / **ISIC number** (writes `https://membro.mn/isic/<number>`). ⋮ menu at the top right: Read card, Erase card.

**Android app (APK):** the same flow as a real app, in [android/](android/README.md). Download the newest `QR-writer.apk` from the repo's Releases page.

**Designer or developer picking this up?** Start at [handover/README.md](handover/README.md).
Agents and maintainers start at [AGENTS.md](AGENTS.md).
