# LENSCRAFT AI

Native Android (Kotlin, Compose, Camera2) computational portrait camera. Initial target: Vivo V27.

## Status

**Builds in GitHub Actions and passes an emulator test. Not yet verified on a physical phone.**

| Area | State |
|---|---|
| Camera preview, rear/front capture, saving, gallery listing | Pass on Android 11 emulator |
| Person/hair segmentation, matte, depth, blur, export | Pass on emulator with one sample portrait |
| Halo, sharp subject, aperture, focus, bokeh shapes | Unit tests on synthetic scenes |
| Portrait editor screen, manual controls, RAW, flash, share | Built, not exercised |
| Dedicated matting network, hardware depth, GPU rendering, live portrait preview | Not implemented |

Models: see [docs/MODELS.md](docs/MODELS.md). The bokeh renderer runs on the CPU.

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
- [ ] Portrait editor: modes, sliders, tap to focus, Before, Hair mask, Depth, Export
- [ ] Curly or loose hair, glasses, dark hair on a dark background
- [ ] INFO > Share: send the camera report back for tuning

## Known limits
- Only cameras and resolutions the phone exposes to third-party apps are offered; this may be
  below the advertised sensor resolution.
- Long manual shutter speeds are shortened in the preview only.
- Modules are currently packages inside one Gradle module.
