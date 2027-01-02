# Burn after download for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/burn-after-download.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

## Sending and receiving

The [bottom bar](../app/src/main/java/cc/snapcopy/app/ui/SnapCopyScreen.kt) shows **Burn** between **Scan** and **Upload** or **Retry failed** when at least one upload can be edited. The button uses the primary color. The [gallery](../app/src/main/java/cc/snapcopy/app/ui/TransferGallery.kt) uses an orange flame to identify files marked for burn. Recipients can see this setting. Only the sender can change it. The [screenshots](../README.md#burn-after-download) show both directions. [Sender](../app/src/main/java/cc/snapcopy/app/Sender.kt) applies queued settings to uploads and sends published UUIDs for edits. A confirmed transfer locks the setting. A confirmed burn retires the row after one second and preserves its count.

[DownloadClaim](../app/src/main/java/cc/snapcopy/app/data/DownloadClaim.kt) checks the response against the reviewed burn setting. It releases failed saves and retries an uncertain confirmation with the same claim. A missing file alone never proves a burn. A browser can confirm before writing to disk.

## Verification

[ReverseCopyTest](../app/src/test/java/cc/snapcopy/app/ReverseCopyTest.kt) and [DeliveryTest](../app/src/test/java/cc/snapcopy/app/DeliveryTest.kt) passed for burn updates, claims, receipts and cleanup. The [gallery tests](../app/src/androidTest/java/cc/snapcopy/app/GalleryDeviceTest.kt) and [upload tests](../app/src/androidTest/java/cc/snapcopy/app/ReverseCopyDeviceTest.kt) check the order and visibility of actions, flame placement, badge colors, selection and one-line totals after removal. Test competing devices against the matching API before release.

**Cross-client check [BA](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Race two readers, abort one, confirm a retry and replay the old confirmation after a replacement. Only the confirmed revision becomes unavailable.
