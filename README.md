# SharpScale — detail-preserving image upscaler for Android

Upscale photos and graphics without the usual softness. Every quality control is previewed
live at 100 % on your own image, using the exact engine that does the final export.

## Build and run
1. Install **Android Studio** (Ladybug / 2024.2 or newer; JDK 17 is bundled).
2. *File → Open* → select this folder → let Gradle sync (needs internet the first time).
3. Run on a device or emulator with **Android 11 (API 30) or newer**.

Pinned versions (update freely in Android Studio): AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01, Gradle 8.10.2.

## Controls
| Group | Control | What it does |
|---|---|---|
| Size | Scale 1–8× / presets 2–8× / 4K / 8K long edge / exact width × height | Aspect ratio always kept. Memory-aware: the app tells you when the result would not fit. |
| Noise cleanup | Noise reduction | Edge-preserving denoise **before** enlarging, so noise is not magnified. |
| Sharpness | Amount, Radius (Auto or 0.1–4 px), Noise protection, Halo control | Luminance-only sharpening; Halo control bounds the result by the neighbouring source pixels so no bright/dark outlines appear. |
| Detail & texture | Detail, Detail size, Clarity, Film grain | Soft-limited texture boost, mid-tone local contrast, and optional grain so heavy processing does not look plastic. |
| Resampling | Lanczos-3 / Bicubic / Mitchell | Lanczos keeps the most detail, Mitchell is smoothest. Also used for downscaling (kernel widens automatically). |
| Output | PNG, JPEG, WebP lossless, WebP lossy, quality 50–100 | Saved to Pictures/SharpScale. Share/Open buttons afterwards. Transparent images are flattened on white for JPEG. |
| Presets | Balanced, Crisp, Max detail, Clean, Text & graphics, Faithful | Starting points for the sliders above. The preset matching your sliders is highlighted. |
| Metadata | Keep original metadata, Keep Content Credentials | See "Metadata and Content Credentials" below. |
| Appearance | Follow system / Light (day) / Dark (night) | Remembered between launches. |

You can also use **Share → SharpScale** from the gallery.

## Metadata and Content Credentials
Pure-Java reader/writer in `app/src/main/java/com/sharpscale/meta`. It reads the original file's bytes (JPEG, PNG, WebP) and
inserts the data into the header of the saved file; pixel data is streamed through untouched.
* **Kept when the toggle is on:** EXIF (camera, date, lens, GPS...), XMP, and IPTC (JPEG output only), for JPEG, PNG and WebP output.
* **Corrected so they stay truthful:** EXIF/XMP Orientation is reset to 1 (the app already rotated the pixels), pixel dimensions are updated,
  and the old thumbnail is unlinked. No EXIF data is moved, so MakerNote offsets stay valid.
* **Content Credentials (C2PA):** the original record is copied byte-for-byte, **only when the output container matches the original**
  (JPEG to JPEG, PNG to PNG, WebP to WebP). A C2PA signature covers the exact pixels, so after upscaling any verifier will report the copy as
  modified. The app preserves the provenance record; it cannot re-sign it (that needs your own certificate and the C2PA SDK).
* **Not carried over:** the colour profile (pixels are converted to sRGB on import), extended-XMP continuation segments, HEIC/AVIF metadata.
* **GPS location:** Android may hide it from apps. The app asks once for the photo-location permission; if location is still missing, import with **Browse files** instead of Photos.

## How the engine works (`app/src/main/java/com/sharpscale/engine`)
Pure Java, no Android dependencies. Per 512 px output tile (tiles overlap internally so seams are invisible):
1. read the needed source window, 2. denoise at source resolution, 3. separable Lanczos/bicubic/Mitchell resample,
4. clarity → detail → sharpness on luminance only (delta added equally to R, G, B, so no colour fringes),
5. clamp to the local min/max of the **source** pixels (+ a tolerance set by Halo control) — this also removes Lanczos ringing,
6. optional grain, then pack ARGB. Tiles run on a thread pool; memory stays bounded; export can be cancelled.

## Verified in this workspace (JVM harness in `engine-check/`)
Engine compiled and run on a synthetic image (text, hatching, fractal texture) downscaled 4× then upscaled back, compared with the original:
* Tiling: 64 px tiles vs one giant tile differ by at most 1 level (rounding) with every stage enabled; region preview equals the full render.
* Edge sharpness vs original: bicubic 0.22, Lanczos 0.24, **SharpScale default 0.34, Crisp 0.38**, at essentially unchanged PSNR (24.6 vs 24.7 dB) and 0.1–0.2 % of pixels beyond the allowed range. With Halo control = 0 the same sharpening gives obvious halos (9.6 %), which is what the control protects against.
* Edge cases: 1×1 sources, alpha, downscaling, odd sizes, cancellation, invalid regions.
* Metadata: all 15 source/output combinations (JPEG, PNG, WebP x JPEG, PNG, WebP lossy, lossless, alpha) written by the real `MetaWriter` and
  checked with Pillow: images decode, EXIF make/model/GPS kept, orientation = 1, dimensions updated, XMP patched, IPTC kept in JPEG,
  credential bytes identical for same-container copies and refused across formats, RIFF sizes consistent, both TIFF byte orders, and
  "metadata off" gives a byte-identical file (`make_meta_fixtures.py`, `MetaCheck.java`, `verify_meta.py`).
  The test credentials are synthetic bytes, not a real signed C2PA manifest, so validity with a real verifier is untested.
See `docs/sample_comparison.png`. Run it yourself: `python3 engine-check/make_test_image.py`, then `javac` the engine + `EngineCheck.java`, then `metrics.py`.

## Limits and honesty notes
* The Compose UI redesign (glass cards, outlined chips, One UI sliders, theme switch) and the Android parts of metadata handling (permission prompt, MediaStore reading and saving) were written without being compiled or run in the build environment. The engine and metadata code are tested on a JVM; expect to tweak spacing and colours on first run.
* This is a *classical* upscaler. It makes real edges and texture crisp and avoids halos, but it cannot invent detail that is missing from the source the way neural models (Real-ESRGAN etc.) do. For 4×+ on very small or heavily compressed images, a neural model is the natural next step — the engine's `PixelSource`/`TileSink` design lets one be dropped in as an extra stage.
* EXIF metadata is not copied to the output. Wide-gamut (Display P3) photos are converted to sRGB. AVIF output is not offered (not supported by Android's Bitmap encoder).
* Sources above ~48 MP are reduced before processing; very large outputs are limited by the device's heap (the UI shows the limit).
