# SafeBrowse for Android

SafeBrowse is an on-device content-awareness prototype for Android.

## User experience

The home screen uses a single prominent protection toggle. The persistent Android notification displays only "SafeBrowse — Protection is ON"; it does not expose scan counts or classifier percentages.

Two alert modes are available:

- **Notification only:** a local notification when potential explicit content is detected.
- **5-second warning popup:** a full-screen warning overlay with a five-second wait and an OK button.

The popup requires the user to grant Android's Display over other apps permission. If permission is unavailable, SafeBrowse falls back to a notification.

## Detection and sensitivity

The app captures the screen only after the user grants Android MediaProjection consent. It samples a frame about every 1.8 seconds and runs a TensorFlow Lite NSFW classifier entirely on-device. Eight overlapping regions of the display are examined.

The default alert threshold is 90%. The user can change it from 50% to 99%. To help suppress isolated false positives, two consecutive sampled frames must meet the threshold before an alert is shown. This reduces some false alerts but may miss content that appears briefly or changes quickly.

Captured images are processed in memory and discarded. SafeBrowse does not save or upload screen frames, app names, URLs, or browsing history.

## Turning protection off

Use the prominent in-app toggle or the Turn off action in the persistent notification. Pressing Android Back from SafeBrowse also requests a clean stop. Removing SafeBrowse from the Recents task list requests a stop through the service's onTaskRemoved callback. Pressing Home only backgrounds the app; the foreground protection service continues running by design.

Shutdown is serialized on the inference worker so the TensorFlow Lite interpreter is not closed while a frame is being classified.

## Known limits

The model is aimed mainly at pornographic imagery and can still miss content or produce false positives. Video is sampled rather than analysed frame-by-frame. Secure app surfaces or apps that restrict screen capture may not be visible to MediaProjection. Selective blur or reliable modification of another app's UI is not implemented.

SafeBrowse does not use an Accessibility Service. Banking apps are not asked to grant or tolerate an Accessibility permission from SafeBrowse.

## Release process

Pushing to main starts GitHub Actions. The workflow builds a debug APK and a permanently signed versioned release APK for Obtainium. The permanent signing key is restored from private GitHub Actions secrets and must be preserved for all future releases.
