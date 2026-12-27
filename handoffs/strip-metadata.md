# Strip metadata for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/strip-metadata.md) · [Privacy](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/PRIVACY.md)

Create a cleaned photo in private working storage before sending it.

Needs a shared fixture set and a tested format allowlist.

## Integration points

Use the same preprocessing pipeline for the photo picker, shared URIs and Lens exports. Preserve the source content provider and existing download cleanup boundaries.

## Implementation

1. Decode within memory limits. Normalize orientation, strip disallowed metadata and inspect the encoded output. Check final size, deduplicate work and generate previews from the cleaned version.
2. Keep the cleaned copy through retries, encrypt afterwards and delete working files on completion, cancellation or recovery. Require explicit permission to send an unsupported original.

## Acceptance

Verify output with a metadata reader. Exercise a content URI without a real path, a rotated image, low storage, a corrupt photo and cancellation during encoding.

**Cross-client check [SM](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Use a rotated GPS-tagged JPEG, PNG and an unsupported file. Inspect outbound bytes and preview tags. Verify originals are intact and failures require a decision.
