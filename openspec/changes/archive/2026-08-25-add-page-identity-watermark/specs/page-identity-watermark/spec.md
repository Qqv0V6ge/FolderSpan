## Purpose

Provide a cross-platform, machine-readable page identity in FolderSpan screenshots while preserving the rendered UI, accessibility tree, and pointer behavior.

## ADDED Requirements

### Requirement: The active page has a stable identity
The application SHALL maintain a non-blank identity for the page currently rendered at the application root. Host routes SHALL use their route key, a missing or blank identity SHALL fall back to the home route key, special root states SHALL identify the screen they render, and nested Pro navigation SHALL publish the active nested route identity rather than only its host container identity.

#### Scenario: Home is the initial identity
- **WHEN** the application has not published another active route
- **THEN** the page identity is the home route key `HomeScreen`

#### Scenario: Host payload route becomes active
- **WHEN** navigation activates a payload route with route key `ToolboxScreen`
- **THEN** the page identity becomes `ToolboxScreen`

#### Scenario: Blank identity is rejected
- **WHEN** a caller attempts to publish an empty or whitespace-only identity
- **THEN** the page identity falls back to the home route key

#### Scenario: Nested Pro route changes
- **WHEN** the Pro back stack changes from one nested route to another
- **THEN** the page identity changes to a namespaced identity for the new nested route

#### Scenario: Special root state is rendered
- **WHEN** the application renders its crash, welcome agreement, or standalone onboarding state outside the host navigation stack
- **THEN** the page identity names that rendered state

### Requirement: The root surface carries an imperceptible watermark
The application SHALL draw the active page identity across eligible root surfaces after normal content rendering. The watermark MUST NOT add accessibility semantics, intercept pointer input, or create a perceptible checkerboard whose luminance swing exceeds `2/255` under the defined rendering test.

#### Scenario: Normal application content is rendered
- **WHEN** an eligible root surface is drawn
- **THEN** normal content is drawn first and the active identity watermark is drawn over the resulting pixels

#### Scenario: Assistive technology inspects the screen
- **WHEN** the watermark is present
- **THEN** it adds no semantics node and does not hide the semantics of the underlying UI

#### Scenario: User interacts with the screen
- **WHEN** the watermark is present over an interactive control
- **THEN** pointer input reaches the underlying control unchanged

#### Scenario: Surface is too small
- **WHEN** either surface dimension cannot contain at least twelve watermark cells
- **THEN** no page identity watermark is drawn

### Requirement: Watermark payloads are bounded and integrity protected
The watermark payload SHALL contain a recognizable format marker, a format version, a bounded UTF-8 page identity, and an integrity check. Identity data MUST be limited to 60 UTF-8 bytes without splitting a multi-byte character, and invalid, truncated, unsupported, or integrity-failing payloads MUST NOT return an identity.

#### Scenario: Valid identity is packed and unpacked
- **WHEN** a non-blank identity of at most 60 UTF-8 bytes is encoded and decoded
- **THEN** the original identity is returned

#### Scenario: Long UTF-8 identity is encoded
- **WHEN** an identity exceeds the payload limit
- **THEN** the longest valid UTF-8 prefix of at most 60 bytes is encoded

#### Scenario: Payload is damaged
- **WHEN** payload bytes fail the integrity check
- **THEN** decoding returns no identity

#### Scenario: Payload is truncated or unsupported
- **WHEN** the payload is incomplete, has an unknown marker, or has an unsupported version
- **THEN** decoding returns no identity

### Requirement: Screenshot decoding tolerates common capture transformations
The shared decoder SHALL recover a valid identity from supported lossless and JPEG image data when sufficient watermark cells remain. It SHALL support aligned full frames, cropped regions with unknown tile origin, nearest-neighbor downscaled captures, resampled captures, and captures containing visually busy regions. Images too small to contain the minimum cell population or images without a valid payload SHALL return no identity.

#### Scenario: Lossless screenshot is decoded
- **WHEN** a sufficiently large lossless screenshot contains a valid watermark over a light, dark, neutral, or partly busy background
- **THEN** the embedded page identity is returned

#### Scenario: JPEG screenshot is decoded
- **WHEN** a sufficiently large JPEG screenshot contains a valid watermark and retains the signal at the supported compression levels
- **THEN** the embedded page identity is returned

#### Scenario: Screenshot is cropped
- **WHEN** an arbitrary crop retains the minimum required watermark cells
- **THEN** the decoder searches the possible cell and tile origins and returns the embedded identity

#### Scenario: Screenshot is resized or resampled
- **WHEN** a capture is downscaled or subsequently resampled while retaining a recoverable watermark signal
- **THEN** the decoder searches supported cell sizes or proportional grids and returns the embedded identity

#### Scenario: Image has no valid watermark
- **WHEN** no candidate payload passes marker, version, length, and integrity validation
- **THEN** the decoder returns no identity

### Requirement: A standalone screenshot decoder is available
The repository SHALL provide a command-line decoder for PNG and JPEG files that uses the same payload contract as the shared application decoder. It SHALL print only the recovered identity on standard output when successful, distinguish missing input from an unrecognized watermark with process exit status, and avoid reporting an identity unless all payload validation succeeds.

#### Scenario: Command-line decoding succeeds
- **WHEN** the decoder is invoked with an existing supported screenshot containing a valid watermark
- **THEN** it prints the identity and exits with status `0`

#### Scenario: Screenshot contains no identity
- **WHEN** the decoder processes a supported image without a valid watermark
- **THEN** it reports that no page identity was found and exits with status `1`

#### Scenario: Screenshot path is invalid
- **WHEN** the decoder is invoked with a path that is not a file
- **THEN** it reports the missing file and exits with status `2`

### Requirement: Decoders reject false positives consistently
The shared and standalone decoders MUST use the same marker, version, identity length, bit order, polarity, and integrity rules so that a screenshot is not accepted by one decoder and rejected solely because the payload contracts differ.

#### Scenario: Candidate has a plausible bit pattern but invalid integrity
- **WHEN** either decoder encounters a candidate whose header is plausible but whose integrity value is invalid
- **THEN** both decoders reject the candidate
