# SafeBrowse for Android

SafeBrowse is an on-device content-awareness prototype for Android.

## User experience

The app has three bottom-navigation pages: Home, Nafil Tracker, and Settings. Home contains only the protection status and one large round ON/OFF control. Alert, sensitivity, warning-message, prayer-location, and Usage Access options are grouped in Settings. The Android notification tray shows only "Protection is ON" while screen protection is active and "Protection is OFF" when stopped. It does not show detection warnings, protection-duration totals, percentages, or a midnight countdown.

Two alert modes are available:

- **Status and prayer reminders only:** detection warnings are not posted to the notification tray.
- **5-second warning popup:** a full-screen warning overlay with a five-second wait and an OK button.

The popup requires the user to grant Android's Display over other apps permission. Prayer reminders are separate and appear only while the corresponding prayer window is open and that prayer has not been marked complete.

## Detection and sensitivity

The app captures the screen only after the user grants Android MediaProjection consent. Detection now uses a two-stage on-device cascade:

1. The original TensorFlow Lite classifier first checks eight overlapping regions of the full screen. This is retained as the primary path because it was the better-performing approach in earlier device testing.
2. When that pass does not cross the selected threshold, an EraX YOLO11 Nano object detector scans overlapping square regions and returns localized candidate boxes for five explicit-content classes. The classifier then checks those crops as a supplemental path.

The sensitivity setting (50%–99%, default 90%) applies to the second-stage classifier score. Usually, matching results in two of the latest three sampled frames are required. A very strong match from both models can trigger immediately. A small in-memory screen-change signature selects a faster sampling interval (about 0.85 seconds) while content is changing and a slower interval (about 2.2 seconds) when it is stable.

All frame conversion, object detection, crop classification, and temporal voting run locally. Captured bitmaps and crops are recycled after inference. SafeBrowse does not save or upload screen frames, detector boxes, app names, URLs, OCR text, or browsing history. The only persistent detection record is the daily warning count.

## Nafil tracker

The tracker day runs from Fajr until the next Fajr. Salat ul Hajat is a required daily check-off and is available from Fajr until Isha on the same day. A two-way choice offers one optional night prayer: Salat ul Tauba or Salat ul Shukar, available from Isha until midnight on the same day; only one can count per tracker day. Tahajjud is tracked separately and is available from Isha on the same day until Fajr the next morning. The notification tray shows a Hajat reminder from Fajr until Isha on the same day when Hajat is not recorded, a Tauba/Shukar reminder from Isha until midnight on the same day when neither is recorded, and a Tahajjud reminder from Isha until the following Fajr when Tahajjud is not recorded. These reminders are refreshed periodically, work when the main screen is closed after prayer times have been cached, and are restored after a device restart. The tracker shows a month-by-month calendar; selecting a date displays the three prayer check-offs and the SafeBrowse activity summary for that Fajr-to-Fajr day. Prayer windows display the actual Fajr and Isha times loaded for the selected city. Completion history and SafeBrowse usage summaries remain stored locally on the phone; legacy Tawbah and Shukar records are retained and mapped into the updated tracker where possible.

## Turning protection off

Use the prominent in-app toggle to turn protection off. The status notification itself has no action buttons. Pressing Android Back from SafeBrowse also requests a clean stop. Removing SafeBrowse from the Recents task list requests a stop through the service's onTaskRemoved callback. Pressing Home only backgrounds the app; the foreground protection service continues running by design.

Shutdown is serialized on the inference worker so the TensorFlow Lite interpreter is not closed while a frame is being classified.

## Known limits

Both models have limitations and can miss content or produce false positives. The YOLO model's published benchmark is not a guarantee of accuracy on phone screenshots, and its author has not published a complete class-by-class evaluation. The second classifier is an additional check, not a guarantee. Video is sampled rather than analysed frame-by-frame. Secure app surfaces or apps that restrict screen capture may not be visible to MediaProjection. Selective blur or reliable modification of another app's UI is not implemented.

The standalone APK currently packages the arm64-v8a ABI only so it does not bundle unused x86 and 32-bit native inference libraries. This targets the Nubia A56's 64-bit-capable Unisoc T7200 platform. The Android ABI actually supported by the phone can be checked with: adb shell getprop ro.product.cpu.abilist.

The detector is exported from the pinned EraX Anti-NSFW v1.1 YOLO11 Nano checkpoint during CI. The model card identifies the checkpoint as Apache-2.0 and lists the classes anus, make_love, nipple, penis, and vagina. The Android app runs the exported ONNX model through ONNX Runtime's CPU execution provider; no NPU/GPU availability is assumed. Device-specific speed, heat, battery use, and detection accuracy still need to be checked on the target phone.

SafeBrowse does not use an Accessibility Service. Banking apps are not asked to grant or tolerate an Accessibility permission from SafeBrowse.

## Release process

Pushing to main starts GitHub Actions. The workflow verifies the pinned classifier, downloads and checksum-verifies the YOLO checkpoint, exports and smoke-tests its ONNX model, then builds a debug APK and a permanently signed versioned release APK for Obtainium. The permanent signing key is restored from private GitHub Actions secrets and must be preserved for all future releases.
