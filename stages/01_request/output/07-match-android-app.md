# Request - website matches the Android app

Status: agreed

## What the owner asked
"Update the vercel to match app's features" (2026-12-14)

## What changes
- Instructions at the top; the top-bar extras are gone (counter, Refresh, Confirm first, Camera off, Lens, Zoom).
- Two buttons at the bottom: **QR code** and **ISIC number**. ISIC mode reads the card number (letter, 12 digits, letter) with OCR (Tesseract.js, loaded on first use) and writes `https://membro.mn/isic/<number>`.
- Only what is inside the on-screen box is scanned.
- ⋮ menu at the top right: **Read card** (serial number and records) and **Erase card** (empty NDEF message). Both run on a fresh camera-free page after a screen tap, like a write. Format memory is Android-app only: Web NFC has no raw memory access.

## Requirements touched
Rules 3, 11, 12, 13 replaced; rules 14-16 added in `../../../_shared/requirements.md`.

## Done when
- On the owner's phone: a QR write, an ISIC write, a card read and an erase all work on the Vercel site.
