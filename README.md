# SafeBrowse for Android

SafeBrowse is an on-device adult-content awareness prototype for Android.

## Detection

The app captures the screen only after the user grants Android MediaProjection consent. It samples a frame about every 1.8 seconds and runs a TensorFlow Lite NSFW classifier entirely on-device. Eight overlapping regions of the captured display are examined.

Captured images are processed in memory and discarded. SafeBrowse does not save or upload screen frames, app names, URLs, or browsing history.

## Protection levels

- **Low:** local Android notification only.
- **Medium:** warning overlay with a five-second reflection timer.
- **High:** attempts to move the foreground app to Home (requires the user to enable the Accessibility Helper), then displays a warning.
- **Very High:** 30-second reflection, two-minute on-screen cooldown, then a two-second press-and-hold acknowledgement.
- **Extreme:** 60-second reflection, five-minute on-screen cooldown, then a five-second press-and-hold acknowledgement. An optional device-lock action is available after acknowledgement and requires the Accessibility Helper.

Optional escalation raises the response by one level for each subsequent detection in a 15-minute window, up to Extreme. Only timestamps and counts are stored for this purpose; no browsing history or screen content is retained.

Popup levels require the user to grant Display over other apps. High, Very High, and Extreme use an explicitly enabled Android Accessibility Service only for the global Home action and optional Lock action. The helper does not inspect other apps' windows or content.

SafeBrowse cannot force-stop another app. The Home action backgrounds it; it may remain in Android Recents. The user can always use Android system navigation or stop SafeBrowse from its persistent notification.

## Model scope and limitations

The initial model is derived from Yahoo Open NSFW and is aimed mainly at pornographic imagery. Classification errors are expected. Video is sampled rather than analysed frame-by-frame. Small images, fast-changing content, secure app surfaces, and certain app rendering paths may be missed. False positives are also possible.

Selective blur or reliable modification of another app's user interface is not implemented. Android does not provide an ordinary app with universal access to all other apps' screen pixels or a way to edit their UI.

## Release process

Pushing a commit to main automatically starts GitHub Actions. The workflow builds a debug APK for CI testing and a permanently signed release APK for the versioned GitHub release. The release APK is published for Obtainium.

The permanent signing key is restored from private GitHub Actions secrets and must be preserved for all future releases.

## Target device

Nubia A56, Android 15.
