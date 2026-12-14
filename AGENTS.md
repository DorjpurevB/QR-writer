# Scan & Write - entry file

A one-page Android web app that scans a QR code and writes its link to an NFC card; each change to it runs through `stages/` and ships to Vercel.

## Where things live

| Path | What it holds |
|---|---|
| `index.html`, `manifest.json` | the product: the live site. Kept at the root because Vercel serves the repo root as a static site (deliberate break of factory-vs-product); `.vercelignore` keeps everything else off the site |
| `android/` | the native Android app (Kotlin). Built into an APK by `.github/workflows/android-apk.yml` and published as a GitHub release; see `android/README.md` |
| `stages/` | the change pipeline, in order: request → build → verify → release |
| `_shared/` | factory: the owner's requirements and Web NFC platform rules |
| `_templates/` | blank starters: a new change request is a copy |
| `_tools/` | `simulate.js` (mocked browser test), `screens.js` (handover screenshots), `nfc-test.html` (phone NFC test page), `links.py` (link check) |
| `handover/` | for the designer and developer taking it to an app: brief, dev notes, screenshots |
| `README.md` | for people: what the app does and how to use it |

## Route by what just happened

| If | Go to | Then stop at |
|---|---|---|
| the owner asked for a change | [01_request](stages/01_request/CONTEXT.md) | owner agrees the request |
| a request is agreed | [02_build](stages/02_build/CONTEXT.md) | the build check |
| a build is done | [03_verify](stages/03_verify/CONTEXT.md) | `stages/03_verify/output/check.md` says `pass` |
| verify passed | [04_release](stages/04_release/CONTEXT.md) | owner confirms it works on their phone |
| handing over to design or development | [handover](handover/README.md) | the reader knows where to start |
| asked for status | each stage's `output/` and its `check.md` | report what exists |

## The one rule

Nothing moves to the next stage until the last one's check passes.
