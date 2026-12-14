# SafeBrowse for Android

SafeBrowse is an on-device adult-content awareness prototype for Android.

## Privacy
The design target is on-device processing only. Images, screenshots, video frames, and browsing history must not be uploaded to a server.

## Android platform limitations
Android does not give ordinary apps unrestricted access to the pixels displayed by every other app. Cross-app screen capture requires explicit MediaProjection consent and a persistent foreground service/notification. Secure surfaces may be excluded. An overlay can display a warning over other apps when the user grants overlay permission, but it cannot reliably blur only an offending image inside every app.

## Build
The repository is configured to build a debug APK with GitHub Actions. Download the APK from the workflow run's Artifacts section after a successful run.

## Target device
Nubia A56, Android 15.
