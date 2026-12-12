# Verification

## Version 1.6.0

The signed APK upgraded 1.5.2 in place on the Android 15 x86_64 emulator. The first-install timestamp was preserved, and the installed APK matched the distribution file by SHA-256. The signing certificate also matches the public 1.5.0 release.

All **285 Android tests** in the app (115), image (45), video (49), audio (32), conversion (17), and foreground-job and storage (27) suites passed. The JVM suites passed **132 tests**. Android lint reported zero errors and 30 warnings. The signed manifest contains neither internet nor broad storage permissions.

| Artifact | Value |
| --- | --- |
| Android version name / code | 1.6.0 / 19 |
| APK size | 21,590,130 bytes (20.59 MiB) |
| SHA-256 | `6dc9c676eff37c044b75f7147180574dcb58bab0ec5c314ede515f0fb26467bc` |

Independent checks shared files from a separate app into the signed release and decoded what Android’s system picker saved.

| Signed release export | Decoded result |
| --- | --- |
| Upscale image | The 2× smooth result was a 64 × 64 PNG and matched a bilinear reference. The 3× pixel-art result was a 96 × 96 PNG with exact replicated colors. |
| Make a collage | All four colors in the first tile moved to their expected positions after rotation. The adjacent tile retained its original framing in the 64 × 32 PNG. |
| Convert audio files | A single folder selection produced two distinct, individually playable WAVs. All 32,000 samples from the FLAC source and all 8,000 samples from the shorter WAV source matched exactly. |
| Upscale video (experimental) | Enabling the setting exposed the tool. The signed APK enlarged a 96 × 64 clip to 192 × 128. All 20 decoded frames appeared in the original order at 10 fps, and the AAC track retained the 440 Hz tone in both halves. |

The video engine enlarged a 960 × 540 motion clip to 1920 × 1080 in 234 ms on the x86_64 emulator. All 60 output frame timestamps matched the input. This times the local engine call, including its output check. Phone performance, SAF copies, clip length and content can change the end-to-end time. A separate test checked a silent clip and a clip with an AAC soundtrack. [Video engine tests](../feature/video/src/androidTest/java/dev/toolbox/feature/video/VideoEditsTest.kt)

The image tests checked 2×, 3× and 4× pixel replication, smooth color transitions across strip boundaries, alpha, EXIF orientation, cancellation and a 12-megapixel output decoded down to its last pixel. Collage tests exercised all four quarter-turn orientations in rectangular tiles. [Upscaling tests](../feature/image/src/androidTest/java/dev/toolbox/feature/image/ImageUpscaleTest.kt) · [Collage tests](../feature/image/src/androidTest/java/dev/toolbox/feature/image/ImageCollectionTest.kt)

| Separate-file share action | Android workflow checks |
| --- | --- |
| Compress videos | Two independently decodable MP4s from clips of different dimensions. The tests exercised automatic bitrate after activity recreation and a common 512 kb/s target. |
| Convert videos | Two Matroska files with the expected container headers, picture dimensions, durations and frame colors. |
| Compress audio files | Two playable AAC/M4A outputs at the expected durations. A second export used lossless FLAC level 2 and checked the PCM checksums for both sources. |
| Convert audio files | Two playable FLAC outputs in the selected folder. The independent signed-release WAV check is recorded above. |

Cancelling the folder picker kept the input list and started zero jobs. With a malformed audio source, the valid sibling still exported. The engine suites also exercised MP4 and Matroska video and WAV, FLAC, AAC/M4A and Ogg Vorbis audio. [Separate-file workflow tests](../app/src/androidTest/java/dev/toolbox/SharedMediaBatchWorkflowTest.kt) · [Audio format tests](../feature/audio/src/androidTest/java/dev/toolbox/feature/audio/AudioFileProcessorTest.kt)

## Version 1.5.2

All 25 Android sharing tests passed. A separate app shared ordered content URIs with temporary read grants. Each media action opened the corresponding editor and saved through the system picker. The suite also covered the eight-file limit, mixed selections, and the existing PDF, photo and single-file workflows. [Multi-file exports](../app/src/androidTest/java/dev/toolbox/MultiShareWorkflowTest.kt) · [Action selection](../app/src/androidTest/java/dev/toolbox/SharedActionsTest.kt)

Three additional Android engine tests verified merging videos of different dimensions and audio layouts, joining tracks with different sample rates, and mixing through the longest track’s tail. The processing, audio and conversion modules passed 23 JVM tests. App lint reported zero errors and 29 warnings. [Video engine test](../feature/video/src/androidTest/java/dev/toolbox/feature/video/VideoEditsTest.kt) · [Audio engine tests](../feature/audio/src/androidTest/java/dev/toolbox/feature/audio/AudioFileProcessorTest.kt)

The signed local APK upgraded Toolbox 1.5.1 in place on Android 15 (API 35). The first-install timestamp was preserved. Android reported version 1.5.2, version code 18, and the installed APK matched the distribution file by SHA-256.

The three media actions were repeated on that signed APK. The system picker saved each result to Downloads for independent decoding.

| Share action | Result from the signed APK |
| --- | --- |
| Merge videos | The 3.5-second MP4 decoded to 35 MPEG-4 Part 2 frames at 96 × 64 with an AAC soundtrack. The chart appeared first, followed by the blue clip padded to the first clip’s canvas. |
| Merge audio | The 1.25-second mono WAV contained all 40,000 samples from the FLAC and WAV inputs in order. Every sample matched. |
| Mix tracks | The 1-second mono WAV contained 32,000 samples. Both inputs played together for the first quarter-second, then the longer track continued alone at the same gain. Every sample was within 0.5 of the expected 16-bit PCM value. |

The APK is 21,586,034 bytes. Its SHA-256 is `ba6b87cbda0c20e882d455b0c91df94bf9916a65c054a0617e9146ca372395af`.

## Version 1.5.1

All four multi-file actions passed on Android 15. A separate test app shared two documents with temporary URI grants, and each test saved the result through Android’s system picker. [Multi-file share tests](../app/src/androidTest/java/dev/toolbox/MultiShareWorkflowTest.kt)

| Export | What the test verified |
| --- | --- |
| Merge PDFs | The receiver kept the selection through activity recreation. The output contained the expected page count and source text in order. |
| Compress photos | The ZIP held two numbered JPEGs in share order. Each decoded with its original dimensions and expected center color. |
| Make a collage | The PNG had the first photo in the left tile and the second in the right tile. |
| Images to PDF | The PDF had two pages. Rendering each page showed the corresponding photo in order. |

The share suites passed 20 Android tests, including single-file regressions, mixed selections, app lock and grant validation. The image engine passed 39 Android tests, and the processing, image and conversion modules passed 28 JVM tests. App lint reported zero errors and 29 warnings.

An independent check installed the signed 1.5.1 APK and verified its SHA-256 on the device. Sharing a JPEG and a PNG into **Compress photos** produced a ZIP whose two JPEGs Pillow decoded at 29 × 41 and 48 × 32 pixels, in that order.

## Version 1.5.0

The Android 15 emulator passed 23 app tests and 27 foreground-job and storage tests. The 11 sharing-specific tests covered system intent resolution, temporary grants, app lock, activity recreation, opening a second file in the same tool, the blur preset and a 48 × 32 JPEG export. A separate fixture app supplied the files. The other app tests exercised the existing picker, PDF and launcher paths. App lint reported zero errors and 29 warnings. [Sharing workflows](../app/src/androidTest/java/dev/toolbox/SharedFileWorkflowTest.kt) · [Intent validation](../app/src/androidTest/java/dev/toolbox/SharedIntakeTest.kt) · [Available actions](../app/src/androidTest/java/dev/toolbox/SharedActionsTest.kt)

The signed release upgraded the public 1.4.0 APK in place on Android 15. The installed APK matched the distribution file byte for byte by SHA-256. A separate check shared a PNG from the fixture app into the optimized build and saved the result through Android’s Files picker. Pillow decoded the exported JPEG at 48 × 32 pixels.

## Version 1.4.0

**Version 1.4.0 passed 127 JVM tests and 158 distinct Android 15 instrumentation tests.** These included 47 video, 39 image, 27 job and storage, 17 conversion, and 28 app workflows. App lint reported zero errors and 29 warnings. Video module lint reported zero errors or warnings.

The signed 1.4.0 APK ran both video exports in airplane mode on Android 15. Muting a 540 × 960 H.264/AAC MP4 preserved the payload, decode time, presentation time and duration of all 237 picture samples. Its compressed copy decoded with all 237 frames and AAC audio and measured 1,686,699 bytes from a 2,570,572-byte source. The same source also passed on 1.3.0. Separate regression cases exercised a single-sample cover before two moving picture tracks, plus declared media durations both shorter and longer than the sample timing table. [Mute timing tests](../feature/video/src/androidTest/java/dev/toolbox/feature/video/Mp4MuteTimelineTest.kt) · [Video editing tests](../feature/video/src/androidTest/java/dev/toolbox/feature/video/VideoEditsTest.kt)

The 1.4.0 resize tests change width and height independently, toggle the aspect lock, replace the source and reopen the saved files to check their pixel dimensions. The pin tests check the saved reading order, tile bounds, destinations and large-text layout. History tests reopen a failed video job and a successful batch watermark job, and upgrade databases created by versions 1–3 of the Room schema. [Resize image tests](../app/src/androidTest/java/dev/toolbox/ImageSizeWorkflowTest.kt) · [Video resize tests](../app/src/androidTest/java/dev/toolbox/VideoDefaultsWorkflowTest.kt) · [Pinned tool tests](../app/src/androidTest/java/dev/toolbox/SettingsWorkflowTest.kt) · [History navigation tests](../app/src/androidTest/java/dev/toolbox/CreationWorkflowTest.kt)

## Earlier releases

**Version 1.3.0 passed 124 JVM tests and 148 distinct Android 15 instrumentation tests.** The device run covered 39 image, 43 video, 26 job and storage, 17 conversion and 23 app workflow cases. Tests compared preview and export pixels after dragging, reordering and recreating a collage. Other cases checked source replacement with one manually edited dimension, rotated images and video, malformed metadata, and SAF providers that return a pipe or a file slice. App lint reported zero errors and 29 warnings. [Collage and scan workflows](../app/src/androidTest/java/dev/toolbox/AdvancedToolWorkflowTest.kt) · [Image defaults](../app/src/androidTest/java/dev/toolbox/ImageSizeWorkflowTest.kt) · [Video defaults](../app/src/androidTest/java/dev/toolbox/VideoDefaultsWorkflowTest.kt)

In airplane mode, the locally signed optimized APK exported the same colored region visible after dragging a collage photo and kept its neighbour's pixels intact. It created a 96 × 184 slideshow from a rotated JPEG. For a measured 740 kb/s picture track, compression suggested 444 kb/s. FFmpeg decoded the entire saved 384 × 216 video.

**Version 1.2.0 passed 116 JVM tests and 236 distinct Android 15 instrumentation tests.** These included 24 app workflows, 54 PDF, 42 video, 35 image, 32 audio, 26 storage and job, 17 conversion, and six APK engine cases. App lint reported zero errors and 28 warnings. The large-file cases included processing an MP4 with a sparse extended-size box above 4 GiB, compressing a JPEG above 128 MiB, and enforcing the device-specific WebP EXIF memory budget. Settings tests exercised the theme, home shortcut order, and independent category ordering across activity recreation.

The signed APK, in airplane mode, opened a PDF from a separate private Android document provider, accepted a tap on the page text, and displayed changed glyphs before saving. Poppler independently read the replacement from the saved copy. For video, FFmpeg decoded the compressed 1920 × 1080 result from a four-track UHD HEVC source. The AVC mute timing regression passed, as did packet-by-packet checks for HEVC recordings with single and changing sample descriptions. [PDF picker workflows](../app/src/androidTest/java/dev/toolbox/PickerPdfWorkflowTest.kt) · [Settings workflows](../app/src/androidTest/java/dev/toolbox/SettingsWorkflowTest.kt) · [Video tests](../feature/video/src/androidTest)

**Version 1.1.0 passed 113 JVM tests and 159 distinct Android instrumentation tests** across the app, PDF engine, conversion engine and foreground jobs on Android 15 (API 35). The device run covered 64 app workflows, 52 PDF cases, 17 conversion cases and 26 job and storage cases. App lint reported zero errors and 24 warnings. The 1.1.0 APK uses the same local test-signing certificate as 1.0.0.

In 1.1.0, Android instrumentation exercises the picker with a separate local `DocumentsProvider` that supplies PDF and PNG fixtures. Other regression tests cover temporary and persistent grants, page selection, deletion, unsupported edits, scan-only PDFs and cancellation. [Picker workflows](../app/src/androidTest/java/dev/toolbox/PickerPdfWorkflowTest.kt) · [PDF tests](../feature/pdf/src/androidTest/java/dev/toolbox/feature/pdf) · [Conversion tests](../feature/convert/src/androidTest)

In airplane mode, the signed APK compressed a PNG selected from the separate provider into a 48 × 32 JPEG, independently decoded with Pillow. Using Downloads, the APK also edited a three-page PDF and exported the result to Markdown. Poppler verified the replacement and confirmed the rendered pixels outside the edited text matched the source. A CommonMark parser verified the page headings, blank page and literal punctuation. All three exports displayed foreground notifications. The original PDF was byte-for-byte intact.


**Version 1.0.0 passed 109 JVM tests and 255 distinct Android instrumentation tests** on two Android 15 (API 35, x86_64) emulators. The device run covered 61 app workflows, 24 foreground job and storage cases, 47 PDF, 34 image, 37 video, 14 conversion, 32 audio and 6 APK engine cases. Every Advanced Media & Creation entry opened its intended editor. Six system-picker tests for this group passed together, including the batch watermark export after its test was updated to reacquire the system filename field. Android lint reported zero errors and 23 warnings for the app.

The locally test-signed 1.0.0 APK upgraded a 0.10.0 installation on Android 15 and retained all four existing History entries through a cold launch. With airplane mode enabled, the optimized app created a two-file PDF portfolio through the system picker. Poppler read its cover and extracted both original files byte for byte. FFmpeg independently decoded all 48 frames of the silent 1280 × 720 slideshow and confirmed both photos lasted exactly two seconds at 12 fps. The storyboard had six chronological tiles with visible timestamps in a 960 × 416 PNG. All three exports displayed foreground notifications.

Version 0.10.0 passed **105 JVM tests and 198 distinct Android instrumentation tests**. The Android 15 run (API 35, x86_64) covered 47 PDF, 34 image, 33 video, 11 conversion, 32 audio, 23 job, 6 APK engine and 12 app cases. Tests compared an analyzer report with Android’s package metadata and the source bytes, inspected an unsigned APK, and exercised malformed input, size limits and cancellation. Extraction tests compared a standalone APK and all three files from an installed split app byte for byte. System picker tests reopened the saved report in both the analyzer and History, verified its SHA-256 and checked which documents appeared under Files. Android lint found no errors. It reported 23 warnings for the app and none for the APK tools module.

An independent 0.10.0 check used the locally test-signed optimized APK in airplane mode. Exporting Toolbox through the system picker preserved all 21,373,042 bytes. Exporting an installed split app produced a ZIP whose three members matched the original APKs. The analyzer then read the exported Toolbox APK. Its report matched the SDK tools `aapt2` and `apksigner` for package and signing details, and matched independent counts of DEX files, native libraries and ABIs. The file SHA-256 matched the original build, and the report opened in the analyzer.

Version 0.9.0 passed **98 JVM tests and 230 distinct Android instrumentation tests**. Two Android 15 (API 35, x86_64) emulators exercised 47 PDF, 34 image, 33 video, 11 conversion, 32 audio, 21 job/migration and 52 app cases. The app count includes successful targeted reruns on the final debug build. The APKs target API 37 and support API 26 and later. Android lint reported zero errors and 21 warnings.

The Files tests covered a successful import without export, rejected oversized input, an unselected sibling, expired grants, source/output filtering and both upgrades to the new Room schema. The lock tests used a real system picker and an enrolled emulated fingerprint, including cancellation, PIN fallback, rapid pattern taps, midpoint insertion and changing the credential. Android 8’s empty-clipboard replacement was exercised on API 35. The Android 8–9 fingerprint compatibility code and physical biometric sensors were outside this device run.

A test-signed copy of the 0.9 R8 APK matched the unsigned package entry for entry. The lock check put Android to sleep, woke it, authenticated with the enrolled fingerprint, force-stopped Toolbox and confirmed the cold launch required the app PIN. With airplane mode enabled on a second emulator, a note survived a cold launch, hid its title and text while locked, rejected a wrong password and reopened with its original contents. The secure screen blocked capture. An edit persisted, and a confirmed deletion survived another cold launch.

Audio tests measure sample counts, mixed channel levels, pitch and tempo, silence boundaries, the fade envelope and changes in output bitrate. They reconstruct split WAV segments, read Unicode MP3 tags through Android and compare the original compressed audio. The batch test checks native FLAC headers and advances playback on both exported files. The recording checks exercise microphone denial, approval, playback, discard and active permission revocation using the emulator’s virtual microphone. Physical microphone quality was outside this test run. [Audio engine tests](../feature/audio/src/androidTest/java/dev/toolbox/feature/audio) · [Batch workflow tests](../app/src/androidTest/java/dev/toolbox/ConversionWorkflowTest.kt)

An independent check used a locally test-signed copy of the optimized 0.8 APK. A stereo WAV went through Android’s picker, displayed a foreground notification and produced a 1200 × 500 PNG. A host-side image decoder verified eight channel levels. After restarting Toolbox, Files listed the source and completed output, filtered them by role and excluded an untouched WAV in the same folder.

Two independent checks exercised the 0.7 optimized APK through Android’s system file picker. Poppler reopened the DOCX-to-PDF export as four A4 pages and recovered all 90 fixture paragraphs in order. Trimming a 16 kHz stereo WAV from 125 to 875 ms produced exactly 12,000 frames. All 48,000 PCM bytes matched the selected source interval. Both exports displayed a foreground notification and completed in History.

The 0.6 optimized mute regression retained all five H.264 samples byte for byte, including their absolute DTS, PTS and stored and presented durations. The original and exported video both present for 1,000 ms. Their edit lists retain the 63 ms leading empty edit and the 937 ms media edit. The terminal stored sample lasts 1,393 ticks at 10,240 ticks per second. The optimized M4A export retained all 17 AAC packet hashes and timings.

The 0.6 optimized resize produced 320×240 MPEG-4 Part 2 video with AAC. All five frames decoded independently and the largest matching frame’s mean RGB difference was 0.80 on a 0–255 scale. All three exports went through the system file picker, displayed a foreground notification and completed in History.

## Reproducing the optimized mute check

To reproduce the optimized mute check, assemble the release APK, sign a local test copy and install it on a supported Android device. Transfer the supplied chart to Downloads, run **Video → Mute video**, and copy the exported MP4 to the host. With Python 3.10+ and FFmpeg on PATH, run the command below. It checks every stored and presented packet hash, timestamp and duration, plus the MP4 edit list and display matrix. [Input fixture](../feature/video/src/androidTest/assets/tone-chart.mp4) · [Independent verifier](../feature/video/verification/verify_mute.py)

```sh
python feature/video/verification/verify_mute.py path/to/muted.mp4
```

## Engine and workflow coverage

Video tests decode the resulting pictures and sound, check colored pixels, cue visibility, GIF delays, clip boundaries, output ordering, metadata changes and audio frequencies. Timing fixtures include an initial empty edit, variable frame rates, B-frames and a 64-bit movie clock. Capture tests exercise Android consent, the system camera, finalized video, cancellation and notification controls. [Video tests](../feature/video/src/androidTest/java/dev/toolbox/feature/video) · [Recording workflows](../app/src/androidTest/java/dev/toolbox/RecordingWorkflowTest.kt)

The JVM tests cover page selections, split-group boundaries, image sizing, passwords and input validation. PDF device tests reopen output files, measure split sizes, resolve bookmark destinations, inspect annotation appearances, compare decompressed page streams and check the encrypted files’ access permissions. The redaction test inspects the RGB pixels inside the embedded PDF image and checks that the new file omits source text, metadata and attachments. [PDF engine tests](../feature/pdf/src/androidTest/java/dev/toolbox/feature/pdf)

Image tests reopen outputs and verify pixels, coordinates, geometry, all six adjustments, masks, chroma tolerance, overlay bounds and opacity. They verify every export format, EXIF edits and stripping, ordered grid and ZIP results, and cleanup after a failure or cancellation. On the API 35 emulator, an independent two-color HEIC fixture decoded correctly, HEIC encoding and decoding both succeeded, and the decoder rejected a multi-image collection. [Image engine tests](../feature/image/src/androidTest/java/dev/toolbox/feature/image)

The JVM text tests cover the 25 Text & Data workflows and SRT/WebVTT, including Unicode boundaries, malformed input, quoted multiline fields, worksheet round-trips, line endings and size limits. Device workflows save a workbook and a subtitle file through the system picker. [Text tests](../feature/text/src/test/kotlin/dev/toolbox/feature/text) · [Editor workflow tests](../app/src/androidTest/java/dev/toolbox/AdvancedToolWorkflowTest.kt)

Job tests migrate a version 1 Room database, dispatch PDF, image and video settings, and check multi-file ordering, transient input, cancellation, destination protection and rollback. App tests exercise catalog routes, permissions, file pickers, foreground execution and saved results. [Job tests](../core/jobs/src/androidTest/java/dev/toolbox/core/jobs) · [App tests](../app/src/androidTest/java/dev/toolbox)
