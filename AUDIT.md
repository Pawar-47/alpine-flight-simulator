# Rendering and performance audit

## What was actually wrong

1. **Frame pacing collapse came from redundant GPU work, not one slow feature.**
   - `Scene.onDrawFrame` drew all terrain tiles around the camera in the main pass, the reflection pass and the shadow pass. Each tile is a 256×256 grid (131k triangles), so terrain alone could submit several hundred thousand triangles per pass.
   - Every water, tree and terrain pixel executed the full volumetric `air()` ray march (up to 8 steps, each with 1–4 procedural `noise()` calls, two shadow-map taps and cloud density noise). Water covers a large part of the frame and alpha-tested foliage has heavy overdraw, so this multiplied the most expensive shader path by overdraw depth.
   - Tree instances were drawn in the main pass, 45% of them re-rendered in the reflection pass and 40% in the shadow pass, with 16–25 alpha-tested bough cards per tree. All forest chunks and terrain tiles were submitted even when outside the view frustum.
   - The near-field terrain patch (6.5k erosion-relief evaluations) was rebuilt synchronously in a single frame every 140 m, producing periodic hitches.
   - Planar reflection ran at half the already-scaled scene resolution; adaptive quality started at 1.0 and reacted only after 90 frames (~1.5 s), so slow devices stayed slow for seconds.

2. **Water did not read as water.**
   - The wave normal was three blobby 3D value-noise samples with weak planar distortion, producing a repeating noisy pattern instead of coherent swell, ripples, local calm, and sparkle.
   - The shoreline mask was an analytic formula from the un-eroded height function applied across the entire lake (`shore` was 1 everywhere on water), so moving foam covered the whole lake. It was not tied to the real terrain height field, so depth colours, transparency and shoreline foam did not follow the actual lakebed and islands.
   - The planar reflection was blurred, underexposed and barely distorted; sun glitter was one narrow power lobe.

3. **Forests were two identical meshes repeated.**
   - Instance per-tree rotation/scale/tint did not exist in the earlier build; even after adding it there were only two conifer shapes, one leaf texture and a uniform scatter across the whole eligible height band, so silhouettes, foliage density, species mix and distribution still looked artificial.

4. **Terrain was a smooth procedural mesh with flat procedural colour.**
   - Steep cliffs sampled the same planar detail map as flat ground (stretched), had no triplanar rock material, no baked sky-occlusion/cavity, and the mountain surface relied on per-pixel procedural noise. Distant ridges were not culled per tile or separated strongly enough by aerial perspective.

5. **Lighting/atmosphere produced an artificial cast.**
   - The per-fragment `grade()` applied gamma lift to every surface before the composite applied filmic tone mapping again, and the weather palettes (purple-blue golden hour fog/sky, blue storm light, default Sunrise) drifted from natural cinematic daylight. Clouds were only a noisy density term inside the ray march, with no proper cloud layer, lit edges or layered mist geometry.

6. **Aircraft and camera composition were weak.**
   - The chase camera sat far back (17 m), making the aircraft small. Paint/metal classification was heuristic, canopy glass was a faint tint with little environment reflection, and the propeller blur disc had no blade structure.

7. **Launcher icon was not packaged.**
   - The generated `.freemilk/icon.png` was only the FreeMilk thumbnail; the manifest had no `android:icon` until the previous commit added `app/src/main/res/drawable-nodpi/ic_launcher.png`.

8. **HUD spacing defects.**
   - UP/DOWN circles overlapped by 0.1 unit, numeric values were centre-aligned against fixed units (gaps changed with digit count), and labels/values lacked consistent anchors.

## Correction roadmap (implemented in code)

| Area | Correction |
| --- | --- |
| Water | Real lake depth texture sampled from the shared height field; depth-based colour/transparency/shoreline foam following actual shore and islands; coherent directional swell trains + detail-map gradients; planar reflection of mountains/sky/forest/buildings with ripple distortion; multi-lobe sun glitter; storm whitecaps and wake; rotated opaque-bed shoreline blend. |
| Forests | Four distinct conifer architectures plus a dead snag; 2×2 leaf-bough atlas with dense/sparse/warm foliage; per-instance rotation, scale, height, lean, UV cell/flip and tint; elevation/slope/cluster-driven species distribution and treeline; chunked instance buffers with CPU frustum culling and distance LOD. |
| Terrain | Baked vertex sky-AO/cavity/macro variation from the actual height field; triplanar cliff rock material with strata and cracks; sharper snow/rock/scree/grass transition; extra mountain rock outcrop geometry; stronger aerial perspective; terrain tiles frustum-culled in all passes. |
| Atmosphere | Natural weather palettes with Clear Noon default; Rayleigh/Mie-inspired sky gradient; ray-plane cloud deck with lit edges; cloud noise removed from the expensive mist ray march; layered lake mist geometry; tuned filmic exposure/grading and split-tone; shadowed volumetric shafts kept only for sky/terrain. |
| Aircraft/camera | Closer lower rear-follow chase camera with prominent aircraft; clearcoat-like paint, metallic hardware, two-sided Fresnel canopy with environment/sun reflections; structured propeller blur; extra cowling/spinner/antenna/gear details. |
| HUD | Reference layout preserved; UP/DOWN spacing fixed; right-aligned values with fixed unit anchors; consistent label/value typography and margins. |
| Performance | Frustum culling for terrain tiles and forest chunks; tree shadow/reflection fractions gated by quality; incremental patch rebuild across frames; quantised adaptive render scale up to native; 5-tap speed blur; 2-tap shadows; 2–6 volumetric steps; texture-based water/terrain detail. |

Tests stay on the pure `Valley`/`Flight`/`Weather`/`Tour`/`FlightLog` logic; visual verification is done by the emulator instrumentation job that installs the debug APK, runs gameplay and captures real screenshots.
