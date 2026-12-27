# Snap Paste for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/snap-paste.md) · [Privacy](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/PRIVACY.md)

Let a user deliberately paste text or an image for transfer and copy eligible incoming text.

Uses ordinary v2 files and the local review queue. Pairing is optional.

## Integration points

Reuse the native sender review queue and the item mapper used by Android Share. Add actions in `ui/SnapCopyScreen.kt` without monitoring the clipboard.

## Implementation

1. Read only after a focused Paste action. Accept bounded plain text, URLs as text and readable image URIs. Convert to ordinary files with neutral unique names. Explain unavailable data and support manual input.
2. Expose Copy after local unlock and bounded text validation. Keep clipboard actions separate from saved file badges and receipts. Clear temporary content when the user cancels or locks.

## Acceptance

Test mixed clipboard data, revoked image URIs, secure relock, empty and large text, rotation and a URL containing private query data.

**Cross-client check [SP](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Round-trip Unicode text, multiline code, a link and a screenshot. Deny clipboard access and confirm manual fallback. Cancel without a network write.
