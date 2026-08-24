## 1. Route Identity Infrastructure

- [ ] 1.1 Add the stable `routeKey` contract to host routes and initialize shared page identity state with the home route key.
- [ ] 1.2 Observe host navigation changes and publish payload-route, home, crash, welcome agreement, and standalone onboarding identities.
- [ ] 1.3 Publish namespaced nested Pro route identities, including parameter discriminators that avoid raw confidential content.

## 2. Watermark Payload and Rendering

- [ ] 2.1 Implement bounded UTF-8 payload packing and unpacking with marker, version, length, bit order, and CRC32 validation.
- [ ] 2.2 Implement deterministic polarity, fixed-cell tiling, and repeated bit placement for page identities.
- [ ] 2.3 Draw the active watermark after root content at `1/255` alpha without adding semantics or pointer interception.

## 3. Shared Screenshot Decoding

- [ ] 3.1 Implement luminance integral statistics, aligned-grid fast recovery, local residual scoring, and payload validation.
- [ ] 3.2 Add phase-shifted crop recovery, proportional full-frame grids, flat-cell gating, and supported resampling fallbacks.
- [ ] 3.3 Return no identity for undersized images and candidates that fail marker, version, length, UTF-8, or CRC validation.

## 4. Standalone Decoder

- [ ] 4.1 Implement PNG/JPEG loading, shared-format payload recovery, command-line output, and exit statuses in the existing decoder script.
- [ ] 4.2 Vectorize proportional cell extraction and prefilter tile origins by the fixed payload header before full scoring.
- [ ] 4.3 Verify the Python constants, polarity, bit packing, and CRC behavior remain contract-equivalent to the shared decoder.

## 5. Automated Coverage

- [ ] 5.1 Add common tests for payload round trips, UTF-8 bounds, CRC rejection, tile layout, and synthetic recovery.
- [ ] 5.2 Add navigation tests for home fallback, payload-route changes, special root states, and nested Pro route changes.
- [ ] 5.3 Add JVM image tests for lossless backgrounds, JPEG compression, cropping, downscaling, resampling, busy regions, and the luminance contrast bound.
- [ ] 5.4 Syntax-check and benchmark the standalone decoder with representative successful and negative captures.

## 6. Verification

- [ ] 6.1 Run `:core:jvmTest` and `:app:shared:jvmTest`, recording any environment-only dependency or platform limitations.
- [ ] 6.2 Run OpenSpec strict validation and confirm the final change contains no unnecessary page-identity source file or generated Python cache.
