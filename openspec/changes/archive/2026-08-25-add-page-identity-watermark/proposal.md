## Why

Screenshots currently do not carry a reliable, machine-readable indication of the FolderSpan page that produced them, which makes post-capture diagnostics and screenshot-driven automation ambiguous. FolderSpan needs a cross-platform page identity signal that survives common screenshot transformations without adding visible UI, accessibility nodes, or input interception.

## What Changes

- Give every host navigation route a stable `routeKey`, propagate the active route through the shared application state, and publish nested Pro route identities as their internal back stack changes.
- Draw a low-contrast, tiled page-identity watermark over the composed application content while leaving semantics and pointer input unchanged.
- Encode page identities in a versioned, CRC-protected payload with a bounded UTF-8 identity length.
- Decode identities from image bytes or `ImageBitmap` content, including lossless captures, JPEG captures, cropped regions, resized captures, and visually busy backgrounds.
- Provide a command-line Python decoder for PNG/JPEG screenshots, with vectorized fallback searches for practical recognition latency on large or negative captures.
- Add route propagation, payload, layout, recovery, JPEG, crop, and scaling coverage.

## Capabilities

### New Capabilities

- `page-identity-watermark`: Defines page identity selection, imperceptible root-level watermark rendering, robust screenshot decoding, and the standalone decoder contract.

### Modified Capabilities

None.

## Impact

- Shared application composition and navigation state in `app/shared`, `core`, and `proMain`.
- New shared watermark encoding/decoding APIs in `core` and a developer-facing decoder under `scripts/`.
- Existing Compose rendering, image codec, navigation, and state-flow facilities are reused; no new Gradle runtime dependency is introduced.
- The Python utility requires NumPy and uses Pillow when available, with the existing Tk image fallback retained.
