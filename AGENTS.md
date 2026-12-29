# Alpine Flight — first route
Baseline: empty main, no build, dependencies or assets. Use native Android Views and GLSurfaceView, no browser or scenery images. Keep SI physics independent of Android. Read the relevant .agents/skills guide before changes.

## Decision
* [Android Vulkan](https://developer.android.com/games/develop/vulkan/overview) is preferred for low driver CPU overhead and explicit compute/volume passes, but requires capability checks, resource synchronization and swapchain management. Not justified for a handful of batches.
* [Filament](https://github.com/google/filament) offers GLES 3 / Vulkan, PBR, shadows and global fog; local density integration still needs custom work. Prefer it if authored glTF dominates.
* Choose GLES 3 on API 26+ with static mesh buffers and a direct shader path. Future depth-limited fragment ray marches are possible without ES 3.1 compute, at a fill-rate cost. Budget at 60 Hz: 16.67 ms wall time, aim below 5 ms CPU and 12 ms GPU overlapped, including at most 3 ms for future volumes. Targets, not measurements.
* [NASA lift](https://www1.grc.nasa.gov/beginners-guide-to-aeronautics/lift-equation/): dynamic pressure times area times coefficient. Use assisted point-mass flight, not a certified aircraft model. Resolve banked lift into climb and heading each 1/120 s.

## Gates
JDK 17, SDK 36: `sh gradlew assembleDebug testDebugUnitTest lintDebug`, then `sh gradlew connectedDebugAndroidTest` with a GLES3 Android target. Install app/build/outputs/apk/debug/app-debug.apk. Fly neutral 60 s, pause/resume, descend into lake, restart, bank toward slope, hit terrain and restart. Confirm moving perspective and speed/height response to throttle and pitch. Record device and failures; no signoff from source review alone.
