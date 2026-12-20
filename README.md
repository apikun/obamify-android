# obamify for Android

**revolutionary new technology that turns any image into obama — now in your pocket.**

A full native Android port of [Spu7Nix/obamify](https://github.com/Spu7Nix/obamify)
(the original desktop/web Rust app, also [available on the web](https://obamify.com/)),
rewritten from scratch in Kotlin with a modern dark Material 3 UI.

![how it works](https://github.com/Spu7Nix/obamify/raw/main/example.gif)

## What it does

obamify rearranges the pixels of any image so they recreate Obama — then plays a
boids-style animation where every pixel flies from your image into its
obamified position (and back, if you reverse it).

| | |
|---|---|
| Morph viewer | Watch pixels fly between your image and obama; play / reverse / replay |
| Presets | 5 bundled transformations (wisetree, blackhole, cat, cat2, colorful) + all your own |
| Generator wizard | Pick any photo, crop/zoom/offset source **and** target, overlap preview to align eyes |
| Algorithms | **fast** (annealed swap hill-climbing) and **optimal** (exact Kuhn–Munkres assignment) |
| Advanced settings | resolution 64–256 cells, proximity importance 0–50 |
| Draw mode | Paint strokes on a canvas that continuously re-obamifies (desktop-only feature, now on mobile) |
| GIF export | Records the transformation as an animated GIF (400px, 8fps, up to 140 frames) |
| PNG export | Share the current frame as a PNG |

## Download

Every push to `main` is built by GitHub Actions — grab the latest APK from the
[Releases](../../releases) page (`app-debug.apk`, install directly), or build it yourself:

1. Open the project in **Android Studio** (Hedgehog or newer)
2. Let it sync Gradle
3. Run on a device with **Android 8.0+** (API 26+)

Or from the command line: `./gradlew assembleDebug` → APK at `app/build/outputs/apk/debug/`.

## How it works (the real answer — the original README just says "magic")

1. Your source image is cropped to a square and resized to an N×N grid of cells
   (default 128×128). The obama target is processed the same way, plus a
   per-cell importance weight map (so the face features matter more).
2. Every cell of the target must receive exactly one pixel from your image.
   The cost of putting pixel `p` into cell `c` is
   `colorDistance(p, c) * weight(c) + (spatialDistance(p, c) * proximityImportance)²` —
   the proximity term keeps your image recognizable inside the obama mosaic.
3. The **fast algorithm** runs annealed random swap hill-climbing until the
   improvements dry out. The **optimal algorithm** solves the assignment
   exactly with the Kuhn–Munkres (Hungarian) algorithm — O(n³), so it is
   extremely slow at high resolutions (same as the original).
4. A spring/boids simulation flies every pixel from its source cell to its
   assigned cell (personal space, alignment, wall forces included).
5. The result is rendered as a grid of colored cells; in Draw mode a
   continuously-running variant re-assigns pixels as you paint, keeping
   strokes coherent via stroke-rewards.

The whole core (assignment algorithms, morph simulation, drawing process,
GIF89a encoder with median-cut palette + LZW) is pure Kotlin, ported
1:1 from the original Rust sources. The `com.apikun.obamify.core` package has
zero Android dependencies and passes a JVM test suite.

## Project layout

```
app/src/main/java/com/apikun/obamify/
├── core/            pure-Kotlin port of the Rust core (testable on the JVM)
│   ├── ObamifyCore.kt      heuristic + genetic + Kuhn-Munkres + crop/scale
│   ├── MorphSim.kt         boids-style morph simulation
│   ├── DrawingProcess.kt   draw-mode live obamification
│   ├── GifEncoder.kt       GIF89a encoder (median cut + LZW)
│   ├── FrameRenderer.kt    CPU rasterizer for captures
│   └── ImageBlend.kt       overlap preview blending
├── engine/          Android glue: engine state, image loading, coroutines
├── data/            preset store (bundled assets + user presets)
└── ui/              Jetpack Compose UI (dark Material 3)
```

## Credits

- Original app, algorithm and assets: **[Spu7Nix](https://github.com/Spu7Nix)** — MIT license
- Android port: Kotlin/Compose rewrite of `src/app.rs`, `src/app/calculate/*`,
  `src/app/morph_sim.rs`, `src/app/gif_recorder.rs` and `src/app/gui.rs`
- Bundled target/weights images and presets come from the original repository

## Notes & differences from the desktop app

- Render resolution is 1024px (desktop uses 2048px) for smoother 60fps on phones.
- Preset deletion: tap-and-hold a preset chip (available once you have more than 5).
  Deleting a bundled preset hides it permanently (restorable by clearing app data).
- The GIF share sheet replaces the desktop "save file" dialog.
- Same limits as the original apply: the optimal algorithm above ~96px is
  effectively "go make a coffee" territory.
