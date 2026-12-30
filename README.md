# Alpine Flight

Native Android OpenGL ES 3 flight scene: a red-and-white propeller aircraft exploring a procedurally generated lake valley. This is the first playable route, not the final visual benchmark.

## Build and CI checks

JDK 17 and Android SDK 36. From the project root:

```sh
sh gradlew assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug
```

Installable debug APK: `app/build/outputs/apk/debug/app-debug.apk`. The GitHub workflow runs these checks and uploads the APK; it does not start an emulator.

## Fly

Install the APK on a GLES 3 Android device (API 26+). Landscape controls:

- Left circular stick: bank left/right; push up/down to climb/descend.
- Right vertical slider: throttle (bottom 0%, top 100%).
- `CLIMB` / `DOWN`: hold to pitch up or down.
- `PAUSE`: pauses; the overlay offers `RESUME` and `RESTART`.

Speed is shown in km/h and altitude in metres above the lake. Water and terrain impacts stop the aircraft; tap `RESTART` to fly again. Leaving the app pauses an airborne flight and resets the touch controls.

## Verification

- JVM tests: 60 seconds of neutral fixed-step flight at 30 and 144 FPS, throttle, climb, descent, banked turn, pause, water impact and terrain impact.
- Instrumentation test (`app/src/androidTest`): drives the HUD, checks pause/resume, both impacts and restarts, checks rendered pixel variety and saves screenshots. It is kept for device runs, not executed in CI.
- Device visual check: install the debug APK and fly the route; confirm the 3D valley, aircraft, controls, indicators and overlays.

The rendering decision, frame budget and acceptance gates are in [AGENTS.md](AGENTS.md); task-specific rules are in [.agents/skills](.agents/skills).
