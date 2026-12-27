# Snap Lens for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/snap-lens.md) · [Privacy](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/PRIVACY.md)

Turn document capture into a reviewed input for an existing phone upload.

Build on the Android sender and Reverse Copy.

Related handoffs — [Reverse Copy](reverse-copy.md) · [Strip metadata](strip-metadata.md)

## Integration points

Keep document capture separate from QR recognition in `QrCameraActivity.kt`. Reuse camera permission handling and feed the sender queue a normal image or PDF.

## Implementation

1. Provide edge detection with editable corners, crop, perspective correction, rotate, retake, reorder and a final preview. Offer a single JPEG or ordered PDF. Use local processing and guard page count, memory and output size.
2. Write temporary pages to private cache, remove source metadata from exported pages and avoid author or path fields in PDF properties. Preserve work over rotation and delete abandoned drafts on recovery. No remote OCR.

## Acceptance

Test denied camera permission, manual corners, dark pages, mixed orientation, cancellation, low disk and a locally readable two-page PDF received on Windows.

**Cross-client check [SL](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Scan two pages, change order, export and receive on a PC. Reject camera permission, cancel midway and simulate insufficient storage. Inspect cache cleanup.
