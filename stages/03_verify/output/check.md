pass

# Verify check - 2026-12-14

- PASS: Start opens the camera with instructions at the top
- PASS: top bar extras are gone (counter, refresh, camera/lens/zoom, confirm)
- PASS: QR outside the box is ignored
- PASS: scan hands off to a fresh camera-free page asking to tap the screen
- PASS: tapping the screen starts the write
- PASS: failed write shows Retry in the middle
- PASS: Retry returns to the write screen
- PASS: Retry writes the same link
- PASS: after success the link is cleared and camera is back
- PASS: same QR still in view is not written twice
- PASS: next QR goes straight to the write screen
- PASS: next card is written
- PASS: QR without a link warns and keeps scanning
- PASS: ISIC button switches mode
- PASS: ISIC number becomes a membro.mn link to write
- PASS: ISIC link is written
- PASS: ISIC mode is kept after the reload
- PASS: same ISIC number still in view is not written twice
- PASS: QR button switches back
- PASS: menu opens from the top-right button
- PASS: Read card asks to tap the screen on a fresh page
- PASS: Read card shows serial and records (Serial number: 04:A2:5B:12)
- PASS: Close goes back to the camera
- PASS: Erase card asks to tap the screen
- PASS: Erase writes an empty record and returns to the camera
- PASS: no script errors
