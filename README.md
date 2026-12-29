# Alpine Flight

Native Android OpenGL ES 3 flight scene: a red-and-white propeller aircraft exploring a procedurally connected lake valley. This is the first playable route, not the final visual benchmark.

## Build

JDK 17 and Android SDK 36. From the project root:

```sh
sh gradlew assembleDebug
sh gradlew testDebugUnitTest lintDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Fly

Install the APK on a GLES 3 Android device (API 26+). Landscape controls:

- Left circular stick: bank left/right; up/down the stick pitches down/up.
- Right vertical slider: throttle.
- `CLIMB` / `DOWN`: pitch up / down.
- `PAUSE`: pauses; the pause overlay offers `RESUME` and `RESTART`.

Speed is shown in km/h and altitude in metres above the lake. Water and terrain impacts stop the aircraft; tap `RESTART` to fly again.

## Verify

`sh gradlew testDebugUnitTest` covers 60 seconds of neutral fixed-step flight at two frame rates, throttle, climb, descent, banked turns, pause and both impacts. On a GLES 3 emulator/device, `sh gradlew connectedDebugAndroidTest` flies the UI, checks pause/resume, both impacts and restarts, checks rendered pixel variety and saves screenshots to the app's external files directory.

The rendering decision, frame budget and acceptance gates are in [AGENTS.md](AGENTS.md); task-specific rules are in [.agents/skills](.agents/skills).
