## Context

See `proposal.md` for motivation. FolderSpan renders shared Compose UI across Android, Desktop, iOS, and Web, while navigation spans a host `AppRoute` stack and a nested Pro back stack. The watermark must therefore be generated in shared code, drawn once at the application root, and updated by both navigation layers. Its one-level pixel contrast is deliberately weaker than typical screenshot compression noise, so recovery needs redundancy, phase search, noise gating, and integrity validation.

The implementation must not add a semantics layer or pointer handler, because either would change accessibility or input behavior. Decoder false positives are also unacceptable: route identities are consumed as machine-readable diagnostic data rather than as a visual hint.

## Goals / Non-Goals

**Goals:**

- Keep page identity ownership with the existing route and state types instead of creating a separate page-identity model file.
- Encode up to 60 UTF-8 bytes in a repeatable, versioned tile with deterministic polarity and CRC validation.
- Recover identities from full, cropped, compressed, downscaled, and resampled screenshots on both shared Kotlin and developer Python paths.
- Make the aligned, common decode path cheap and keep exhaustive fallback work practical for large negative captures.

**Non-Goals:**

- Prevent a person with the decoder from discovering the page identity; decodability is the purpose of the feature.
- Encode user content, complete navigation history, account identity, or application state beyond the active route identity.
- Provide a visible watermark, screenshot prevention, cryptographic authenticity, or tamper evidence against an active attacker.
- Introduce a new runtime service, persistence layer, network API, or Gradle dependency.

## Decisions

### 1. Page identity follows existing route keys

`AppRoute` exposes `routeKey`; the home route provides the explicit stable key `HomeScreen`, payload routes retain their screen key, and other host routes fall back to their class name. `MainState` owns the current identity as a state flow and normalizes blank writes to the home key. The host navigator observes route changes, while nested Pro navigation writes its namespaced internal route key through a composition-local callback. Crash, agreement, and standalone onboarding states publish the names of the screens they render because they bypass the host stack.

This keeps identity data beside navigation ownership and avoids the removed dedicated `PageIdentity.kt` file. Alternatives considered were a separate identity registry, which would duplicate every route, and deriving only the host class name, which cannot distinguish nested Pro pages or payload screens.

### 2. Draw one pixel-only overlay at the application root

The root draws normal content and then draws the watermark into the same canvas. No semantics modifier, overlay composable node, or pointer modifier is introduced. Each logical watermark cell is eight pixels square; a 32-by-32 deterministic tile repeats over the surface. White or black at alpha `1/255` encodes the cell value, limiting the tested luminance swing to at most `2/255`.

Root-level drawing covers normal, Pro, onboarding, welcome, and crash content uniformly. Drawing inside individual screens was rejected because it would be easy to omit new routes and could produce inconsistent stacking or clipping.

### 3. Use a compact versioned payload with redundant tiled bits

The payload consists of the `FS` marker, version `1`, a one-byte identity length, at most 60 UTF-8 bytes, and a big-endian CRC32. Bits are assigned to positions in the 32-by-32 tile and XORed with deterministic pseudo-random polarity. Repeating the tile across the frame supplies multiple noisy observations for every bit without increasing payload size.

CRC32 is used to reject accidental false positives, not to provide cryptographic authenticity. A QR code or visible glyph was rejected because it would alter the UI; embedding in image metadata was rejected because screenshots, crops, and JPEG transcodes commonly discard metadata.

### 4. Decode through increasingly expensive recovery stages

The shared decoder converts pixels to luminance and builds integral sums for constant-time cell statistics. It tries the expected aligned eight-pixel grid first, then phase-shifted fixed grids, proportional full-frame grids, gated flat-cell recovery, and selected nearest-neighbor resamples. Crop recovery folds observations into the repeating tile and searches possible tile origins. Local-neighbor residuals suppress the underlying UI; variance and neighbor-spread gates exclude busy cells where the one-level signal is unreliable.

The payload marker, version, length, and CRC remain the final acceptance gate at every stage. Always running the exhaustive search was rejected because normal aligned captures should decode immediately and negative high-resolution images would otherwise be unnecessarily slow.

### 5. Keep the Python decoder contract-equivalent and vectorized

The standalone script mirrors the Kotlin constants, payload format, polarity function, recovery order, and validation rules. NumPy integral images and array operations replace Python per-cell loops. Full-frame proportional sampling is broadcast over arrays, and all possible tile origins are prefiltered against the fixed 32-bit payload header before complete payload scoring. Pillow handles common image formats when present; the existing Tk loader remains a fallback.

Maintaining an independent simplified format for the tool was rejected because it would create screenshots that decode differently in application tests and operational diagnostics.

### 6. Keep verification close to the affected layers

Common tests cover payload bounds, CRC rejection, tile layout, and synthetic recovery. Navigation tests cover home fallback, payload-route propagation, and nested Pro identities. JVM image tests cover lossless backgrounds, JPEG compression, cropping, downscaling, resampling, busy regions, and the contrast bound. The Python decoder is syntax-checked and benchmarked against representative positive and negative captures during implementation verification.

## Risks / Trade-offs

- **[Compression or scaling destroys a one-level signal]** → Repeat each bit across the frame, combine observations, search multiple cell sizes and phases, and use gated/resampled fallbacks.
- **[UI texture overwhelms the watermark]** → Prefer locally flat cells and cap residual contributions before scoring.
- **[Random pixels resemble a payload]** → Require the fixed marker, supported version, bounded length, and CRC before returning an identity.
- **[Fallback searches become slow on large images]** → Use aligned fast paths, integral images, vectorized proportional sampling, and header-prefiltered origin scoring.
- **[The watermark becomes perceptible]** → Keep alpha at `1/255`, disable antialiasing, and retain an automated luminance-swing assertion.
- **[Route keys expose identifiers in shared screenshots]** → Treat route keys as externally observable diagnostic labels; parameterized routes should use bounded non-content discriminators rather than raw confidential values.
- **[Class-derived keys change after renaming]** → Routes that require a long-lived external identity should override `routeKey`; the home key is explicit and blank values normalize to it.
- **[Kotlin and Python implementations drift]** → Mirror constants and validation rules and keep cross-implementation test vectors available during maintenance.

## Migration Plan

1. Add the route-key contract and active identity state without changing existing navigation destinations.
2. Integrate host, nested Pro, and special root-state identity updates.
3. Enable root-level watermark drawing and shared decoding.
4. Add the standalone decoder and complete transformation/contrast tests.
5. Roll back by removing the root draw modifier and identity propagation; no stored data, schema, or network migration is required.
