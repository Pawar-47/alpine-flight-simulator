# Alpine Flight — native Android 3D flight simulator
Single `:app` module, Kotlin, native Views and GLSurfaceView. Keep flight/terrain math in `Flight.kt` independent of Android, read the relevant `.agents/skills` guide before changes, and keep APK checks off the device.

## Decisions
* [Android Vulkan](https://developer.android.com/games/develop/vulkan/overview) is preferred for low driver CPU overhead and explicit compute passes, but needs capability checks and swapchain/resource management. GLES 3.2 compute is not assumed.
* [Filament](https://github.com/google/filament) provides PBR, shadows and global fog over GLES 3/Vulkan, but local density integration still needs custom work. Prefer it if authored glTF becomes primary.
* Use GLES 3 on API 26+, one vertex format, static terrain/aircraft buffers, instanced trees and a direct shader path. At 60 Hz 16.67 ms budget: aim under 5 ms CPU and 12 ms GPU overlapped, including under 3 ms for volumes. These are targets until device profiling.
* [NASA lift](https://www1.grc.nasa.gov/beginners-guide-to-aeronautics/lift-equation/): dynamic pressure × wing area × coefficient. Use assisted point-mass flight with fixed 120 Hz lift, thrust, drag, gravity, banked turns and low-speed stall recovery, not a certified model.

## Layout
* `Flight.kt`: periodic `Valley` height field shared by render, trees and collision + fixed-step `Flight` state. No Android imports.
* `Scene.kt`: terrain, lake, waterfalls, forest, aircraft and shadow passes; adaptive render scale, tree density and volumetric steps; wingtip vapor and velocity-driven environment blur.
* `Main.kt`: lifecycle, immersive mode, thermal status and the Canvas cockpit HUD (safe cutouts, multitouch stick/throttle/UP/DOWN, pause/restart overlays). Queue all scene changes to the GL thread.
* Shared height, sun direction and restart reset must stay consistent across shaders and collision. Preserve buffers on context loss by rebuilding GL handles; reset viewport/framebuffer state on pause.

## Gates
JDK 17, SDK 36: `sh gradlew assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug`. Debug APK: `app/build/outputs/apk/debug/app-debug.apk`. CI compiles APK + instrumentation APK and runs JVM tests/lint; no emulator. User installs on a GLES 3 Android device and reports device/renderer plus visual checks: flight, stall recovery, touch stick/throttle/UP/DOWN, pause/resume, water/terrain impacts, restart, shadows, water/falls, mist, trails, blur and frame pacing. No device signoff from CI alone.
