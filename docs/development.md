# Development

## Run the project

To install Toolbox on Android 8.0 or later, download the APK from the [GitHub releases page](https://github.com/Jon8652/Toolbox/releases).

Open the repository root in Android Studio with JDK 21, Android SDK Platform 37.2 and Android SDK Build Tools 36.0.0. Set `ANDROID_HOME` to the SDK location, or let Studio write `local.properties`. Toolbox supports Android 8.0 (API 26) and later and targets API 37. The project pins Kotlin 2.5.0, Android Gradle Plugin 9.5.0 and Gradle 9.6.0. [Kotlin releases](https://kotlinlang.org/releases.html) · [Android 17 QPR2 SDK](https://developer.android.com/blog/posts/android-17-qpr-2-is-live-in-aosp)

```sh
./gradlew :app:assembleDebug testDebugUnitTest :core:processing:test :feature:text:test :feature:files:test :feature:security:test :feature:devtools:testDebugUnitTest
./gradlew :app:installDebug
./gradlew connectedDebugAndroidTest
```

On Windows, use `gradlew.bat`. Device tests require a running emulator or a USB-connected Android device. Use a full API 35 or later emulator image with the system Files picker to exercise the full suite. ATD images omit DocumentsUI. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. A first development build downloads SDK and Maven dependencies. Once cached, Gradle accepts `--offline`. The installed application works in airplane mode.

## Architecture

| Module | Responsibility |
| --- | --- |
| `:app` | Compose Material 3 screens, Navigation Compose, a Hilt ViewModel with StateFlow, SAF launchers, catalog composition and Hilt engine bindings. |
| `:core:processing` | Processing interfaces, typed file and text settings, option validation, page selections and the timed subtitle model. |
| `:core:jobs` | SAF access, Room entities and DAO, queue ownership, foreground service, progress, publication, cancellation and WorkManager maintenance. |
| `:core:catalog` | Shared feature group, tool and availability types. |
| `:core:media` | Shared local FFmpeg execution, native runtime availability, progress and cancellation. |
| `:feature:pdf`, `:feature:image` | Android processing implementations, format limits, capability declarations and tests. |
| `:feature:text` | JVM text, markup, character encoding, structured data and worksheet processing. The foreground job writes the requested file representation through `TextProcessor`. |
| `:feature:video` | Video job dispatch, MP4 timeline and metadata handling, bounded FFmpeg edits, caption rendering, ABI detection and device tests. The app module owns capture consent, camera delegation and the recording service. |
| `:feature:convert` | Document conversions, safe local package readers and paginated PDF layout. The app binds these and the existing image, video, audio, PDF and text engines to the conversion job runner. |
| `:feature:audio` | Audio inspection, PCM processing, FFmpeg filters and codecs, MP3 tags, waveform rendering and timestamped notes. |
| `:feature:files` | Exact-document identity, source/output roles and search across job and editor-import records. The app checks the current SAF grant when opening a document. |
| `:feature:security` | Password generation, PIN/pattern rules and authenticated note encryption. The app connects these to Android Keystore, biometrics, Room, the clipboard and activity lifecycle. |
| `:feature:devtools` | Android package metadata and signing-certificate inspection, archive inventory and installed base/split APK export. The app supplies the launcher picker and binds both operations to the foreground job runner. |
| `:feature:media` | Composes the Advanced Media & Creation catalog from existing editors and their device capabilities. Video creates storyboards and slideshows, Convert builds portfolios, and the PDF and image editors handle scanned documents. |

The ViewModel owns in-progress selections and observes Room for job state. A submission persists the selected URI grants and records a queued job. The service claims it in Room, streams the sources to the private cache through file descriptors, invokes the selected engine, and publishes the result. Processing is serialized to bound memory and disk pressure. The UI and notification read progress for the same job. The ViewModel queries display names for selected documents. The SAF adapter owns input and output file I/O.

The job database is at Room schema version 4. The 1 → 2 migration added job settings. The 2 → 3 migration adds successful editor imports, recording only the document URI and the time of its most recent import. The 3 → 4 migration adds the tool that launched each new job so History can reopen it. These migrations preserve existing data. Secure notes have a separate private Room database. Jobs record source and destination URIs plus the settings required for processing. Passwords, filled form values, signature paths, image captions, drawn points, EXIF assignments and text editor requests pass to the foreground job in process memory. They are excluded from Room and service intents. An interrupted job needs a new submission. Android can restore image editor controls through activity saved state. Text editor drafts are scoped to the running application. Convert also exposes named presets and a remembered output folder. A folder selected through the system tree picker supplies the grant for newly created children. The maintenance worker retains the selected folder and grants needed by active jobs. A new engine can implement a core processing interface, supply its own settings and input validation, and add a Hilt binding, job dispatch, screen and tests before its catalog entry becomes available.

### Files, cancellation and recovery

For Android Share and Open with, MainActivity keeps the ordered content URIs, MIME type and read-grant flags from the incoming intent. Multi-file shares validate the individual URIs before presenting compatible actions. Toolbox checks the grant and reads file metadata after app unlock. Choosing an action loads the file into the existing editor. On submission, the app passes read access to its foreground service so it can stage the input even if the receiving activity closes. [Receiving shared content on Android](https://developer.android.com/training/sharing/receive)

The system picker requests files stored on the device through `ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT` and `EXTRA_LOCAL_ONLY`. Toolbox checks Android’s URI grant for the selected file, including files from manufacturer and third-party local providers. It retains the grant when the provider permits it. A provider that offers temporary access may require the file to be selected again after that access expires. Saved output folders require a persistent folder grant. Destinations need read/write access for checking and publishing the output. [Android document grants](https://developer.android.com/reference/android/content/Intent#ACTION_OPEN_DOCUMENT) · [Local storage roots](https://developer.android.com/reference/android/provider/DocumentsContract.Root#FLAG_LOCAL_ONLY)

Output must be a new, empty, seekable document. The processor finishes in private storage before copying the result to that document. Cancellation is cooperative at copy-buffer, PDF document/save and image processing stage boundaries. A native bitmap decode or encode can finish its current call before cancellation takes effect. Ordinary publication errors and cancellation trigger an attempt to truncate the newly created output back to zero. The input files remain read-only.

A process kill or device shutdown during the final SAF copy can leave a partial destination. Android document providers do not offer a general atomic commit. On the next process start, unfinished records from the previous process become failed and their scratch directories are removed. Recovery leaves the destination available for inspection. Choose a new destination for a retry. A daily, deferrable WorkManager task clears stale scratch data and releases inactive, unbookmarked URI grants older than seven days.

### Enlarge a photo or video

Image upscaling offers two interpolation methods. Bilinear sampling blends neighboring colors for photos. Nearest-neighbor sampling repeats each pixel into a square for sprites, icons and pixel art. Both use existing source pixels, so fine detail missing from a low-resolution original remains unresolved.

The image decoder checks the oriented source dimensions and output size before allocating pixel storage. The PNG writer draws the full-resolution source into successive strips and feeds scanlines to a single zlib stream. This avoids holding a 64-megapixel output bitmap in memory, preserves transparency and lets the foreground job report progress or stop between strips.

Video upscaling uses the Lanczos filter already bundled with FFmpeg and the existing local movie pipeline. The encoder processes frames sequentially and checks the output dimensions, timing and soundtrack. At 2× each frame contains four times as many pixels. This is available as an opt-in experimental tool with the existing encoder's 2.1-megapixel output budget. It adds no model, native library or network permission.

### Permissions and privacy

Toolbox uses local SAF grants for files and disables app backup. The app lock uses Android’s biometric permission and the legacy fingerprint permission on API 28 or earlier. The manifest omits internet, broad storage and camera permissions. **Record audio** requests microphone access when you choose an output and tap **Start audio recording**. It runs a `microphone` foreground service with **Stop and save** and **Discard** controls. You can revoke microphone access in Android settings. Screen recording requests Android’s capture consent for each session and uses a `mediaProjection` foreground service for silent video. A system camera app handles camera capture with a temporary grant for one private file and manages its own permissions. File exports use a `dataSync` foreground service. Long-running jobs require visible notifications. WorkManager contributes WAKE_LOCK and RECEIVE_BOOT_COMPLETED for scheduled maintenance. AndroidX declares an app-scoped signature permission for private receivers. Clearing app storage removes local history and grants. Saved files belong to the selected document provider.

## Attribution and redistribution

Toolbox's original source code and documentation are available under the [MIT License](../LICENSE). Third-party components retain their own licenses. The APK includes their notices in its assets. [Bundled licenses and notices](../app/src/main/assets/licenses)

To rebuild with a modified FFmpegKit Min library, publish your compatible AAR to a local Maven repository, add that repository to `dependencyResolutionManagement.repositories` in `settings.gradle.kts`, and point the `ffmpegkit` entry in `gradle/libs.versions.toml` to its coordinates. This replaces the library in both `:core:media` and `:feature:video`. Build and sign the APK with your own key. [FFmpegKit provenance and source revisions](../app/src/main/assets/licenses/FFmpegKit-SOURCE.txt)

- Kotlin, kotlinx.coroutines, AndroidX (including Compose, Room, WorkManager, ExifInterface and HeifWriter), and Dagger/Hilt use Apache License 2.0. Retain copyright and applicable notices, distribute the license and identify changes to covered source.
- PDFBox-Android includes Apache PDFBox, FontBox and third-party font and mapping resources. Its complete upstream LICENSE and NOTICE are bundled under `app/src/main/assets/licenses/`. They include the additional terms for those resources. [Port license](https://github.com/TomRoush/PdfBox-Android/blob/v2.0.27.0/LICENSE.txt) · [Port notice](https://github.com/TomRoush/PdfBox-Android/blob/v2.0.27.0/NOTICE.txt)
- The PDF engine includes Liberation Sans 2.1.5 as a fallback font. Its copyright notice and SIL Open Font License 1.1 accompany the original font in the APK. Preserve the license when redistributing it and observe the reserved-name conditions for modified fonts. [Liberation Fonts license](https://github.com/liberationfonts/liberation-fonts/blob/2.1.5/LICENSE)
- The PDF module pins its transitive Bouncy Castle provider, PKIX and utility JARs to 1.87. Their MIT terms require retaining the copyright and permission notices. The distribution includes the upstream license. [Bouncy Castle license](https://github.com/bcgit/bc-java/blob/r1rv87/LICENSE.html)
- Text parsing includes Gson 2.11.0 and SnakeYAML Engine 2.10 under Apache-2.0, commonmark-java 0.33.0 under BSD-2-Clause, jsoup 1.24.1 under MIT and RE2/J 1.9 under BSD terms. Preserve the license texts and copyright notices supplied with the APK. Worksheet ZIP/XML handling uses the platform libraries. [Bundled notices](../app/src/main/assets/licenses)
- FFmpegKit Min 8.1.9 dynamically links the LGPLv3 FFmpeg build. A distributor must supply the applicable notices and licenses, provide access to the corresponding sources and build materials, and preserve recipients’ ability to relink and debug modified library versions. Toolbox ships source references and rebuild instructions, plus the libc++, cpu-features and smart-exception notices. [Binary provenance and relinking instructions](../app/src/main/assets/licenses/FFmpegKit-SOURCE.txt) · [Upstream corresponding source](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
- JUnit and AndroidX Test are test dependencies. Gradle, the Kotlin compiler and the Android SDK are build tools.
