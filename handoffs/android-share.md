# Android Share integration

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/android-share.md) · [Privacy](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/PRIVACY.md)

Make Snap Copy available in the Android Sharesheet for supported files and text.

Requires the native sender queue. Share and picker inputs converge before validation.

Related handoffs — [Reverse Copy](reverse-copy.md) · [Snap Paste](snap-paste.md)

## Integration points

Extend `AndroidManifest.xml` and both cold-start and new-intent dispatch in `MainActivity.kt`. Keep ACTION_VIEW for transfer links independent.

## Implementation

1. Handle `ACTION_SEND` and `ACTION_SEND_MULTIPLE`. Normalize EXTRA_TEXT, EXTRA_STREAM and ClipData without duplicates. Accept supported content URIs with temporary read grants. Treat MIME, size and name as untrusted.
2. Show rejected items, review survivors and choose new transfer, Receive QR or approved pair. Stream via ContentResolver or stage bounded private copies when a grant may expire. Never request broad storage access for this feature.

## Acceptance

Share from Gallery, Files and a browser. Test duplicate intent delivery, invalid paths, a mixed batch, loss of permission and back navigation. No network write before user confirmation.

**Cross-client check [AS](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Test single and multiple shares, duplicate content URIs, revoked grants, configuration changes and cancellation from the system share sheet.
