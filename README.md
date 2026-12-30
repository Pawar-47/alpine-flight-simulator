# Alpine Flight

Native Android OpenGL ES 3 flight simulator: a red-and-white propeller aircraft exploring a procedural alpine lake valley in real time. No browser, static scenery or external runtime assets are used.

## Build

JDK 17 and Android SDK 36:

```sh
sh gradlew assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug
```

Installable debug APK: `app/build/outputs/apk/debug/app-debug.apk`. The GitHub Actions workflow builds the APK and instrumentation test APK, runs JVM tests and lint, and uploads both the APK and reports. It does not start an emulator.

## Fly

Install on a GLES 3 Android device (API 26+), landscape:

- Left circular stick: bank left/right and push up/down to pitch.
- Right vertical throttle rail: 0% at bottom, 100% at top.
- Round `UP` / `DOWN`: hold to pitch up or down.
- Pause card: pauses and offers `RESUME` / `RESTART`.
- Speed is km/h; altitude is metres above the lake.

The aircraft includes modeled fuselage, wings, canopy, gear and tail, moving propeller and control surfaces, damped chase camera, stall/low-speed lift loss, extinguishing/recovering stall by pitching down with power, water/terrain impact detection and restart. The overlay respects display cutouts and handles multitouch.

## Environment and rendering

- Periodic 12.3 km terrain height field with snow peaks, valley slopes, lake, shore, two islands, forest instances, cliffs and animated waterfalls. Height, trees and collision share one source.
- Directional sunlight, 1024² shadow map with PCF, hemisphere bounce/ambient, sky gradient with sun disc, distance haze and depth-limited volumetric fog/clouds with low-level mist.
- Water with animated normals, Fresnel sky/ridge reflections, moving sun glint, shallow/shore transparency and shoreline foam.
- Wingtip vapor trails from real wingtip positions, speed-dependent environment blur, camera shake on power changes.
- Adaptive render resolution (offscreen framebuffer), tree density/range and volumetric sample count driven by frame pacing and Android thermal status; HUD remains native-resolution.

## Verification

- JVM: 60 s fixed-step neutral flight at 30/144 FPS, throttle/climb/descent/banked turns, stall recovery, glide, pause, water and terrain impacts, islands and water route.
- Instrumentation (`app/src/androidTest`, compile-checked in CI): drives the HUD, checks throttle, climb, pause/resume, both impacts, restarts, rendered pixel variety and saves screenshots.
- Device visual check: install the APK and fly the route; report device/GPU and any visual or frame-pacing issue. No device signoff is implied by CI alone.

Architecture decisions, frame targets and verification gates are in [AGENTS.md](AGENTS.md); task guides are in [.agents/skills](.agents/skills).
