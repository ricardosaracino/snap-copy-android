# Burn after download for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/burn-after-download.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

Receive burn-enabled originals without consuming a failed or cancelled save.

Depends on the receipt contract and server-enforced exclusive claims.

Related handoffs — [Transfer receipts](transfer-receipts.md)

## Delivery requirements

Burn defaults off. A sender can toggle **Burn all** and individual fire icons. Apply the setting before publication for queued files. Lock changes during a claim. Explain that only a confirmed save removes the server copy. Unsupported clients must decline protected originals.

After saving, use **Burning** in the pending colour and show burning and burned counts. Retry an uncertain confirmation with the same claim. Once deletion is confirmed, remove the row and preview on both sides. Keep the totals and completion summary even for an empty list. Never delete the saved destination.

## Integration points

Extend the verified save path used for receipts. Keep claim state per revision in the download queue.

## Implementation

1. Check destination availability before acquiring a lease. Stream through the protected path, validate Secure output, publish the destination and confirm once. No preview or dedup action can confirm.
2. Release on failure, clean incomplete output and retain completed local copies. When the server confirms consumption remove the remote preview and show a clear outcome for other readers.

## Acceptance

Race a second phone, cancel at the folder picker, interrupt network service and rotate after save. Never fall back to an unprotected download.

**Cross-client check [BA](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Race two readers, abort one, confirm a retry and replay the old confirmation after a replacement. Only the confirmed revision becomes unavailable.
