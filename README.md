# SafeBrowse for Android

SafeBrowse is an on-device adult-content awareness prototype for Android.

## Current detection prototype

The app captures the screen only after the user grants Android MediaProjection consent. It samples a frame about every 1.5 seconds and runs a TensorFlow Lite NSFW classifier entirely on-device. A high classifier score triggers a local Android notification.

The model is fetched by the GitHub Actions build from a pinned upstream commit, verified against its Git blob SHA-1, and bundled into the APK. No model download is needed after installation. Captured images are processed in memory and discarded; SafeBrowse does not upload or save screen frames.

## Model scope and known limitations

The initial model is derived from Yahoo Open NSFW and is aimed mainly at pornographic imagery. Yahoo explicitly notes that its model does not address NSFW sketches, cartoons, text, or graphic violence, and that classification errors are expected. A classifier score is only an estimate.

Video is sampled rather than analysed frame-by-frame. Small images, fast-changing content, overlays, secure app surfaces, or certain app rendering paths may be missed. False positives are also possible.

Selective blur or reliable modification of another app's user interface is not implemented. Android does not provide an ordinary app with universal access to all other apps' screen pixels or a way to edit their UI.

## Build

GitHub Actions builds a debug APK. Download the SafeBrowse-debug-apk artifact from the successful workflow run.

## Target device

Nubia A56, Android 15.
