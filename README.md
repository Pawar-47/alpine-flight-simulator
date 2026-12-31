# Alpine Flight

Native Android OpenGL ES 3 flight simulator: a red-and-white propeller aircraft exploring a procedural alpine lake valley, updated with a physically based rendering and atmosphere pipeline. No browser, static scenery or external runtime assets are required.

## Build

JDK 17 and Android SDK 36:

```sh
sh gradlew assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug
```

Installable debug APK: `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions builds the APK and instrumentation test APK, runs JVM tests and lint, then boots an Android emulator, installs the app, runs the instrumented gameplay route plus `ScreenshotsTest`, and publishes the captured real-gameplay screenshots to the `ci-screenshots` branch and as a workflow artifact. Renderer root-cause findings and the correction plan are in [AUDIT.md](AUDIT.md).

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

- Periodic 12.3 km alpine terrain height field built from a six-octave weight-feedback ridged multifractal with domain folding, thermal talus relaxation and hydraulic flow-accumulation carving, producing sharp ridges, steep valley walls, gullies, snow peaks, shoreline, islands and cliffs; shared collision heights plus a camera-following 20 m-cell erosion-relief patch rebuilt incrementally across frames. Terrain and patch vertices carry smooth normals and baked sky-AO, cavity and macro variation; cliffs use a generated 512² strata/fracture/mottle rock texture sampled triplanar, snow accumulates in gullies and off steep faces, and scree/grass/shore transitions follow slope and elevation. A lakeside alpine village, church, shore boulders and five distinct instanced conifer architectures (alpine spruce, broad fir, tall exposed-trunk pine, sparse larch and weathered snag) populate elevation- and cluster-zoned forests; each tree has per-instance rotation, width/height scaling, lean, a 2×2 bough-atlas cell/flip and foliage tint variation, bark trunks, limbs, alpha-tested bough cards, generated foliage normals and leaf-shaped shadows; terrain-following waterfalls cascade into the lake.
- Cook-Torrance PBR direct lighting, Schlick Fresnel, environment sky reflections, directional 1024² shadow map with PCF, hemisphere ambient/bounce lighting, slope/foliage AO, 1024² mipmapped terrain detail map, 512² paint scratch/grime map, micro-normal terrain relief, elevation-blended cliff rock/scree/grass/shore/snow, worn paint-metal hull roughness and heat-stained intake/exhaust materials, and animated cockpit yoke/propeller blur.
- Dynamic Rayleigh/Mie-inspired sky gradient, low-sun horizon scattering, sun halo/disc, ray-plane cumulus cloud deck with lighting and sun-direction shading, aerial perspective, layered valley/ridge mist, shadow-map-occluded volumetric shafts, and blended geometry mist sheets over the lake. Weather presets use a natural cinematic palette with Clear Noon as the default.
- Water depth, transparency, shoreline foam and shallow turquoise come from a 512² lake-depth texture built from the actual shared height field, so islands and real shorelines are followed. Five coherent directional swell trains plus detail-map micro ripples drive normals; Fresnel reflection samples the third-res planar pass of terrain/village/forest/sky/clouds with ripple distortion; multi-lobe sun glitter, crest subsurface tint, storm whitecaps and low-altitude wake/ripple foam.
- Forward scene target with depth texture feeding half-res SSAO, quarter-res soft-knee bloom extraction and separable blur, and a final composite pass with contrast-adaptive sharpening, AO, bloom, ACES filmic tone mapping, cool-shadow/warm-highlight grading, vignette and fine grain. Speed-aware FOV, velocity/camera-tracked directional plus radial motion blur masked to keep the aircraft sharp, bank-responsive camera roll and native Canvas HUD controls preserve cockpit legibility.
- Transparent canopy glass, emissive instruments and navigation lights, transparent HUD-safe logbook overlay, wingtip vapor, speed-dependent environment blur and camera shake.
- Fixed-size scene/AO/bloom/reflection targets rendered through viewport-scaled dynamic resolution (no FBO reallocation when quality adapts); reflection updates at 30 Hz; terrain tiles and 1 km forest chunks are frustum-culled; tree instances are spatially bucketed and capped for overdraw control; shadow map draws only the near-field patch, nearby trees and aircraft; volumetric marching is limited to quality > 0.6 with 2–4 steps, otherwise an analytic height/valley haze with sun scattering integrates distant terrain into the horizon. Composite uses optional 5-tap sharpening (quality > 0.55), 3-tap speed blur above 70 m/s, optional half-res SSAO (quality > 0.4), tone mapping and split-tone grading. The native HUD stays sharp.
- The generated launcher icon is packaged as `res/drawable-nodpi/ic_launcher.png` and referenced from the manifest.

## Verification

- JVM tests: fixed-step neutral flight at 30/144 FPS, throttle/climb/descent/banked turns, glide, stall recovery, pause, impacts, water route and islands, weather presets/blending, tour safety/reset/re-crossing, logbook round-trip/cap, procedural audio signal/mute.
- Instrumentation (`app/src/androidTest`, compile-checked in CI): drives the HUD, checks throttle, climb, pause/resume, both impacts, restarts, rendered pixel variety and saves screenshots.
- Device visual check: install the APK and fly the route; report device/GPU and any visual, audio or frame-pacing issue. No device signoff is implied by CI alone.

Architecture decisions, frame targets and verification gates are in [AGENTS.md](AGENTS.md); task guides are in [.agents/skills](.agents/skills).
