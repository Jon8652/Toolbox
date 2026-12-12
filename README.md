# Toolbox for Android

Merge PDFs, resize photos, trim recordings and convert files on your phone. Every tool works offline, including in airplane mode.

📲 **[Download the public Toolbox 1.6.0 APK](https://github.com/Jon8652/Toolbox/releases/download/v1.6.0/Toolbox-1.6.0.apk)** · [Release notes and checksum](https://github.com/Jon8652/Toolbox/releases/tag/v1.6.0)

Requires Android 8.0 or later. Open the APK on your phone and tap **Install**, or **Update** if Toolbox is already installed. If Android asks, allow installation from the browser or file manager you used.

## First run

In Photos, Files or a chat, choose **Share → Toolbox**. Merge PDFs or videos, join or mix audio, or save a separate compressed or converted file for each shared clip or track. Turn photos into a collage, a PDF or a ZIP of JPEGs. For a single file, **Open with → Toolbox** also works.

1. Tap **Merge PDFs** on the home screen, then **Choose PDFs**. Pick two documents using Android’s file picker.
2. Put them in reading order, tap **Save merged PDF…** and choose where to save the result.
3. Open **History** to check progress or cancel the job. Later, tap its record to open the tool again.

## 🧰 What you can do

- **Work on a PDF.** Tap existing text to edit it and preview the result. Sign a page, redact a passage or export selectable text to Markdown.
- **Prepare photos.** Enlarge photos or pixel art by up to 4×, straighten a page scan or rotate and frame each photo in a collage.
- **Edit video and audio.** Trim a recording, mute a clip, add subtitles or turn a sequence of photos into a slideshow. Extract a soundtrack or cut a ringtone.
- **Clean up text and data.** Compare two drafts, find and replace with a regular expression, preview Markdown or turn a CSV table into an Excel workbook.
- **Inspect Android apps.** Read an APK’s package and signing details, or export the APK files for an installed app.

Pin and reorder your favorite tools in **Settings → Pinned tools**. For input formats, output formats and limits by operation, see the [support matrix](docs/support-matrix.md). For walkthroughs, see the [user guide](docs/user-guide.md).

## 🔒 Files and privacy

Toolbox has no internet permission, ads or trackers. You choose what to open and where to save it. **Files** lists the documents you’ve used or created in Toolbox. You can also lock the app with a PIN, pattern or biometrics, keep password-protected notes and clear the clipboard.

## Build from source

<details>
<summary>Android Studio setup and debug build</summary>

Open the project in Android Studio with JDK 21, Android SDK Platform 37.2 and Build Tools 36.0.0. Build the debug APK from the project root.

```sh
./gradlew :app:assembleDebug
```

In PowerShell, use `.\gradlew.bat :app:assembleDebug`. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

[Architecture and build guide](docs/development.md) · [Release verification](docs/verification.md) · [Bundled audio and video codecs](feature/video/FFMPEG-CAPABILITIES.md)

</details>

## License

Toolbox’s source code and documentation use the [MIT License](LICENSE). Bundled libraries and fonts retain their own licenses. [Third-party notices and redistribution](docs/development.md#attribution-and-redistribution)
