# Alpine Flight — native Android 3D flight simulator
Single `:app` module, Kotlin, native Views and GLSurfaceView. Keep flight/terrain/tour/weather/log/audio-synth math independent of Android, read the relevant `.agents/skills` guide before changes, and keep APK checks off the device.

## Decisions
* [Android Vulkan](https://developer.android.com/games/develop/vulkan/overview) is preferred for low driver CPU overhead and explicit compute passes, but needs capability checks and swapchain/resource management. GLES 3.2 compute is not assumed.
* [Filament](https://github.com/google/filament) provides PBR, shadows and global fog over GLES 3/Vulkan, but local density integration still needs custom work. Prefer it if authored glTF becomes primary.
* Use GLES 3 on API 26+, one vertex format, static terrain/aircraft/village buffers, instanced trees and a direct PBR shader path with periodic domain-warped ridged erosion, generated 1024² terrain detail and 512² paint imperfection maps. At 60 Hz 16.67 ms budget: aim under 5 ms CPU and 12 ms GPU overlapped, including under 3 ms for volumes; adaptive resolution, tree density and volumetric steps protect frame pacing.
* [NASA lift](https://www1.grc.nasa.gov/beginners-guide-to-aeronautics/lift-equation/): dynamic pressure × wing area × coefficient. Use assisted point-mass flight with fixed 120 Hz lift, thrust, drag, gravity, banked turns and low-speed stall recovery, not a certified model.

## Layout
* `Flight.kt`: periodic `Valley` height field (domain-warped ridged erosion plus near-field relief) shared by render, trees, buildings, rocks and collision + fixed-step `Flight` state. No Android imports.
* `Weather.kt`, `Tour.kt`, `FlightLog.kt`, `AudioSynth.kt`: pure weather presets, scenic checkpoints, logbook persistence format and procedural audio generator.
* `Scene.kt`: terrain with a camera-following 20 m-cell erosion-relief patch, lake, waterfalls, forests with two instanced branch/bough-card conifer shapes and leaf-masked shadows, village, rocks, cockpit/aircraft with animated yoke and propeller blur, tour ring, shadow pass, planar water reflection pass, PBR/volumetric forward pass with soft-entry clouds and shadowed fog shafts, half-res SSAO, quarter-res bloom, composite pass with ACES filmic grading and speed-dependent radial+directional peripheral blur keeping the aircraft sharp, weather blending, adaptive render scale and wingtip vapor. Water adds low-altitude wake ripples; all materials use weather/sun uniforms and the generated detail/paint/leaf maps.
* `Main.kt`: lifecycle, immersive mode, thermal status, sound/logbook ownership and Canvas HUD (safe cutouts, multitouch stick/throttle/UP/DOWN, camera/weather/mute controls, tour progress/completion, pause/restart and full Flight Logbook). Queue scene and GL-affecting changes to the GL thread.
* `Sound.kt`, `LogbookStore.kt`: AudioTrack streaming and SharedPreferences persistence. Sound follows pause/resume/mute; logbook writes only on the UI thread.
* Shared height, sun vector and restart reset must stay consistent across shaders and collision. Preserve buffers on context loss by rebuilding GL handles and resetting render target ids; reset viewport/framebuffer state on pause.

## Gates
JDK 17, SDK 36: `sh gradlew assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug`. Debug APK: `app/build/outputs/apk/debug/app-debug.apk`. CI compiles both APKs and runs JVM tests/lint; no emulator. The user installs on a GLES 3 Android device and reports device/renderer plus visual checks: flight, stall recovery, controls, pause/resume, impacts, restart, cockpit/chase camera, all weather presets, shadows, water/falls, mist, trails, blur, audio/mute, tour rings/completion/reset and logbook persistence. No device signoff from CI alone.
