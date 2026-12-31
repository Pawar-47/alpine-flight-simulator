# Alpine Flight

Native Android OpenGL ES 3 flight simulator: a red-and-white propeller aircraft exploring a procedural alpine lake valley, updated with a physically based rendering and atmosphere pipeline. No browser, static scenery or external runtime assets are required.

## Build

JDK 17 and Android SDK 36:

```sh
sh gradlew assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug
```

Installable debug APK: `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions builds the APK and instrumentation test APK, runs JVM tests and lint, and uploads the APK and reports. It does not start an emulator.

## Fly

Install on a GLES 3 Android device (API 26+), landscape:

- Left large circular stick: bank left/right and push up/down to pitch.
- Tap or drag vertically on the top-left speed card: throttle (top 100%, bottom 0%).
- Bottom-right circular `UP` / `DOWN`: hold to pitch up or down.
- Top-left pause button opens the pause panel with `CHASE`/`COCKPIT`, weather preset, `SOUND`/`MUTED`, `RESET TOUR`, `LOGBOOK`, `RESUME` and `RESTART`.
- `LOGBOOK` opens the scrollable Flight Logbook with summary totals and clear-history confirmation.
- Weather cycles Sunrise, Clear Noon, Golden Hour, Mist and Storm with blended sun, sky, fog, clouds, water and wave lighting.
- Sound toggles procedural engine/wind/stall/impact audio and persists mute.
- Scenic ring beacons mark the next checkpoint; ring progress and tour time show in the pause panel, with a completion banner and restart.
- Gameplay HUD is limited to pause, speed, altitude, reticle, joystick and UP/DOWN; speed is km/h and altitude is metres above the lake.

The aircraft includes modeled fuselage, wings, transparent canopy, cockpit interior, instrument displays, landing gear, nav/beacon/landing lights, tail and animated control surfaces and propeller. Flight uses fixed-step lift, thrust, drag, gravity, banked turns and low-speed stall recovery with water/terrain impacts and restart.

## Environment and rendering

- Periodic 12.3 km terrain height field with periodic domain-warped ridged multifractal noise, thermal talus relaxation and hydraulic flow-accumulation carving, snow peaks, valley slopes, lake, shoreline, islands and cliffs; shared collision heights plus a camera-following 20 m-cell erosion-relief patch for near-field geometry. A lakeside alpine village, church, shore boulders and two instanced conifer shapes with per-tree rotation, width/height scaling, leaf-UV flip and foliage tint variation, bark trunks, limbs, alpha-tested bough cards, generated foliage normals and leaf-shaped shadows populate the valley; terrain-following waterfalls cascade into the lake.
- Cook-Torrance PBR direct lighting, Schlick Fresnel, environment sky reflections, directional 1024² shadow map with PCF, hemisphere ambient/bounce lighting, slope/foliage AO, 1024² mipmapped terrain detail map, 512² paint scratch/grime map, micro-normal terrain relief, elevation-blended cliff rock/scree/grass/shore/snow, worn paint-metal hull roughness and heat-stained intake/exhaust materials, and animated cockpit yoke/propeller blur.
- Dynamic sky gradient, low-sun horizon scattering, sun halo/disc, aerial perspective, depth-limited volumetric mist/valley haze, corridor-shaped clouds with dithered steps and soft near-camera entry, weather-driven cloud cover and shadow-map-occluded sunlight shafts.
- Water with coherent multi-directional swell trains, texture-gradient micro ripples, distance-faded detail, Fresnel reflections, third-res planar reflection pass of terrain/village/forest/sky (skipped at low quality), ripple-distorted reflection lookup, transitional shallow-water turquoise, crest subsurface tint, sharp multi-lobe sun glint, localized moving shoreline foam, storm whitecaps and low-altitude aircraft wake/ripple foam.
- Forward scene target with depth texture feeding half-res SSAO, quarter-res soft-knee bloom extraction and separable blur, and a final composite pass with contrast-adaptive sharpening, AO, bloom, ACES filmic tone mapping, cool-shadow/warm-highlight grading, vignette and fine grain. Speed-aware FOV, velocity/camera-tracked directional plus radial motion blur masked to keep the aircraft sharp, bank-responsive camera roll and native Canvas HUD controls preserve cockpit legibility.
- Transparent canopy glass, emissive instruments and navigation lights, transparent HUD-safe logbook overlay, wingtip vapor, speed-dependent environment blur and camera shake.
- Adaptive 3D render scale (.5–.9), tree density/range, reflection resolution, shadow-tree density and volumetric samples driven by frame pacing and Android thermal status; terrain shading uses texture maps instead of procedural noise, water and foliage use analytic height haze instead of volumetric marching, and the frame-pacing controller drops quality quickly when frames run long. The native HUD stays sharp.
- The generated launcher icon is packaged as `res/drawable-nodpi/ic_launcher.png` and referenced from the manifest.

## Verification

- JVM tests: fixed-step neutral flight at 30/144 FPS, throttle/climb/descent/banked turns, glide, stall recovery, pause, impacts, water route and islands, weather presets/blending, tour safety/reset/re-crossing, logbook round-trip/cap, procedural audio signal/mute.
- Instrumentation (`app/src/androidTest`, compile-checked in CI): drives the HUD, checks throttle, climb, pause/resume, both impacts, restarts, rendered pixel variety and saves screenshots.
- Device visual check: install the APK and fly the route; report device/GPU and any visual, audio or frame-pacing issue. No device signoff is implied by CI alone.

Architecture decisions, frame targets and verification gates are in [AGENTS.md](AGENTS.md); task guides are in [.agents/skills](.agents/skills).
