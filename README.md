# LENSCRAFT AI

Native Android (Kotlin, Compose, Camera2) computational portrait camera. Initial target: Vivo V27.

## Status

**Milestone 1 source written. It has not been compiled as an app or run on any device.**

| Area | State |
|---|---|
| Camera2 preview, capture, RAW/JPEG, manual controls | Written, untested |
| Gallery and share | Written, untested |
| GitHub Actions debug and release workflows | Written, never run |
| Pure camera arithmetic (`CameraMath`) | 5 tests passed on a desktop JVM |
| Type check of camera, capture, gallery | Partial: against API 23 only, newer APIs unchecked; Compose UI unchecked |
| Segmentation, hair, matting, depth, bokeh, portrait modes, editor | Not started (milestones 2-6) |

## Build
Push to GitHub. The `Android build` workflow uploads `lenscraft-ai-debug-apk` under the run's Artifacts.

## Install on Vivo V27
1. Signed in to GitHub in the phone browser, open the successful run and download the artifact.
2. Unzip it in the Files app and tap the APK.
3. Allow the browser or Files app to install unknown apps when asked.

Each CI debug build may be signed with a different temporary key. If an update is refused,
uninstall the old version first (photos in Pictures/LenscraftAI stay on the phone, but the
reinstalled app may no longer list them). A release keystore stored as secrets avoids this.

## Device test checklist
- [ ] Permission prompt, and recovery after denying it
- [ ] Rear and front preview: upright, not stretched
- [ ] Rear and front JPEG: saved with correct orientation
- [ ] RAW and RAW+JPEG, if offered
- [ ] ISO, shutter, EV, focus, white balance, locks, zoom, flash
- [ ] Leave the app and return; switch cameras repeatedly
- [ ] Gallery thumbnails, open, share
- [ ] INFO > Share: send the camera report back for tuning

## Known limits
- Only cameras and resolutions the phone exposes to third-party apps are offered; this may be
  below the advertised sensor resolution.
- Long manual shutter speeds are shortened in the preview only.
- Modules are currently packages inside one Gradle module.
