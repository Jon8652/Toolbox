# Toolbox for Android

Toolbox 1.4.0 processes files on the device. It includes 30 PDF operations, 23 image tools, 25 Text & Data tools, 27 video workflows, 20 conversion operations and 22 Audio workflows. Files shows documents used or created by these tools. Security & Privacy includes a password generator, app lock, encrypted notes and clipboard clearing. Developer tools can analyze and extract APKs. Advanced Media & Creation brings 16 workflows together, including storyboards, photo slideshows and mixed-file PDF portfolios. The app runs offline and includes no ads or tracking.

## Run the project

To install Toolbox on Android 8.0 or later, download the APK from the [GitHub releases page](https://github.com/Jon8652/Toolbox/releases).

Open this directory in Android Studio with JDK 21, Android SDK Platform 37.2 and Android SDK Build Tools 36.0.0. Set `ANDROID_HOME` to the SDK location, or let Studio write `local.properties`. Toolbox supports Android 8.0 (API 26) and later and targets API 37. The project pins Kotlin 2.5.0, Android Gradle Plugin 9.5.0 and Gradle 9.6.0. [Kotlin releases](https://kotlinlang.org/releases.html) · [Android 17 QPR2 SDK](https://developer.android.com/blog/posts/android-17-qpr-2-is-live-in-aosp)

```sh
./gradlew :app:assembleDebug testDebugUnitTest :core:processing:test :feature:text:test :feature:files:test :feature:security:test :feature:devtools:testDebugUnitTest
./gradlew :app:installDebug
./gradlew connectedDebugAndroidTest
```

On Windows, use `gradlew.bat`. Device tests require a running emulator or a USB-connected Android device. Use a full API 35 or later emulator image with the system Files picker to exercise the full suite. ATD images omit DocumentsUI. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. A first development build downloads SDK and Maven dependencies. Once cached, Gradle accepts `--offline`. The installed application works in airplane mode.

## Use Toolbox

- **Merge PDFs.** Select two or more local PDFs. Use the order controls to arrange documents. Pages within each document retain their original sequence. Choose **Save merged PDF…** and create a destination in on-device storage. Select up to 32 documents and 2,000 pages with a combined input size below 2 GiB.
- **All PDF tools.** Open this entry on the home screen, choose an operation, then select a source PDF. Comparison uses a second PDF, and imported signatures use a second image. Pages start at 1. For example, `4,1-3` selects four pages in that order. Ranges are inclusive and ascending. Each page may appear once. For multiple split files, separate groups with a semicolon, as in `4,1;2-3`. The output picker suggests the correct filename and type. File-dependent validation runs in the foreground job and reports errors in History.
- **All PDF tools → Edit PDF text.** Choose a PDF, then tap **Edit on page…**. Tap the text, type its replacement and review it on the rendered page. Zoom in to select small text or use **Choose text**. Use **Done** and **Save PDF…** to export your edits as a new file. **Find and replace** still changes every exact match on the selected pages.
- **All PDF tools → PDF to Markdown.** Choose a PDF with selectable text and use **Save as…** to write a UTF-8 `.md` file with numbered page headings. This operation is also available under Convert.
- **Compress image.** Select a JPEG or static PNG smaller than 2 GiB, set JPEG quality from 1 to 100 and choose **Save compressed JPEG…**. Toolbox applies EXIF orientation, composites transparency onto white and omits source EXIF from the newly encoded image. Large inputs may be downsampled to fit the device’s memory budget. Output size depends on the source and chosen quality.
- **All image tools.** Choose a still image. For a lasso, stroke, sample or perspective selection, work directly on the oriented preview. For a collage, contact sheet or batch, arrange the sources in output order. Drag any collage photo within its tile and use the zoom slider for a tighter crop. Save the image, report or ZIP using the system picker.
- **All text tools.** Type, paste or import text, select a mode, and choose **Run tool**. Markdown previews while you type. To import a workbook, choose an **XLSX to …** mode before opening the file. The worksheet appears as editable CSV. **Save result…** writes the selected format. The encoding tool lets you select the source encoding before import and the destination encoding before saving.
- **All video tools.** Select a tool, choose its sources and create a new destination in Files. For a merge or montage, arrange clips in playback order. Subtitle cues can be entered by hand or imported. Camera and screen recording each have a separate capture screen. Tap a History record to open its tool. Back returns to History. Opening a record leaves the original result in place. New batch and preset jobs remember which tool launched them. Older entries open the operation recorded at the time. Read report and Cancel job remain separate actions.
- **Audio.** Choose an edit, set its controls and select your tracks. Save a new document or queue individual conversions and MP3 tag edits to a chosen output folder. Use **Record audio** to capture the microphone, **View waveform** to inspect signal levels and **Timestamped notes** to write a transcript while listening.
- **Files → Files used by Toolbox.** Search by filename and filter sources or outputs. A successful text-editor import appears even before export. **Open file** gives an Android viewer temporary read access to that document.
- **Security & Privacy.** Choose **App lock** to set a PIN or pattern and optionally enable enrolled biometrics. Choose **Secure notes** to protect a note with its own password. **Password generator** copies a password only when you tap **Copy password**. **Clipboard clearing** removes the current Android clipboard item.
- **Developer tools.** Choose **APK analyzer**, select a local APK, and save the text report. **Read report** opens it inside Toolbox. For **APK extractor**, search for an installed app by name or package ID, select it and choose a destination. Toolbox suggests `.apk` for a single package or `.zip` when Android installed multiple APKs.
- **Advanced Media & Creation.** Choose **Create a storyboard** for a timestamped contact sheet from one video, or **Create a slideshow** to turn ordered photos into a silent MP4. **Build a PDF portfolio** packages the original files together with a printable index. **Annotate scanned documents** can start from a PDF or from page photos.
- **Track a job.** The History screen shows progress, cancellation and errors. The foreground notification provides a cancel action while the app is in the background. Android 13 and later prompt for notification permission when the user first submits a job. Processing requires an enabled notification channel.

- **Settings.** Choose Light, Dark or Follow system. Under **Pinned tools**, add, remove or reorder home shortcuts. Merge PDFs and Compress image are pinned by default. Pins appear in a color-coded tile grid in the saved order. As you add pins, the grid uses more columns and shorter tiles, with a minimum tile height of 56 dp. Larger system text reduces the number of columns. Turn on **Remember last used tool** to put the most recently opened tool first in each category. Privacy is available in Settings.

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

The job database is at Room schema version 3. The 1 → 2 migration added job settings. The 2 → 3 migration adds successful editor imports, recording only the document URI and the time of its most recent import. Both migrations preserve existing data. Secure notes have a separate private Room database. Jobs record source and destination URIs plus the settings required for processing. Passwords, filled form values, signature paths, image captions, drawn points, EXIF assignments and text editor requests pass to the foreground job in process memory. They are excluded from Room and service intents. An interrupted job needs a new submission. Android can restore image editor controls through activity saved state. Text editor drafts are scoped to the running application. Convert also exposes named presets and a remembered output folder. A folder selected through the system tree picker supplies the grant for newly created children. The maintenance worker retains the selected folder and grants needed by active jobs. A new engine can implement a core processing interface, supply its own settings and input validation, and add a Hilt binding, job dispatch, screen and tests before its catalog entry becomes available.

### Files, cancellation and recovery

The system picker requests files stored on the device through `ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT` and `EXTRA_LOCAL_ONLY`. Toolbox checks Android’s URI grant for the selected file, including files from manufacturer and third-party local providers. It retains the grant when the provider permits it. A provider that offers temporary access may require the file to be selected again after that access expires. Saved output folders require a persistent folder grant. Destinations need read/write access for checking and publishing the output. [Android document grants](https://developer.android.com/reference/android/content/Intent#ACTION_OPEN_DOCUMENT) · [Local storage roots](https://developer.android.com/reference/android/provider/DocumentsContract.Root#FLAG_LOCAL_ONLY)

Output must be a new, empty, seekable document. The processor finishes in private storage before copying the result to that document. Cancellation is cooperative at copy-buffer, PDF document/save and image processing stage boundaries. A native bitmap decode or encode can finish its current call before cancellation takes effect. Ordinary publication errors and cancellation trigger an attempt to truncate the newly created output back to zero. The input files remain read-only.

A process kill or device shutdown during the final SAF copy can leave a partial destination. Android document providers do not offer a general atomic commit. On the next process start, unfinished records from the previous process become failed and their scratch directories are removed. Recovery leaves the destination available for inspection. Choose a new destination for a retry. A daily, deferrable WorkManager task clears stale scratch data and releases inactive, unbookmarked URI grants older than seven days.

### Permissions and privacy

Toolbox uses local SAF grants for files and disables app backup. The app lock uses Android’s biometric permission and the legacy fingerprint permission on API 28 or earlier. The manifest omits internet, broad storage and camera permissions. **Record audio** requests microphone access when you choose an output and tap **Start audio recording**. It runs a `microphone` foreground service with **Stop and save** and **Discard** controls. You can revoke microphone access in Android settings. Screen recording requests Android’s capture consent for each session and uses a `mediaProjection` foreground service for silent video. A system camera app handles camera capture with a temporary grant for one private file and manages its own permissions. File exports use a `dataSync` foreground service. Long-running jobs require visible notifications. WorkManager contributes WAKE_LOCK and RECEIVE_BOOT_COMPLETED for scheduled maintenance. AndroidX declares an app-scoped signature permission for private receivers. Clearing app storage removes local history and grants. Saved files belong to the selected document provider.

## PDF support matrix

All operations run locally. PDF jobs accept less than 2 GiB of combined input and up to 2,000 pages per PDF, subject to the narrower limits below. Most tools take unencrypted sources. The properties report accepts an optional password and password removal requires owner access. Saving an edit creates a separate document. The tests reopen generated files to verify page content, geometry, text or rendered pixels.

| Operation | Output | Available behavior and limits |
| --- | --- | --- |
| Merge | PDF | Combine 2–32 documents in the selected order. The byte and page limits apply across all inputs. |
| Extract pages | PDF | Copy selected pages in the order entered. Page content retains its original vector, text and image representation. |
| Reorder pages | PDF | Supply a complete permutation. Every source page must appear exactly once. |
| Delete pages | PDF | Remove the selection and keep the remaining pages in source order. At least one page must remain. |
| Rotate pages | PDF | Add clockwise quarter turns to the selected pages’ existing rotation. An empty selection applies to all pages. |
| Crop pages | PDF | Inset the existing crop box by left, bottom, right and top margins, in PDF points on the unrotated page. The result must have positive width and height. The underlying content remains in the document. |
| Insert blank page | PDF | Insert before a one-based page, or append using position 0. The new page matches its reference page’s boxes, rotation and user-unit scale. |
| Split by page count | ZIP of PDFs | Write sequential groups of N pages. N = 1 produces one PDF per page. The final group can be shorter. |
| Split by ranges | ZIP of PDFs | Each semicolon-separated group becomes one numbered PDF. Groups may omit pages and reorder them. Duplicate page references are rejected. |
| Export pages as PNG | ZIP of PNGs | Render selected pages, or all pages, at 72 or 144 dpi on a white background. Filenames retain the source page number. Rendering uses one bitmap at a time, up to 8 megapixels and 8,192 pixels per side, with a smaller cap on low-memory devices. |
| Extract PDF text | UTF-8 text | Read the existing text layer in page order. Scan-only files report an error. The text budget is 32 MiB and 200,000 glyphs per page. |
| Edit PDF text | PDF | Tap visible text on the page to edit just that occurrence. The live preview renders the actual PDF text changes. Zoom and pan, or select a text run from the list. Edit up to 256 runs across the document with up to 512 characters per replacement. The Changes list can restore deleted text. Find and replace also supports case-sensitive matching on chosen pages. Each edit must fit a supported page text run, and its original font must encode the replacement. Positions and font sizes stay fixed. Longer replacements can overlap nearby content. Scans, form appearances and matches spanning separate text runs are outside the editor’s scope. Saves a new copy of an unencrypted, unsigned PDF. |
| Inspect PDF properties | UTF-8 report | Export file size, PDF version, metadata, geometry, encryption and permission details. When extraction is permitted, the report lists field names and types from bounded AcroForm trees (up to 2,000 entries, depth 32). Current form values are excluded. Metadata values are capped at 4,096 characters. |
| Split by file size | ZIP of PDFs | Enter a hard maximum of 1–2,097,151 KiB per serialized PDF. Contiguous ranges are bisected until they fit. If a single page exceeds the target, the job fails. The plain-page split restrictions apply. |
| Split at bookmarks | ZIP of PDFs | Distinct top-level bookmarks with direct local page destinations start chapters in page order. Opening pages before the first destination form their own part. Nested bookmarks are ignored. Named and external destinations, forms, annotations, layers, tags and other catalog-level navigation are unsupported. |
| Edit PDF metadata | PDF | Update or clear Title, Author, Subject and Keywords in the document information dictionary. Enter one `Field=value` assignment per line. Omitted fields and separate XMP metadata are preserved. |
| Edit bookmarks | PDF | Replace the outline with flat, titled local page destinations, one `page \| title` per line in display order. An empty input removes the outline. Up to 2,000 entries and 16,384 characters. |
| Extract embedded images | ZIP of PNGs | Decode distinct page and nested form image XObjects with PDFBox. Limits are 512 images, 4 MP per image or mask and 48 MP per export. Inline and pattern images are outside the resource traversal. Stencils, JPEG 2000 and JBIG2 are unsupported. |
| Repair PDF structure | PDF | PDFBox opens the source in lenient mode and fully rewrites the cross-reference table and trailer. Requires a readable, consistent page tree. Missing page data cannot be reconstructed. |
| Compress PDF | PDF | Losslessly Flate-compress previously unfiltered page content streams when doing so saves space. Images and already-filtered streams retain their encoding. The original bytes are copied when a rewrite would not reduce the file size. |
| Add a signature | PDF | Place a multi-stroke drawing or fit a PNG/JPEG inside a rectangle. A pen lift starts a new stroke. Up to 2,048 points, or a 16 MiB signature image up to 4 MP and 8,192 pixels per side, subject to the device memory budget. This tool creates a visual mark. |
| Annotate PDF | PDF | Add editable Highlight, Underline, StrikeOut, Text (sticky comment), Square, Circle or FreeText annotations with embedded normal appearances. Choose a rectangle in the visible page orientation. Comments support up to 2,048 characters. Visible text boxes fit a single line of up to 256 characters in bundled Liberation Sans. |
| Add a watermark | PDF | Center a line of text in the selected rectangle at 35% opacity. The watermark is appended to the page content. |
| Headers, footers and page numbers | PDF | Center a line at the top or bottom of the visible page. The placeholders `{page}` and `{pages}` expand to the original page number and total page count. Headers, footers and watermarks support the bundled font’s repertoire. |
| Fill a PDF form | PDF | Update up to 128 named AcroForm text fields or checkboxes from `field=value` lines. Checkboxes accept on/off, true/false and yes/no. Read-only fields, XFA and other field types are unsupported. |
| Flatten forms and annotations | PDF | Paint current, visible widget and supported annotation appearances into page content, then remove form fields and annotations. Supports widgets, highlight/underline/strike/squiggly, square/circle, free text, ink, stamps, lines and polygons/polylines with embedded normal appearances. Rejects pop-up notes, links/actions, hidden or visibility-dependent annotations, tagged documents, XFA, missing appearances and unplaced widgets. |
| Redact page regions | PDF | Render every page on a white background at 144 dpi, burn an opaque rectangle into pixels on selected pages, and export only the final RGB pixels in a fresh PDF. All source metadata, attachments, form data and selectable text are discarded. Visible information outside the chosen region remains. |
| Compare two PDFs | PDF | Compare pages by index at 72 dpi, aligned at the top left. Unchanged pixels appear in grayscale. Magenta marks pixels that differ by more than 8/255 in any RGB channel, added or removed page areas and unpaired pages. |
| Password-protect PDF | PDF | Encrypt an unsigned document using AES-256. Use 8–127 printable ASCII characters. The chosen password grants opening and owner access. |
| Remove PDF password | PDF | Export an unencrypted copy of an unsigned, password-encrypted PDF. The standard security handler must authenticate the supplied owner password. |

An empty selection targets every page for signatures, annotations, watermarks and headers/footers. Redaction requires an explicit page selection or the All pages control and a confirmation. Rectangle coordinates are normalized to the visible, rotated crop box. Comparison and redaction accept up to 300 pages, 8,192 pixels per side, 4 MP per page (lower on smaller heaps), and 120 MP total output. The app writes image rows to local disk-backed PDF streams and checks for cancellation between rows. Markup and redaction require unencrypted, unsigned input. Comparison accepts unencrypted signed inputs and reads both sources.

**Document structure.** Extract, reorder, delete, insert and splitting by count, ranges or size support independent pages. They reject documents with page annotations or links, forms, outlines, named destinations or other name trees, structural tags, page labels, article threads, open actions, permissions dictionaries or portfolios. These structures can reference pages by identity or by position. Split parts carry page content and resources. Splitting also rejects optional-content layers and output intents, which can affect visibility and color. Document metadata and archival conformance are outside the split operation’s preservation guarantees. Rotation and cropping keep the original page tree and reject digitally signed documents. Read-only exports can inspect annotated PDFs. Archive exports cap the combined uncompressed entry data below 4 GiB.

The engines check page-tree counts, parent links and repeated nodes before processing. Inconsistent trees or trees exceeding 128 levels below the root or 32,000 nodes produce a job error. The original document remains available.

**Redaction and signatures.** Redaction applies the selected rectangle at the same relative location on each chosen page. Review the selected pages and rectangle before exporting. The resulting PDF contains only the composited raster pages. The original file stays in its original location. The signature tool adds a handwritten or imported visual signature. Certificate signing and verification are outside this release.

## Image support matrix

The Image catalog has 23 workflows. Source files stay in their original location. Pixel edits use display-oriented sRGB data and create fresh output. Combined inputs must total less than 2 GiB. Bitmap allocations are limited by device memory. Resize and the standalone JPEG compressor can sample large inputs during decoding. Other pixel operations require the full-resolution source to fit. The four report tools export UTF-8 text.

Resize starts at the selected photo’s displayed width and height, including orientation. Batch resize, collages and contact sheets take their suggested dimensions from the first photo in the current order. Suggestions fit the tool’s size limits and available bitmap budget. Changing that first photo updates each untouched field. Resize and batch resize start with **Lock aspect ratio** enabled when the source dimensions are available. Edit either side to calculate the other from the first photo’s displayed proportions. Replacing or reordering the first photo retains the last side you entered and updates its partner. Switch the lock off to set independent dimensions. If the provider cannot supply dimensions, the fields remain editable. The header reader can seek past pixel data on regular files. For a provider that only streams the file, orientation lookups use up to 512 KiB of header data.

| Operation | Output | Behavior and limits |
| --- | --- | --- |
| Compress an image | JPEG | Accepts JPEG or static PNG. Quality 1–100. Transparent pixels are composited onto white. |
| Resize image | PNG | Bilinear resampling to the specified width and height, including enlargement. Up to 8,192 pixels per side and 8 MP. Lock aspect ratio links both fields to the source proportions, rounded to the nearest pixel. Turn it off to stretch the image. |
| Rotate image | PNG | Rotate clockwise by 90°, 180° or 270°. |
| Flip image | PNG | Mirror horizontally or vertically. |
| Crop image | PNG | Retain the chosen rectangle. Fractional edges round outward. |
| Convert image format | Selected still format | Seven choices are detailed below. JPEG, WebP and HEIC expose quality 1–100. |
| Adjust image | PNG | Brightness, contrast, saturation, exposure (±2 EV), sharpen (amount 0–2), and blur (radius 1–32 pixels). Blur and sharpen weight color by alpha. |
| Lasso mask | PNG with alpha | Outline a simple polygon with 3–512 points. Keep or remove its interior with an antialiased edge. |
| Chroma key | PNG with alpha | Choose a key color and tolerance from 0 to 1. Pixels within the tolerance in each RGB channel become transparent. |
| Draw on image | PNG | Draw round-ended, colored strokes, 1–128 pixels wide. Up to 2,048 points. Pen lifts separate strokes. |
| Add text to image | PNG | Fit one line of up to 256 printable characters into a selected rectangle. |
| Watermark image | PNG | Position a single line of text in a rectangle and set its color and opacity. |
| Correct perspective | PNG | Mark the four corners clockwise from the top left. The longer edge in each opposing pair determines the rectified dimensions. |
| Scan a document | PNG | Manually mark four corners. Rectify the perspective and export a grayscale image on white. |
| Pick a color | UTF-8 report | Tap the oriented image to report zero-based pixel coordinates, sRGB channels, alpha and `#RRGGBBAA`. |
| Image histogram | UTF-8 TSV | Count red, green, blue and alpha at each of 256 levels, including transparent pixels. |
| Image information | UTF-8 report | Detected format, displayed dimensions, pixel count, source file size, decoded color space and alpha-channel availability. |
| View EXIF | UTF-8 report | Export selected descriptive, camera, date, exposure, orientation and GPS tags. Values are limited to 1,024 characters. |
| Edit EXIF | Source JPEG, PNG or WebP | Preserve image data while setting or clearing Artist, Copyright, ImageDescription, Make, Model and DateTimeOriginal. Use one assignment per line, printable ASCII, up to 1,024 characters per field. Dates use `YYYY:MM:DD HH:MM:SS`. WebP editing is limited to one sixth of available Java heap after reserving 8 MiB. |
| Strip EXIF | PNG | Export oriented pixels to a fresh PNG, omitting source metadata, GPS tags and thumbnails. |
| Make a collage | PNG | Arrange 2–16 images in order. Drag each photo in its own tile, select a photo to zoom from 1× to 4×, or reset its framing. The preview and PNG use the same crop. Framing follows the photo when reordered. Choose 1–8 columns, tile dimensions (32–1,024 px) and a background color. |
| Make a contact sheet | PNG | Fit 2–16 images inside tiles with numbered footers. Uses the same grid controls. Both grid tools limit output to 8 MP or the device budget, whichever is lower. |
| Batch process images | ZIP | Resize, rotate, convert or watermark 1–16 ordered images with common settings. Batch resize can lock the common output dimensions to the first photo’s aspect ratio. ZIP entries have numbered names. Combined exported image data is limited to less than 4 GiB. |

### Still image formats

| Format | Support | Codec, transparency and restrictions |
| --- | --- | --- |
| JPEG, PNG, WebP | Read and write | Android bitmap codecs. PNG and WebP preserve alpha. JPEG uses a white matte. APNG, animated WebP and multi-picture JPEG are unsupported. |
| GIF | Read and write | One frame. GIF89a output uses a fixed 255-color palette and binary transparency. Alpha below 128 becomes transparent. |
| BMP | Read and write | Uncompressed Windows 24-bit or 32-bit BI_RGB input with a supported DIB header. Writes 24-bit, bottom-up BGR with padded rows and a white matte. |
| TIFF | Read and write | Single-page classic TIFF in either byte order. Supports uncompressed 8-bit grayscale, RGB and straight-alpha RGBA in chunky strips. Output is little-endian RGBA. Tiled, planar, compressed and multipage TIFF are unsupported. |
| HEIC | Device-dependent read and write | Decode a single HEIC/HEIX still on Android 9+ with a compatible decoder. Encode on Android 10+ using a device HEVC encoder and a white matte. Unsupported dimensions or unavailable codecs produce an error. Collections, sequences and AVIF are unsupported. |

## Text & Data support matrix

Text editors accept up to 131,072 UTF-16 units per input, with narrower parser limits for specific tools. Text file imports accept up to 512 KiB. UTF-8 is the default and an initial UTF-8 BOM is removed. The result preview shows up to 4,096 units. Copy uses the displayed result's full text, up to 524,288 units. Save writes the full result in its selected file format. Drafts and results survive rotation in process memory. Only an explicit copy writes to the clipboard.

| Operation | Available behavior |
| --- | --- |
| Count text | Count Unicode words, code points (including line endings), lines and blank-line-separated paragraphs. |
| Compare text | Line-by-line additions, deletions and unchanged lines, including a changed final newline. The comparison is bounded to two million line pairs including boundary cells. |
| Convert case | Locale-independent Unicode uppercase, lowercase and title case. |
| Find and replace | Replace all non-overlapping occurrences of a literal search string. |
| Sort lines | Ascending or descending, using case-sensitive UTF-16 ordering. |
| Remove duplicate lines | Keep the first occurrence of each exact line and preserve its order. |
| Trim whitespace | Trim both ends of each line, preserving line boundaries. |
| Line numbers | Add one-based numeric prefixes or remove decimal prefixes followed by a period or closing parenthesis and whitespace. |
| Wrap or unwrap lines | Hard-wrap at 1–1,024 code points or join lines within a paragraph. |
| Join or split lines | Join lines with a custom separator or split text on a literal separator. |
| Word frequency | Count case-insensitive words, sorted by decreasing count then by word. Word boundaries recognize letters, numbers, combining marks and internal apostrophes. |
| Base64 text | Encode UTF-8 to standard Base64 or decode Base64 containing valid UTF-8. |
| URL encoding | Percent-encode or decode a UTF-8 URL component. A literal plus sign remains a plus on decoding. |
| Convert line endings | Convert mixed LF, CRLF and CR to the selected ending and preserve a final terminator. |
| Convert table delimiter | CSV ↔ TSV and comma ↔ semicolon. Supports quoted separators, doubled quotes, embedded newlines and empty cells. Writes CRLF record separators. Rejects malformed quoting and tables over 16,384 cells. |
| Regex find and replace | RE2 patterns up to 512 characters. Find lists up to 4,096 matches with zero-based, end-exclusive UTF-16 offsets. Replace supports `$0`, numbered groups and `$$` for a literal dollar. Pattern backreferences and lookaround are unsupported. |
| Format or validate JSON | Strict JSON, one top-level value. Rejects duplicate keys. Formatting uses two-space indentation. Nesting is limited to 64 levels and 16,384 values. |
| Format or validate XML | Namespace-aware well-formedness check. Formatting preserves character data in mixed content and honors `xml:space`. DTDs and external entities are unsupported. Up to 64 element levels and 16,384 elements. |
| Format or validate YAML | One YAML document with scalar values, sequences and string-keyed mappings. Outputs block-style collections. Duplicate keys, custom tags, anchors and aliases are unsupported. Up to 64 collection levels and 16,384 nodes. |
| Markdown editor | Native live CommonMark preview of the first 4,096 input units. Export HTML or plain text from the full draft. Raw HTML is escaped in HTML export. Images use their alt text. Preview links are inert. |
| Convert HTML | Local HTML to Markdown or plain text. Supports headings, paragraphs, lists, quotes, links, inline and block code, and table-row text. Drops scripts, styles, frames and forms. External resources are never fetched. |
| Convert text encoding | Import and export UTF-8, UTF-16LE, UTF-16BE, Windows-1252, ISO-8859-1 or US-ASCII. Rejects malformed input, conflicting Unicode byte-order marks and unrepresentable characters. UTF-16 export includes a BOM. UTF-8 export omits it. |
| Convert a table | All 12 directed conversions between CSV, TSV, JSON and XLSX. JSON input accepts an array of rows or objects. Object keys supply column headers. JSON export uses arrays of strings. XLSX exports create a workbook with one worksheet of literal text cells. |
| Extract a table | Extract quoted CSV or TSV records, or split nonblank lines on whitespace or pipes. Exports CSV. |
| Clean up a table | Edit a cell by selecting it in the preview or entering its one-based address. Trim cells, remove empty or duplicate rows, and delete a row or column. Choose **Use result for next edit** to chain changes. |

Tables support up to 4,096 rows, 256 columns and 16,384 cells. The cleanup preview shows six rows and eight columns. Workbook import accepts a single values-only XLSX worksheet up to 6 MiB compressed, with at most 128 package parts and 6 MiB expanded data. Shared strings, inline strings, sparse cells, booleans and stored numeric/date values are supported. Formulas, multi-sheet workbooks, formatting and macros are outside this conversion scope. Workbook creation stores strings beginning with `=` as literal text.

## Video support matrix

FFmpeg workflows support 64-bit ARM and x86. Video jobs stream local files within the capacity of device storage and the destination provider. Compression selects a supported H.264, HEVC or MPEG-4 Part 2 picture track and an optional primary AAC soundtrack in MP4 or Matroska. Among multiple supported picture tracks, it prefers the first moving picture over a single-sample cover. Other angles are omitted. Up to 64 streams are supported. Extra audio, subtitle and data tracks are omitted. Transcoded movies use MPEG-4 Part 2 video and AAC when audio is present. Compression accepts up to 4,096 pixels per side and 4,096 × 2,160 pixels total and fits oversized frames inside 1,920 × 1,080 or its portrait equivalent. Other transcoding operations support 2,048 pixels per side and 2.1 million pixels per picture. Edits support up to 30 minutes. Codec availability in the binary is documented separately. [FFmpeg capability inventory](feature/video/FFMPEG-CAPABILITIES.md)

| Operation | Output | Behavior and limits |
| --- | --- | --- |
| Mute video | MP4 | Copy H.264, HEVC or MPEG-4 Part 2 picture samples, decode and presentation timing, edit list and display rotation. The output duration follows the retained picture. The container’s declared media duration and the individual decode durations are preserved separately. Supports leading empty edits, VFR, B-frames and finite unit-rate edits in classic MP4. |
| Extract video audio | M4A | Copy the primary AAC soundtrack to an audio-only MP4 container. An input without AAC produces a job error. |
| Trim video | MP4 | Re-encode the interval specified by start and end milliseconds. Frame positions follow the output frame grid. |
| Split video | ZIP of MP4s | Set a segment duration. Up to 128 numbered clips, with a shorter final clip when needed. |
| Merge videos | MP4 | Join 2–8 ordered clips. Fit and pad to the first clip’s display size and frame rate. Fill silent sections when the joined movie has audio. |
| Crop video | MP4 | Set a rectangle in displayed coordinates, with even width and height. |
| Rotate or flip video | MP4 | Rotate 90° clockwise or counterclockwise, rotate 180°, or flip horizontally or vertically. |
| Compress video | MP4 | Starts at 60% of the estimated source picture bitrate, scaled down further if fewer pixels will be encoded. The target is editable. Actual size depends on the content, duration and soundtrack. |
| Convert video format | MP4 or MKV | Re-encode a supported input to the selected container. |
| Change video resolution | MP4 | Lock aspect ratio starts enabled for readable source dimensions. Editing either side updates the other using the displayed orientation, rounded to the nearest even pixel. Unlock to enter independent even dimensions. |
| Change video bitrate | MP4 | Starts at the estimated source picture bitrate, clamped to 64–20,000 kb/s. Short clips may differ substantially from the requested average. |
| Change frame rate | MP4 | Drop or repeat frames for a constant output rate of 1–60 fps. |
| Make a GIF | GIF | Choose width and 1–30 fps. Looped, silent output up to 30 seconds and 900 frames. |
| Record camera video | MP4 | Android’s video camera app records to a temporary private file. Requires a compatible installed handler and a finalized supported MP4, within five minutes and below 4 GiB. |
| Record the screen | MP4 | Android capture consent, silent H.264, up to 720p at a target 30 fps. Stop and save or discard from the foreground notification. Limit of five minutes or just under 4 GiB. |
| Add or replace audio | MP4 | Add AAC to a silent video, replace an existing soundtrack, or mix both. Accepts M4A or ADTS AAC. |
| Change playback speed | MP4 | Change picture and soundtrack together from 0.25× to 4×. |
| Extract video frames | ZIP of PNGs | Select width and sampling rate, up to 240 numbered frames. |
| Watermark video | MP4 | Composite one local PNG (up to 16 MiB) at a chosen x/y offset inside the displayed picture. |
| Burn in subtitles | MP4 | Rasterize UTF-8 SRT or WebVTT using Android fonts. Burn up to 24 nonoverlapping cues within the movie, up to three lines per cue and eight million caption pixels total. |
| Create or edit subtitles | SRT or WebVTT | Enter cue times and text or import UTF-8. Edit the source and convert either way. Supports 512 chronological plain-text cues and 32,768 input characters. Styling, positioning and automatic transcription are outside this workflow. |
| View video metadata | UTF-8 report | Read classic MP4 duration, dimensions, rotation, bitrate, audio presence and supported text tags. Movie headers are limited to 8 MiB. |
| Edit video metadata | MP4 | Set or clear title, artist, album and comment in a new classic MP4. Preserve sample bytes and timing. Supports standard iTunes-style metadata and movie headers up to 8 MiB. |
| Batch convert videos | ZIP | Convert 1–8 videos to numbered MP4 or MKV files. Each clip supplies its own dimensions and target picture bitrate. |
| Create a montage | MP4 | Join the opening excerpt of each of 2–8 ordered clips using the selected excerpt length. |
| Create a storyboard | PNG | Android decodes the frames nearest to 2–12 evenly spaced interval midpoints. Frames follow the source display aspect ratio, with a 320 px long edge and space below each frame for its timestamp. Choose 1–4 columns. |
| Create a slideshow | MP4 | Arrange 2–16 photos with a common hold of 1–10 seconds. Exports silent MPEG-4 Part 2 at 12 fps. Pictures retain their proportions inside the chosen even dimensions, 32–1,920 px per side and up to 2.1 MP. |

Mute retains one selected picture track with AVC, HEVC or MPEG-4 Part 2 sample descriptions, up to 500,000 picture samples and up to 1,024 finite unit-rate edits. When descriptions change between chunks, Toolbox copies the selected video chunks and retains their description assignments. Its movie table limit is the smaller of 8 MiB and one twenty-fourth of the process heap. Fragmented MP4, compact sample sizes, composition-shift boxes and track references are unsupported for mute. Track exports discard global metadata and chapters. Transcoding also discards source metadata. Use the metadata editor when retaining the original encoded tracks is required.

Crop and resolution fields start at the selected video’s displayed dimensions, rounded to supported even sizes. GIF and frame export start at its displayed width. Slideshows start at the first photo’s oriented dimensions and estimate a bitrate from the chosen frame size at 12 fps. Resolution keeps the last edited side when the source changes and the aspect lock is on. Unlocked fields remain independent. Edits survive activity recreation. If Android cannot read the source metadata, the editor keeps editable fallback settings.

Video edits that re-encode picture normally use the reported picture bitrate. When unavailable, Toolbox estimates it from file size and duration after subtracting known audio rates, or from pixels and frame rate. The target range is 64–20,000 kb/s. Merges and montages use the first clip’s rate.

Ordinary transcoding writes a constant integer frame rate using the reported source rate, clamped to 1–60 fps, with a 30 fps fallback. The frame-rate, GIF and frame-extraction tools use the selected rate. Video edits use the movie clock for picture and sound. Delayed audio is represented by leading silence when transcoding. Mute retains the original sample timing, including variable frame rates.

## Convert support matrix

Open **All conversion tools**, select the source files and choose **Save as…** for a single output. **Batch conversion queue** applies one conversion to as many as 16 files and creates a separate history record and output for each. Choose a writable local folder in the Android system picker. **Forget folder** clears the saved default. The maintenance worker releases inactive grants older than seven days once active jobs and bookmarks no longer need them. **Conversion presets** stores named settings in Room. Presets can be loaded and deleted, and file selections are made separately.

| Operation | Local output and supported content |
| --- | --- |
| Images to PDF | Combine 1–16 ordered still images into a PDF, one page per image, using the displayed EXIF orientation. Uses the still-image format limits above. Less than 2 GiB combined, 1,800 pixels per edge and 8 MP total sampled pixels. In a batch, each image becomes a separate PDF. |
| PDF to PNG files | Render each page with Android PdfRenderer at 72 dpi and package PNGs in a ZIP. The PDF module’s render workbench also provides page selection and 144 dpi. |
| PDF to text file | Export existing PDF text as UTF-8 using PDFBox. Image-only pages supply no recognized text. |
| PDF to HTML | Export escaped text by page. The HTML preserves page boundaries and Unicode text. |
| PDF to Markdown | Export selectable text as a UTF-8 `.md` file. Each page gets a numbered heading. The exporter preserves detected paragraphs and escapes Markdown punctuation in the source. Supports up to 256 pages, 65,536 characters per page and one million characters total. Pages without extractable text contribute a heading. A document with no extractable text produces an error. Images, table layout and typography are outside this conversion. Available from PDF and Convert. |
| HTML to PDF | Typeset supported headings, paragraphs, lists, emphasis and code onto A4 pages. External resources and scripts are never loaded. |
| Markdown to PDF | Typeset supported Markdown blocks and inline formatting. Linked images contribute alternative text. |
| DOCX to PDF | Reflow Word body paragraphs and simple tables from the document part. Advanced embedded content and original Office pagination are outside this layout engine. |
| XLSX to PDF | Print one visible values-only worksheet. Wide sheets continue in bands of eight columns. Formulas, hidden rows or columns, merged cells and drawings are unsupported. Workbook size limit is 6 MiB. |
| PPTX to PDF | Follow slide relationships and presentation order and reflow text shapes onto PDF pages. Supports 1–64 slides. Unsupported graphical or embedded content produces an error. |
| EPUB to PDF | Read a local, unencrypted, reflowable XHTML publication in spine order, up to 64 chapters. |
| PDF to EPUB | Package existing page text as ordered XHTML chapters with a navigation document in an EPUB 3 book. |
| Convert structured data | All 12 directed conversions among CSV, JSON, XML and YAML. JSON-compatible YAML and typed XML preserve nested structures and scalar types. XML also accepts a root with repeated records and simple child fields. CSV exports flat rows or records, with scalar values represented as text. |
| Markdown file to HTML | Write UTF-8 HTML using the Text module’s CommonMark conversion and safe link handling. |
| Markdown file to plain text | Write readable text from supported Markdown blocks and inline content. |
| HTML file to Markdown | Convert supported local HTML structure to Markdown with the existing safe HTML importer. |
| HTML file to plain text | Export readable text from supported HTML. |
| Convert an image file | Select JPEG, PNG, WebP, HEIC, BMP, TIFF or GIF. The still-image matrix gives device and codec limits. |
| Convert a video file | Encode MP4 or MKV using the clip’s dimensions and estimated picture bitrate, MPEG-4 Part 2 video and optional AAC. The Video matrix gives track, dimension and duration limits. |
| Convert an audio file | Convert a supported local stream to WAV, FLAC, AAC in M4A or Ogg Vorbis. See Audio below. |

Office and e-book conversion creates newly typeset pages. Complex Office layouts, fixed-layout EPUB, encrypted books and MOBI import/export are unsupported. Toolbox bundles no MOBI reader or writer. DOCX, PPTX and EPUB imports allow compressed input below 2 GiB, 256 package parts, 2 MiB per opened part and 8 MiB of total part reads. Typeset PDFs have a 256-page output limit. PDF-to-HTML, PDF-to-Markdown and PDF-to-EPUB accept input below 2 GiB, up to 256 pages, 65,536 characters per page and one million characters total. They require extractable text. HTML/Markdown and structured-data files accept up to 131,072 UTF-8-decoded characters. Structured output is capped at 524,288 characters.

Device tests reopen the document conversions and verify page text, image orientation, worksheet column bands, presentation order and book navigation. File-picker tests save a document, restore a Room preset after activity recreation and queue multiple outputs in a persisted local folder while preserving existing files. [Document tests](feature/convert/src/androidTest/java/dev/toolbox/feature/convert) · [Picker, folder and preset tests](app/src/androidTest/java/dev/toolbox/ConversionWorkflowTest.kt)

The typed XML representation uses the W3C JSON vocabulary. EPUB output includes the package manifest, navigation and ordered spine. [W3C JSON-to-XML mapping](https://www.w3.org/TR/xpath-functions-31/#json-to-xml-mapping) · [EPUB 3 specification](https://www.w3.org/TR/epub-33/)

## Audio support matrix

Audio edits accept unencrypted, single-stream mono or stereo MP3, M4A/ADTS AAC, integer PCM WAV, native FLAC and Ogg Vorbis. The standard outputs are 16-bit WAV, 16-bit FLAC, AAC-LC in M4A and Ogg Vorbis. WAV and FLAC normally use the first track’s sample rate and channel count. Ordinary M4A export uses 48 kHz and Ogg uses 48 kHz stereo. FFmpeg-based operations require arm64-v8a or x86_64. Inputs in one job, decoded PCM and output must each total less than 4 GiB. Each source and rendered track can be up to 30 minutes. [Bundled codec inventory](feature/video/FFMPEG-CAPABILITIES.md)

| Operation | Output | Behavior and limits |
| --- | --- | --- |
| Convert an audio file | Standard audio outputs | Decode locally and re-encode with the selected codec. |
| Trim audio | Standard audio outputs | Enter a start and exclusive end in milliseconds. The engine cuts decoded PCM at sample boundaries. |
| Split audio | ZIP of audio files | Choose a segment length of at least 100 ms. Write up to 128 numbered parts, including the final remainder. |
| Merge audio | Standard audio outputs | Join 2–8 tracks in user-selected order with a common sample rate and channel layout. |
| Mix tracks | Standard audio outputs | Align 2–8 tracks at time zero, give each an equal fixed gain and end with the longest track. |
| Compress audio | M4A or FLAC | Select an AAC target of 32–256 kb/s or a lossless FLAC compression level of 0–12. The Ogg encoder ignores target bitrate, so Ogg is available through ordinary export. |
| Record audio | Mono AAC in M4A | Request microphone access on first use, then record at 44.1 kHz with a 96 kb/s target and a five-minute limit. Stop and save or discard from the screen or notification. |
| Extract video audio | M4A | Copy the primary AAC soundtrack from a supported MP4 through the Video engine. |
| Fade in and out | Standard audio outputs | Enter two durations in milliseconds. Set either to zero for a one-sided fade. The fades together must fit the track. |
| Normalize audio | Standard audio outputs | Measure the decoded sample peak and target −1 dBFS before encoding. Digital silence stays silent. Lossy encoding can change the decoded peak. |
| Reduce noise | Standard audio outputs | Apply FFmpeg’s frequency-domain denoiser with a noise floor from −80 to −20 dB. |
| Equalizer | Standard audio outputs | Adjust 200 Hz, 1 kHz and 3 kHz bands independently by up to ±12 dB. |
| Change pitch | Standard audio outputs | Shift by up to one octave in semitone steps and preserve the track length. |
| Change audio speed | Standard audio outputs | Change tempo from 0.25× to 4× while preserving pitch. |
| Change sample rate and channels | Standard audio outputs | Choose mono or stereo at 8, 16, 22.05, 24, 32, 44.1, 48, 88.2 or 96 kHz. Ogg requires 48 kHz stereo. |
| Remove silence | Standard audio outputs | Select a threshold (−80 to −10 dB) and minimum quiet interval (10–10,000 ms). An all-quiet result reports an error. |
| Create a ringtone | Standard audio outputs | Export a selected interval of up to 30 seconds. Android’s sound settings handle assigning the clip. |
| Edit MP3 tags | MP3 | Edit title, artist, album, genre, track and year. An empty value clears the field. Supports untagged MPEG Layer III and ordinary ID3v2.3/v2.4 headers up to 8 MiB and 4,096 frames. The audio frames are copied. |
| Batch MP3 tags | Separate MP3 files | Apply the same assignments to up to 16 inputs. Each output has its own history record. |
| Batch audio conversion | Separate audio files | Convert up to 16 tracks to a chosen format and folder with per-file progress and cancellation. |
| Timestamped notes | UTF-8 text | Play or seek, insert timestamps and type notes. Export up to 1,024 ordered notes (32,768 characters) with millisecond timestamps inside the track. |
| View waveform | PNG and in-app preview | Plot per-channel minima and maxima over the track with a time axis. Mono exports at 1200 × 300 and stereo at 1200 × 500. |

**MP3 encoding is unsupported.** The bundled Min binary includes an MP3 decoder. Tag editing preserves existing compressed audio and runs without FFmpeg. Tag and note drafts stay in process memory and are excluded from Room, presets and saved instance state. Exported files contain the user’s chosen text. [Audio engine tests](feature/audio/src/androidTest/java/dev/toolbox/feature/audio)

Toolbox writes new tags as ID3v2.4 UTF-8. ASCII edits to v2.3 preserve untouched frames. Unicode edits upgrade v2.3 tags with supported text, cover art, comments, private data and identifiers. The tool rejects a v2.3 upgrade when an untouched frame has unsupported flags or a structure it cannot safely transfer.

## File Management support matrix

| Operation | Available behavior |
| --- | --- |
| Files used by Toolbox | List the exact local SAF documents submitted as job inputs, imported into the text editor, or published by successful jobs. Repeated uses of a provider document combine into one row, including both roles when applicable. |
| Search and filter | Search by display name and filter by source or output. File details show MIME type and size when supplied by the provider. |
| Open file | Recheck the history entry, current read grant and document before opening an Android viewer. The viewer gets temporary read access to that one document. Missing files and expired grants appear as unavailable. |

Files builds its index from Toolbox records. A tree grant lets Convert create new outputs. Only the recorded child documents appear in Files. Failed text imports, unsuccessful outputs and neighboring files are excluded. Earlier versions did not record editor-only imports, so those appear after their next successful import. Clearing app storage clears this list. [Files indexing tests](feature/files/src/test/kotlin/dev/toolbox/feature/files) · [Android access tests](app/src/androidTest/java/dev/toolbox/UsedFilesTest.kt) · [Editor import workflow](app/src/androidTest/java/dev/toolbox/AdvancedToolWorkflowTest.kt)

## Security & Privacy support matrix

| Operation or property | Available behavior and limits | Verification |
| --- | --- | --- |
| Password generator | Generate 12–128 characters (default 24) with Android's secure random source. Choose uppercase, lowercase, digits and punctuation. Every selected group appears. The result is discarded when you leave or pause the screen. Copying is explicit and marks the clip sensitive. | Character-group combinations, length bounds, fresh generation, foreground clipboard contents and screen protection. |
| App lock | Set a 6–12 digit PIN or a 4–9 point pattern. The lock gates Toolbox on cold launch, background return and screen off. Changes and removal require the current app credential. Repeated incorrect attempts trigger increasing delays, starting at 30 seconds on the fifth failure. An enrolled compatible biometric authorizes a fresh Android Keystore signature. Android 8 uses fingerprint authentication. Android 9 and later use the system biometric prompt. | Credential and pattern rules, persistent throttling, lock settings, Android lifecycle, picker return, fingerprint success, cancellation and PIN fallback. |
| Secure notes | Each note has a separate 12–128 character password. Its title (up to 120 characters) and body (up to 32,768) are encrypted together. Unlock to view, edit or delete. Leaving the editor discards unsaved changes. The list shows opaque identifiers. | Authentication failures, modified ciphertext, note-ID binding, fresh encryption, persistence, editing, relocking and deletion. |
| Clipboard clearing | Clear Android’s current primary clip on API 28 and later. On API 26–27, replace it with empty text. Copies already pasted or retained by another app or keyboard are outside this operation. | System clipboard copy, clear, repeated clear and empty-text replacement. |
| No ads or tracking | The release contains no advertising, analytics or tracking SDKs and sends no usage telemetry. Its Privacy screen describes this policy. | Release runtime dependency inspection, packaged permissions and navigation to the disclosure. |
| Local-only processing | The app has no internet or network-state permission. Files use on-device SAF providers. Note cryptography, authentication and password generation run on the device. Android app backup is disabled. | Packaged manifest, provider boundary tests and offline device workflows. |

The app lock protects entry to Toolbox. Existing foreground jobs can finish while it is locked, and exported files keep the access rules of their document provider. A lost app credential can be reset by clearing Toolbox storage, which also erases its notes and history. Each note password is independent of the app lock and has no recovery mechanism. [Android biometric authentication](https://developer.android.com/identity/sign-in/biometric-auth)

To inspect the release dependencies, run `./gradlew :app:dependencies --configuration releaseRuntimeClasspath`. To check permissions independently, run `aapt2 dump permissions app/build/outputs/apk/release/app-release-unsigned.apk` using the Android SDK Build Tools. [Installed permission checks](app/src/androidTest/java/dev/toolbox/ToolboxSmokeTest.kt)

The app-lock instrumentation suite requires a clean Toolbox test profile. For the successful biometric case, enroll an emulator fingerprint, pass `-e touchBiometric true` to `am instrument`, and use `adb emu finger touch <enrolled-id>` at the prompt after the `ToolboxLockFixture` log message. [App lock tests](app/src/androidTest/java/dev/toolbox/AppLockWorkflowTest.kt) · [Secure notes tests](app/src/androidTest/java/dev/toolbox/SecureNotesWorkflowTest.kt) · [Password and clipboard tests](app/src/androidTest/java/dev/toolbox/PasswordClipboardTest.kt)

The notes database stores an opaque ID and a versioned encrypted blob. Each save generates a fresh salt and nonce. PBKDF2-HMAC-SHA256 with 600,000 iterations derives an AES-256-GCM key. The note ID and version are authenticated. Passwords and plaintext notes stay out of Room, job history and saved activity state. The editor locks when the activity pauses and asks the keyboard to disable personalized learning. Clipboard masking depends on the Android version and the receiving app. [Note format and limits](feature/security/src/main/kotlin/dev/toolbox/feature/security/NoteCipher.kt) · [Android clipboard handling](https://developer.android.com/privacy-and-security/risks/secure-clipboard-handling)

## Developer tools support matrix

| Operation | Input and output | Available behavior and limits |
| --- | --- | --- |
| APK analyzer | A local standalone or base `.apk` → UTF-8 text report | Reports app label, package ID, version, minimum and target Android API, file size and SHA-256, requested permissions, root DEX count, native library count and ABIs. Includes SHA-256 fingerprints of current signing certificates when Android supplies them. Read the report in the tool or History. |
| APK extractor | A visible installed app → `.apk` or `.zip` | Copies a single installed APK byte for byte. For a split installation, the ZIP contains `base.apk` and one numbered `split-N.apk` per installed split, in Android’s split-name order. The original signed contents are preserved. A change to the installation during export requires a new selection. |

The extractor lists launcher apps in the current Android profile, plus Toolbox. Android supplies the installed package paths. A narrow launcher-intent query enables discovery on Android 11 and later. The tool reads the publicly accessible APKs and exports through the system file picker. App settings, accounts, databases, OBB files and uninstalled optional modules are outside an APK export. The package set represents the selected device’s installation. Files shows the completed document and never indexes the installation paths. [Android package visibility](https://developer.android.com/training/package-visibility/declaring) · [Android split APK ordering](https://developer.android.com/reference/android/content/pm/ApplicationInfo#splitSourceDirs)

Both jobs accept less than 4 GiB of combined input, a visible progress notification and cancellation. The analyzer inspects one APK per job. Its archive limits are 60,000 entries, less than 4 GiB of declared expanded content, a 4 MiB manifest and a 64 MiB resource table. It lists up to 256 permissions, 64 ABIs and 32 certificate fingerprints. Unsigned archives may yield metadata with signer information marked unavailable. A fingerprint identifies the certificate Android reported. The analyzer does not install an APK or assess its safety. [Engine and device tests](feature/devtools/src/androidTest) · [Archive and export tests](feature/devtools/src/test) · [System picker workflows](app/src/androidTest/java/dev/toolbox/ApkWorkflowTest.kt)

To repeat the device-level byte comparison on a split installation, run `AndroidApkExtractorTest.visiblePackagesAndExportMatchAndroidsInstalledBytes` with the instrumentation argument `apkFixture` set to the package ID of a launchable split app on the test device. The default test compares the installed test APK. Neither workflow needs root.

## Advanced Media & Creation support matrix

Open **Advanced Media & Creation** from Tools. Its file pickers, controls and output formats are shared with the corresponding Image, PDF, Text & Data, Video and Audio tools.

| Operation | Output | Behavior and limits |
| --- | --- | --- |
| Scan a document | PNG | Mark four corners on a photo. The scanner straightens the page and exports it in grayscale. |
| Make a collage | PNG | Arrange 2–16 photos in a grid. Drag and zoom each photo in its tile. The first photo supplies the initial tile shape. |
| Create a montage | MP4 | Join the opening excerpts of 2–8 selected videos in order. |
| Create or edit subtitles | SRT or WebVTT | Type cues or import UTF-8 subtitles. Edit start/end times and text, then save. |
| Burn in subtitles | MP4 | Paint up to 24 nonoverlapping SRT or WebVTT cues into the video frames. |
| Edit MP3 tags | MP3 | Set or clear title, artist, album, genre, track and year while preserving the compressed audio. |
| Edit video metadata | MP4 | Set or clear title, artist, album and comment in a classic MP4. Sample bytes and timing are preserved. |
| Record the screen | MP4 | Choose an app or screen through Android’s consent dialog and record silent H.264 for up to five minutes or just under 4 GiB. |
| Make a GIF | GIF | Choose width and frame rate for a looping, silent clip of up to 30 seconds and 900 frames. |
| Create a ringtone | Audio file | Choose up to 30 seconds and a supported audio format. Assign the result in Android’s sound settings. |
| Batch watermark images | ZIP | Apply the same text, position, color and opacity to 1–16 images. Entries follow the selected order. |
| Make a contact sheet | PNG | Fit 2–16 images into numbered tiles, preserving each picture’s proportions. |
| Create a storyboard | PNG | Sample 2–12 frames across a supported video and arrange them in 1–4 columns with time labels. Short clips can show the same frame more than once. |
| Create a slideshow | MP4 | Arrange 2–16 photos. The first photo supplies the initial frame size. Edit it if needed and hold each photo for 1–10 seconds. Exports at 12 fps with black padding where needed. Uses the still-image decoders listed above. |
| Build a PDF portfolio | PDF 1.7 | Embed 1–16 local files of mixed types, less than 2 GiB combined. The cover lists the attachments in order. Open the attachments panel of a compatible PDF reader to retrieve their original bytes. Duplicate names receive numeric suffixes. |
| Annotate scanned documents | PDF | Open a scanned PDF and place highlights, comments, shapes or text in the page preview. For photos, the workflow also opens the manual scanner and the ordered images-to-PDF converter. Choose the saved PDF for markup. |

The portfolio cover is readable in ordinary PDF viewers. Storyboard decoding uses Android’s video decoder. On a file with several picture tracks, Toolbox isolates the same track used for video export before sampling frames. Multi-picture Matroska storyboards require the bundled FFmpeg runtime. Slideshow and the other FFmpeg-backed exports use the bundled arm64-v8a or x86_64 libraries. [Video formats and codecs](feature/video/FFMPEG-CAPABILITIES.md)

To exercise this group on an emulator with the system Files picker, run the app instrumentation class `dev.toolbox.CreationWorkflowTest`. It opens every catalog entry and saves a storyboard, slideshow, mixed-file portfolio, watermarked image batch and annotated scan. The engine suites also inspect frame timing, cancellation, duplicate attachment names and unchanged attachment bytes. [System picker workflows](app/src/androidTest/java/dev/toolbox/CreationWorkflowTest.kt) · [Video output tests](feature/video/src/androidTest/java/dev/toolbox/feature/video/VideoEditsTest.kt) · [PDF portfolio tests](feature/convert/src/androidTest/java/dev/toolbox/feature/convert/PdfPortfolioTest.kt)

## Other formats and engines

| Input or capability | Output | Engine and status in this build |
| --- | --- | --- |
| JPEG, PNG, WebP, GIF, BMP, TIFF, HEIC | Still image | **Available within the format limits above.** Uses Android codecs, AndroidX and local bitmap/format code. |
| Still images | PDF | **Available.** Android PdfDocument creates ordered pages. Android PdfRenderer handles the reverse image export. |
| H.264, HEVC or MPEG-4 Part 2, optional AAC | MP4, MKV, M4A, GIF, PNG or ZIP by tool | **Available** within the Video matrix. Standalone sound formats are listed in the Audio matrix. |
| General-purpose archives and LAN browsing | — | Outside the scope of Files. Multi-file tool exports use the platform ZIP writer. |
| CSV, TSV, JSON tables, XLSX, XML, YAML, Markdown, HTML, character encodings | Selected local format | **Available** within the Text & Data and Convert matrices. |
| DOCX, XLSX, PPTX, EPUB | Reflowed PDF | **Available** for the supported content in the Convert matrix. MOBI and DRM-protected publications are unsupported. |

PDFBox-Android is the requested Android port. Its pinned release tracks Apache PDFBox 2.0.27. The PDFBox port has no JBIG2/JPEG 2000 decoder add-on in this build. Page rendering uses the Android platform renderer. Password recovery and certificate validation are outside the supported workflows. Complex interactive, archival and signed documents need separate compatibility testing before promising preservation of those features. Scanned PDFs can be merged with their existing pages. Toolbox does not recognize text in scans. [PDFBox-Android release](https://github.com/TomRoush/PdfBox-Android/releases/tag/v2.0.27.0)

### Native libraries and size

The 1.4.0 universal debug APK is **37.89 MiB**. The R8-optimized unsigned release is **20.48 MiB**. The installable, locally test-signed optimized APK is **21,508,210 bytes (20.51 MiB)**. These are APK file sizes. Installed size varies by device. Run `./gradlew :app:assembleRelease` to reproduce the optimized artifact in `app/build/outputs/apk/release/`. Distribution requires signing with the publisher’s release key.

FFmpegKit Min 8.1.9 bundles FFmpeg n8.1.3 for arm64-v8a and x86_64. The AAR is 16.35 MiB. Its 20 shared libraries occupy 36.51 MiB uncompressed across both ABIs. APKs compress these libraries and Android extracts the installed ABI at install time. See the measured binary inventory for the available encoders, decoders, muxers and demuxers. General-purpose archive libraries contribute zero bytes. The ZIP exports use the platform writer. AndroidX HeifWriter delegates HEIC encoding to the device. [FFmpeg capability inventory](feature/video/FFMPEG-CAPABILITIES.md) · [HeifWriter release notes](https://developer.android.com/jetpack/androidx/releases/heifwriter)

## Attribution and redistribution

Toolbox's original source code and documentation are available under the [MIT License](LICENSE). Third-party components retain their own licenses. The APK includes their notices in its assets. [Bundled licenses and notices](app/src/main/assets/licenses)

To rebuild with a modified FFmpegKit Min library, publish your compatible AAR to a local Maven repository, add that repository to `dependencyResolutionManagement.repositories` in `settings.gradle.kts`, and point the `ffmpegkit` entry in `gradle/libs.versions.toml` to its coordinates. This replaces the library in both `:core:media` and `:feature:video`. Build and sign the APK with your own key. [FFmpegKit provenance and source revisions](app/src/main/assets/licenses/FFmpegKit-SOURCE.txt)

- Kotlin, kotlinx.coroutines, AndroidX (including Compose, Room, WorkManager, ExifInterface and HeifWriter), and Dagger/Hilt use Apache License 2.0. Retain copyright and applicable notices, distribute the license and identify changes to covered source.
- PDFBox-Android includes Apache PDFBox, FontBox and third-party font and mapping resources. Its complete upstream LICENSE and NOTICE are bundled under `app/src/main/assets/licenses/`. They include the additional terms for those resources. [Port license](https://github.com/TomRoush/PdfBox-Android/blob/v2.0.27.0/LICENSE.txt) · [Port notice](https://github.com/TomRoush/PdfBox-Android/blob/v2.0.27.0/NOTICE.txt)
- The PDF engine includes Liberation Sans 2.1.5 as a fallback font. Its copyright notice and SIL Open Font License 1.1 accompany the original font in the APK. Preserve the license when redistributing it and observe the reserved-name conditions for modified fonts. [Liberation Fonts license](https://github.com/liberationfonts/liberation-fonts/blob/2.1.5/LICENSE)
- The PDF module pins its transitive Bouncy Castle provider, PKIX and utility JARs to 1.87. Their MIT terms require retaining the copyright and permission notices. The distribution includes the upstream license. [Bouncy Castle license](https://github.com/bcgit/bc-java/blob/r1rv87/LICENSE.html)
- Text parsing includes Gson 2.11.0 and SnakeYAML Engine 2.10 under Apache-2.0, commonmark-java 0.33.0 under BSD-2-Clause, jsoup 1.24.1 under MIT and RE2/J 1.9 under BSD terms. Preserve the license texts and copyright notices supplied with the APK. Worksheet ZIP/XML handling uses the platform libraries. [Bundled notices](app/src/main/assets/licenses)
- FFmpegKit Min 8.1.9 dynamically links the LGPLv3 FFmpeg build. A distributor must supply the applicable notices and licenses, provide access to the corresponding sources and build materials, and preserve recipients’ ability to relink and debug modified library versions. Toolbox ships source references and rebuild instructions, plus the libc++, cpu-features and smart-exception notices. [Binary provenance and relinking instructions](app/src/main/assets/licenses/FFmpegKit-SOURCE.txt) · [Upstream corresponding source](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
- JUnit and AndroidX Test are test dependencies. Gradle, the Kotlin compiler and the Android SDK are build tools.

## Verification

**Version 1.4.0 passed 127 JVM tests and 158 distinct Android 15 instrumentation tests.** These included 47 video, 39 image, 27 job and storage, 17 conversion, and 28 app workflows. App lint reported zero errors and 29 warnings. Video module lint reported zero errors or warnings.

The signed 1.4.0 APK ran both video exports in airplane mode on Android 15. Muting a 540 × 960 H.264/AAC MP4 preserved the payload, decode time, presentation time and duration of all 237 picture samples. Its compressed copy decoded with all 237 frames and AAC audio and measured 1,686,699 bytes from a 2,570,572-byte source. The same source also passed on 1.3.0. Separate regression cases exercised a single-sample cover before two moving picture tracks, plus declared media durations both shorter and longer than the sample timing table. [Mute timing tests](feature/video/src/androidTest/java/dev/toolbox/feature/video/Mp4MuteTimelineTest.kt) · [Video editing tests](feature/video/src/androidTest/java/dev/toolbox/feature/video/VideoEditsTest.kt)

The 1.4.0 resize tests change width and height independently, toggle the aspect lock, replace the source and reopen the saved files to check their pixel dimensions. The pin tests check the saved reading order, tile bounds, destinations and large-text layout. History tests reopen a failed video job and a successful batch watermark job, and upgrade databases created by versions 1–3 of the Room schema. [Resize image tests](app/src/androidTest/java/dev/toolbox/ImageSizeWorkflowTest.kt) · [Video resize tests](app/src/androidTest/java/dev/toolbox/VideoDefaultsWorkflowTest.kt) · [Pinned tool tests](app/src/androidTest/java/dev/toolbox/SettingsWorkflowTest.kt) · [History navigation tests](app/src/androidTest/java/dev/toolbox/CreationWorkflowTest.kt)

**Version 1.3.0 passed 124 JVM tests and 148 distinct Android 15 instrumentation tests.** The device run covered 39 image, 43 video, 26 job and storage, 17 conversion and 23 app workflow cases. Tests compared preview and export pixels after dragging, reordering and recreating a collage. Other cases checked source replacement with one manually edited dimension, rotated images and video, malformed metadata, and SAF providers that return a pipe or a file slice. App lint reported zero errors and 29 warnings. [Collage and scan workflows](app/src/androidTest/java/dev/toolbox/AdvancedToolWorkflowTest.kt) · [Image defaults](app/src/androidTest/java/dev/toolbox/ImageSizeWorkflowTest.kt) · [Video defaults](app/src/androidTest/java/dev/toolbox/VideoDefaultsWorkflowTest.kt)

In airplane mode, the locally signed optimized APK exported the same colored region visible after dragging a collage photo and kept its neighbour's pixels intact. It created a 96 × 184 slideshow from a rotated JPEG. For a measured 740 kb/s picture track, compression suggested 444 kb/s. FFmpeg decoded the entire saved 384 × 216 video.

**Version 1.2.0 passed 116 JVM tests and 236 distinct Android 15 instrumentation tests.** These included 24 app workflows, 54 PDF, 42 video, 35 image, 32 audio, 26 storage and job, 17 conversion, and six APK engine cases. App lint reported zero errors and 28 warnings. The large-file cases included processing an MP4 with a sparse extended-size box above 4 GiB, compressing a JPEG above 128 MiB, and enforcing the device-specific WebP EXIF memory budget. Settings tests exercised the theme, home shortcut order, and independent category ordering across activity recreation.

The signed APK, in airplane mode, opened a PDF from a separate private Android document provider, accepted a tap on the page text, and displayed changed glyphs before saving. Poppler independently read the replacement from the saved copy. For video, FFmpeg decoded the compressed 1920 × 1080 result from a four-track UHD HEVC source. The AVC mute timing regression passed, as did packet-by-packet checks for HEVC recordings with single and changing sample descriptions. [PDF picker workflows](app/src/androidTest/java/dev/toolbox/PickerPdfWorkflowTest.kt) · [Settings workflows](app/src/androidTest/java/dev/toolbox/SettingsWorkflowTest.kt) · [Video tests](feature/video/src/androidTest)

**Version 1.1.0 passed 113 JVM tests and 159 distinct Android instrumentation tests** across the app, PDF engine, conversion engine and foreground jobs on Android 15 (API 35). The device run covered 64 app workflows, 52 PDF cases, 17 conversion cases and 26 job and storage cases. App lint reported zero errors and 24 warnings. The 1.1.0 APK uses the same local test-signing certificate as 1.0.0.

In 1.1.0, Android instrumentation exercises the picker with a separate local `DocumentsProvider` that supplies PDF and PNG fixtures. Other regression tests cover temporary and persistent grants, page selection, deletion, unsupported edits, scan-only PDFs and cancellation. [Picker workflows](app/src/androidTest/java/dev/toolbox/PickerPdfWorkflowTest.kt) · [PDF tests](feature/pdf/src/androidTest/java/dev/toolbox/feature/pdf) · [Conversion tests](feature/convert/src/androidTest)

In airplane mode, the signed APK compressed a PNG selected from the separate provider into a 48 × 32 JPEG, independently decoded with Pillow. Using Downloads, the APK also edited a three-page PDF and exported the result to Markdown. Poppler verified the replacement and confirmed the rendered pixels outside the edited text matched the source. A CommonMark parser verified the page headings, blank page and literal punctuation. All three exports displayed foreground notifications. The original PDF was byte-for-byte intact.


**Version 1.0.0 passed 109 JVM tests and 255 distinct Android instrumentation tests** on two Android 15 (API 35, x86_64) emulators. The device run covered 61 app workflows, 24 foreground job and storage cases, 47 PDF, 34 image, 37 video, 14 conversion, 32 audio and 6 APK engine cases. Every Advanced Media & Creation entry opened its intended editor. Six system-picker tests for this group passed together, including the batch watermark export after its test was updated to reacquire the system filename field. Android lint reported zero errors and 23 warnings for the app.

The locally test-signed 1.0.0 APK upgraded a 0.10.0 installation on Android 15 and retained all four existing History entries through a cold launch. With airplane mode enabled, the optimized app created a two-file PDF portfolio through the system picker. Poppler read its cover and extracted both original files byte for byte. FFmpeg independently decoded all 48 frames of the silent 1280 × 720 slideshow and confirmed both photos lasted exactly two seconds at 12 fps. The storyboard had six chronological tiles with visible timestamps in a 960 × 416 PNG. All three exports displayed foreground notifications.

Version 0.10.0 passed **105 JVM tests and 198 distinct Android instrumentation tests**. The Android 15 run (API 35, x86_64) covered 47 PDF, 34 image, 33 video, 11 conversion, 32 audio, 23 job, 6 APK engine and 12 app cases. Tests compared an analyzer report with Android’s package metadata and the source bytes, inspected an unsigned APK, and exercised malformed input, size limits and cancellation. Extraction tests compared a standalone APK and all three files from an installed split app byte for byte. System picker tests reopened the saved report in both the analyzer and History, verified its SHA-256 and checked which documents appeared under Files. Android lint found no errors. It reported 23 warnings for the app and none for the APK tools module.

An independent 0.10.0 check used the locally test-signed optimized APK in airplane mode. Exporting Toolbox through the system picker preserved all 21,373,042 bytes. Exporting an installed split app produced a ZIP whose three members matched the original APKs. The analyzer then read the exported Toolbox APK. Its report matched the SDK tools `aapt2` and `apksigner` for package and signing details, and matched independent counts of DEX files, native libraries and ABIs. The file SHA-256 matched the original build, and the report opened in the analyzer.

Version 0.9.0 passed **98 JVM tests and 230 distinct Android instrumentation tests**. Two Android 15 (API 35, x86_64) emulators exercised 47 PDF, 34 image, 33 video, 11 conversion, 32 audio, 21 job/migration and 52 app cases. The app count includes successful targeted reruns on the final debug build. The APKs target API 37 and support API 26 and later. Android lint reported zero errors and 21 warnings.

The Files tests covered a successful import without export, rejected oversized input, an unselected sibling, expired grants, source/output filtering and both upgrades to the new Room schema. The lock tests used a real system picker and an enrolled emulated fingerprint, including cancellation, PIN fallback, rapid pattern taps, midpoint insertion and changing the credential. Android 8’s empty-clipboard replacement was exercised on API 35. The Android 8–9 fingerprint compatibility code and physical biometric sensors were outside this device run.

A test-signed copy of the 0.9 R8 APK matched the unsigned package entry for entry. The lock check put Android to sleep, woke it, authenticated with the enrolled fingerprint, force-stopped Toolbox and confirmed the cold launch required the app PIN. With airplane mode enabled on a second emulator, a note survived a cold launch, hid its title and text while locked, rejected a wrong password and reopened with its original contents. The secure screen blocked capture. An edit persisted, and a confirmed deletion survived another cold launch.

Audio tests measure sample counts, mixed channel levels, pitch and tempo, silence boundaries, the fade envelope and changes in output bitrate. They reconstruct split WAV segments, read Unicode MP3 tags through Android and compare the original compressed audio. The batch test checks native FLAC headers and advances playback on both exported files. The recording checks exercise microphone denial, approval, playback, discard and active permission revocation using the emulator’s virtual microphone. Physical microphone quality was outside this test run. [Audio engine tests](feature/audio/src/androidTest/java/dev/toolbox/feature/audio) · [Batch workflow tests](app/src/androidTest/java/dev/toolbox/ConversionWorkflowTest.kt)

An independent check used a locally test-signed copy of the optimized 0.8 APK. A stereo WAV went through Android’s picker, displayed a foreground notification and produced a 1200 × 500 PNG. A host-side image decoder verified eight channel levels. After restarting Toolbox, Files listed the source and completed output, filtered them by role and excluded an untouched WAV in the same folder.

Two independent checks exercised the 0.7 optimized APK through Android’s system file picker. Poppler reopened the DOCX-to-PDF export as four A4 pages and recovered all 90 fixture paragraphs in order. Trimming a 16 kHz stereo WAV from 125 to 875 ms produced exactly 12,000 frames. All 48,000 PCM bytes matched the selected source interval. Both exports displayed a foreground notification and completed in History.

The 0.6 optimized mute regression retained all five H.264 samples byte for byte, including their absolute DTS, PTS and stored and presented durations. The original and exported video both present for 1,000 ms. Their edit lists retain the 63 ms leading empty edit and the 937 ms media edit. The terminal stored sample lasts 1,393 ticks at 10,240 ticks per second. The optimized M4A export retained all 17 AAC packet hashes and timings.

The 0.6 optimized resize produced 320×240 MPEG-4 Part 2 video with AAC. All five frames decoded independently and the largest matching frame’s mean RGB difference was 0.80 on a 0–255 scale. All three exports went through the system file picker, displayed a foreground notification and completed in History.

To reproduce the optimized mute check, assemble the release APK, sign a local test copy and install it on a supported Android device. Transfer the supplied chart to Downloads, run **Video → Mute video**, and copy the exported MP4 to the host. With Python 3.10+ and FFmpeg on PATH, run the command below. It checks every stored and presented packet hash, timestamp and duration, plus the MP4 edit list and display matrix. [Input fixture](feature/video/src/androidTest/assets/tone-chart.mp4) · [Independent verifier](feature/video/verification/verify_mute.py)

```sh
python feature/video/verification/verify_mute.py path/to/muted.mp4
```

Video tests decode the resulting pictures and sound, check colored pixels, cue visibility, GIF delays, clip boundaries, output ordering, metadata changes and audio frequencies. Timing fixtures include an initial empty edit, variable frame rates, B-frames and a 64-bit movie clock. Capture tests exercise Android consent, the system camera, finalized video, cancellation and notification controls. [Video tests](feature/video/src/androidTest/java/dev/toolbox/feature/video) · [Recording workflows](app/src/androidTest/java/dev/toolbox/RecordingWorkflowTest.kt)

The JVM tests cover page selections, split-group boundaries, image sizing, passwords and input validation. PDF device tests reopen output files, measure split sizes, resolve bookmark destinations, inspect annotation appearances, compare decompressed page streams and check the encrypted files’ access permissions. The redaction test inspects the RGB pixels inside the embedded PDF image and checks that the new file omits source text, metadata and attachments. [PDF engine tests](feature/pdf/src/androidTest/java/dev/toolbox/feature/pdf)

Image tests reopen outputs and verify pixels, coordinates, geometry, all six adjustments, masks, chroma tolerance, overlay bounds and opacity. They verify every export format, EXIF edits and stripping, ordered grid and ZIP results, and cleanup after a failure or cancellation. On the API 35 emulator, an independent two-color HEIC fixture decoded correctly, HEIC encoding and decoding both succeeded, and the decoder rejected a multi-image collection. [Image engine tests](feature/image/src/androidTest/java/dev/toolbox/feature/image)

The JVM text tests cover the 25 Text & Data workflows and SRT/WebVTT, including Unicode boundaries, malformed input, quoted multiline fields, worksheet round-trips, line endings and size limits. Device workflows save a workbook and a subtitle file through the system picker. [Text tests](feature/text/src/test/kotlin/dev/toolbox/feature/text) · [Editor workflow tests](app/src/androidTest/java/dev/toolbox/AdvancedToolWorkflowTest.kt)

Job tests migrate a version 1 Room database, dispatch PDF, image and video settings, and check multi-file ordering, transient input, cancellation, destination protection and rollback. App tests exercise catalog routes, permissions, file pickers, foreground execution and saved results. [Job tests](core/jobs/src/androidTest/java/dev/toolbox/core/jobs) · [App tests](app/src/androidTest/java/dev/toolbox)
