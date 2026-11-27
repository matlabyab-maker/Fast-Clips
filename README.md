# Fast Clips

A lightweight Android starter project focused on multi-video import, preview, 10-second temporary storyboard thumbnails, and audio-only output configuration.

## Current starter implementation
- Multi-select video import through Android's Storage Access Framework.
- Multiple clips listed in one session.
- Preview playback and clip switching.
- Storyboard thumbnails sampled every 10 seconds (generated on background threads).
- Select All, Invert, Delete, and Show All controls.
- Output options UI: Original, Tag, Rename, Split, and Audio Quality toggle.
- No FFmpeg dependency; no video effects or video codec conversion UI.

## Important implementation status
This is a **starter project**, not a finished exporter. The UI records output preferences, but actual media remuxing/audio re-encoding, exact split-range selection, output-folder creation, metadata writing, and temporary-thumbnail cleanup still need implementation and device testing.

The intended export architecture is:
- Copy the original video track without re-encoding.
- If Audio Quality is off, copy the original audio track.
- If Audio Quality is on, re-encode only the audio track, then mux it with the untouched video track.
- Split each selected time range into a separate output file.
- Save outputs in `/storage/emulated/0/<folder name>` using Android's supported storage APIs (SAF/MediaStore; direct arbitrary-path writes are restricted on modern Android).

## Build
Open this folder in Android Studio (Gradle 8.9+ / Android Gradle Plugin 8.7.3, JDK 17), sync, then build the `app` module.

Package: `com.fastclips.app`
Min SDK: 23
Target SDK: 35


## GitHub Actions build

The workflow is located at `.github/workflows/android.yml`.
It runs on pushes to every branch and can also be started manually from
the GitHub Actions tab using **Run workflow**. The workflow uses Java 17
and Gradle 8.9, then uploads `app-debug.apk` as the
`Fast Clips_v1.0` artifact.

If MGit commits do not appear as expected during synchronization, use
**Pull → Force Pull** in MGit as the repository-sync troubleshooting step.
