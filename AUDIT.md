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

## Second audit (installed build feedback: artificial cliffs, still sluggish)

1. **Mountains looked like smooth blobs because the height field itself was built from sinusoidal lumps.**
   - `Valley.buildTerrain` multiplied a linear valley ramp by `1 + .25 sin(...) + .17 cos(...) + ...`, i.e. regular smooth waves, and used only four domain-warp octaves of amplitude modulation. Ridges, couloirs, cliff bands and valley floors never existed in the geometry. The extra ellipsoid rock outcrops added in the previous round made this worse by looking like protrusions sitting on the slope; they were removed.
   - The mesh was shaded with flat face normals (`cross(dFdx(world), dFdy(world))` in the fragment shader). On 48 m triangles this produced visible flat-facet, low-poly shading that read as "cartoon" regardless of textures.
   - Rock shading reused the ground detail noise instead of a geological material and the aerial haze extinction was far too weak for high-altitude peaks, so distant mountains stayed hard and saturated.

2. **Remaining lag had separate CPU/GPU causes than the first round.**
   - Dynamic resolution changed the scene FBO dimensions whenever adaptive quality stepped, recreating RGBA8/depth/AO/bloom/reflection textures and FBOs every few seconds (periodic stutter).
   - Full-resolution composite always ran 5-tap sharpening and 5-tap speed blur at cruise speed (the blur was active from 58 m/s, below normal cruise).
   - The main scene shader still ran a volumetric noise ray march on terrain and sky pixels regardless of quality, and the monolithic shader's register pressure affects even simple pixels.
   - Shadow pass redrew the full 12 km terrain tile (131k triangles) and the entire valley rock/village buffers even though its ortho box covers only ~2 km around the aircraft.
   - Trees were capped at 40k accepted instances in dense clusters (unbounded), so alpha-tested bough overdraw remained heavy.
   - Ground/debug geometry was fine; no missing texture assets caused a rendering failure. The perceived "not rendering properly" came from faceted normals, artificial silhouette and missing atmospheric separation rather than an API fault.

### Second correction implemented

- New alpine height model: six-octave weight-feedback ridged multifractal with periodic domain folding, sharper crests, low valley floor, steep valley walls from ~750–2050 m laterally, mountain mass and rib detail, plus stronger hydraulic gully carving and thermal talus. Islands and collision routes preserved.
- Smooth per-vertex terrain normals stored in a dedicated VBO (buffer 27) and updated patch normal VBO; terrain/patch shaded with interpolated normals; non-terrain meshes keep face normals.
- Dedicated 512² generated rock texture (strata, fracture network, mottling) sampled triplanar in terrain cliffs and rocks; snow now accumulates in high gullies and falls off steep faces; grey granite palette replaces brown blobs.
- Stronger altitude-independent + valley-weighted analytic haze fading distant terrain into horizon colour, with direct sun scattering tint; volumetric ray march now only at quality > 0.6 and capped at 4 steps.
- Fixed-size scene/reflection/AO/bloom textures with viewport-scaled rendering: adaptive resolution now only changes viewports, never reallocates FBOs. Reflection updates at 30 Hz with stored scale mapping.
- Composite taps reduced (3-tap speed blur starting at 70 m/s, sharpen disabled below quality 0.55, SSAO skipped below 0.4); shadow map uses near-field patch + nearby trees + aircraft instead of whole tiles; tree instances capped at 18,000 with zone frustum culling.
