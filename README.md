# Clarity Camera

An offline-first Android camera app designed to run on entry-level Android phones, including Android 9 devices.

## Current build
- Rear/front camera switching
- Manual shutter capture
- Offline face detection (bundled ML Kit model)
- Face-priority exposure/focus assistance where supported by the camera
- Local photo saving through Android MediaStore
- Capability-aware controls; unsupported manual controls are not presented as working features

## Build
GitHub Actions builds a debug APK on pushes to `main` and on manual workflow dispatch. Download the `clarity-camera-debug` artifact from the workflow run.

## Device compatibility
Minimum Android 6.0 (API 23). Camera2 hardware capabilities vary by device. Manual ISO, shutter speed, and lens focus are not guaranteed; the app must report device support rather than simulate controls.
