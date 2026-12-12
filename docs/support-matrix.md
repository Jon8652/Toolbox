# Support matrix

[Android Share and Open with](#android-share-and-open-with)

[PDF](#pdf-support-matrix) · [Image](#image-support-matrix) · [Text & Data](#text--data-support-matrix) · [Video](#video-support-matrix) · [Convert](#convert-support-matrix) · [Audio](#audio-support-matrix)

[File Management](#file-management-support-matrix) · [Security & Privacy](#security--privacy-support-matrix) · [Developer tools](#developer-tools-support-matrix) · [Advanced Media & Creation](#advanced-media--creation-support-matrix) · [Formats and engines](#other-formats-and-engines)

## Android Share and Open with

Android’s **Share → Toolbox** accepts one file or a group of PDFs, photos, videos or audio files. A file manager’s **Open with → Toolbox** opens one file. Available actions depend on the reported formats and the processing engines available on the device.

| Shared file | Actions |
| --- | --- |
| 2–32 PDFs | **Merge PDFs** creates one PDF. The page order within each source is preserved. Up to 2,000 pages total and less than 2 GiB of combined input. |
| 2–16 photos | **Compress photos** exports one ZIP with a numbered JPEG for each photo. Quality defaults to 85 and can be set from 1–100. Each image keeps its displayed dimensions unless the decoder needs to sample it to fit memory. JPEG uses white for transparent pixels. [Still image formats](#still-image-formats) |
| 2–16 photos | **Make a collage** exports one PNG. Adjust the grid, then rotate, drag or zoom each photo within its tile. |
| 2–16 photos | **Images to PDF** creates one PDF with one photo per page. |
| 2–8 videos | **Merge videos** joins supported MP4 or MKV clips in the editor’s order and saves one MP4. Later clips fit the first clip’s display size and frame rate. The joined timeline can be up to 30 minutes. [Video formats and limits](#video-support-matrix) |
| 2–8 audio files | **Merge audio** plays the tracks one after another in the editor’s order. WAV is the default output. FLAC, M4A (AAC) and Ogg Vorbis are also available. [Audio formats and limits](#audio-support-matrix) |
| 2–8 audio files | **Mix tracks** starts all tracks together at equal gain and ends with the longest track. It offers the same output formats as **Merge audio**. |
| 2–16 videos | **Compress videos** writes a separate MP4 for each source. Use the automatic bitrate per clip or choose a common target. **Convert videos** writes one MP4 or MKV per clip. |
| 2–16 audio files | **Compress audio files** writes individual AAC/M4A or FLAC files. **Convert audio files** writes individual WAV, FLAC, AAC/M4A or Ogg Vorbis files. |
| Photo | Convert to PDF, resize, upscale or blur. JPEG and PNG also offer compression. See the [still image formats](#still-image-formats) for codec and API limits. |
| PDF | Sign, compress, merge with more PDFs or export selectable text to Markdown. |
| MP4 or MKV video | Trim, compress or create a storyboard. MP4 also offers muting. The [video limits](#video-support-matrix) apply to the tracks inside the file. |
| MP3, AAC, FLAC, PCM WAV or Ogg Vorbis audio | Trim, compress, convert or create a ringtone. See the [audio limits](#audio-support-matrix) for containers and channels. |

Toolbox starts with the order supplied by the sending app. You can reorder files in the editor before saving. Formats within one group can differ, such as a WAV and a FLAC for an audio merge. Selections spanning different groups, web links and chat text are unsupported. Each file needs its own readable Android content URI. Export starts when you choose an output.

Separate-file batches use one user-selected local folder. Each source is queued as an individual foreground job with its own output, progress, cancellation and history. A failed or cancelled job can leave an empty destination in the selected folder. Compression size depends on the source and encoder settings. [1.6.0 verification](verification.md#version-160)

The seven original multi-file share actions passed end-to-end tests on Android 15 using temporary read access from a separate app. For video merge, audio merge and audio mix, the tests checked the exported media for playback order, timing or overlapping samples. [1.5.2 verification](verification.md#version-152) · [PDF and photo checks](verification.md#version-151)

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
| Upscale image | PNG | Enlarge both dimensions by 2×, 3× or 4×. Smooth uses bilinear interpolation. Pixel art uses nearest neighbor. Supports displayed orientation and transparency. Output is limited to 64 million pixels and 32,768 px per side. Available source resolution depends on device memory. [How upscaling works](development.md#enlarge-a-photo-or-video) |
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
| Make a collage | PNG | Arrange 2–16 images in order. Drag each photo in its own tile, select a photo to rotate it left or right in 90° steps, zoom from 1× to 4×, or reset its framing. The preview and PNG use the same crop. Framing follows the photo when reordered. Choose 1–8 columns, tile dimensions (32–1,024 px) and a background color. |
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

FFmpeg workflows support 64-bit ARM and x86. Video jobs stream local files within the capacity of device storage and the destination provider. Compression selects a supported H.264, HEVC or MPEG-4 Part 2 picture track and an optional primary AAC soundtrack in MP4 or Matroska. Among multiple supported picture tracks, it prefers the first moving picture over a single-sample cover. Other angles are omitted. Up to 64 streams are supported. Extra audio, subtitle and data tracks are omitted. Transcoded movies use MPEG-4 Part 2 video and AAC when audio is present. Compression accepts up to 4,096 pixels per side and 4,096 × 2,160 pixels total and fits oversized frames inside 1,920 × 1,080 or its portrait equivalent. Other transcoding operations support 2,048 pixels per side and 2.1 million pixels per picture. Edits support up to 30 minutes. Codec availability in the binary is documented separately. [FFmpeg capability inventory](../feature/video/FFMPEG-CAPABILITIES.md)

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
| Upscale video (experimental) | MP4 | Opt in under Settings. Double the displayed width and height using Lanczos resampling, up to 2,048 pixels per side and 2.1 MP output. Uses the existing video editor’s 30-minute limit, frame-rate handling and optional AAC soundtrack. For intermediate sizes, such as 1280 × 720 to 1920 × 1080, use **Change video resolution** with the aspect ratio locked. |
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

Device tests reopen the document conversions and verify page text, image orientation, worksheet column bands, presentation order and book navigation. File-picker tests save a document, restore a Room preset after activity recreation and queue multiple outputs in a persisted local folder while preserving existing files. [Document tests](../feature/convert/src/androidTest/java/dev/toolbox/feature/convert) · [Picker, folder and preset tests](../app/src/androidTest/java/dev/toolbox/ConversionWorkflowTest.kt)

The typed XML representation uses the W3C JSON vocabulary. EPUB output includes the package manifest, navigation and ordered spine. [W3C JSON-to-XML mapping](https://www.w3.org/TR/xpath-functions-31/#json-to-xml-mapping) · [EPUB 3 specification](https://www.w3.org/TR/epub-33/)

## Audio support matrix

Audio edits accept unencrypted, single-stream mono or stereo MP3, M4A/ADTS AAC, integer PCM WAV, native FLAC and Ogg Vorbis. The standard outputs are 16-bit WAV, 16-bit FLAC, AAC-LC in M4A and Ogg Vorbis. WAV and FLAC normally use the first track’s sample rate and channel count. Ordinary M4A export uses 48 kHz and Ogg uses 48 kHz stereo. FFmpeg-based operations require arm64-v8a or x86_64. Inputs in one job, decoded PCM and output must each total less than 4 GiB. Each source and rendered track can be up to 30 minutes. [Bundled codec inventory](../feature/video/FFMPEG-CAPABILITIES.md)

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

**MP3 encoding is unsupported.** The bundled Min binary includes an MP3 decoder. Tag editing preserves existing compressed audio and runs without FFmpeg. Tag and note drafts stay in process memory and are excluded from Room, presets and saved instance state. Exported files contain the user’s chosen text. [Audio engine tests](../feature/audio/src/androidTest/java/dev/toolbox/feature/audio)

Toolbox writes new tags as ID3v2.4 UTF-8. ASCII edits to v2.3 preserve untouched frames. Unicode edits upgrade v2.3 tags with supported text, cover art, comments, private data and identifiers. The tool rejects a v2.3 upgrade when an untouched frame has unsupported flags or a structure it cannot safely transfer.

## File Management support matrix

| Operation | Available behavior |
| --- | --- |
| Files used by Toolbox | List the exact local SAF documents submitted as job inputs, imported into the text editor, or published by successful jobs. Repeated uses of a provider document combine into one row, including both roles when applicable. |
| Search and filter | Search by display name and filter by source or output. File details show MIME type and size when supplied by the provider. |
| Open file | Recheck the history entry, current read grant and document before opening an Android viewer. The viewer gets temporary read access to that one document. Missing files and expired grants appear as unavailable. |

Files builds its index from Toolbox records. A tree grant lets Convert create new outputs. Only the recorded child documents appear in Files. Failed text imports, unsuccessful outputs and neighboring files are excluded. Earlier versions did not record editor-only imports, so those appear after their next successful import. Clearing app storage clears this list. [Files indexing tests](../feature/files/src/test/kotlin/dev/toolbox/feature/files) · [Android access tests](../app/src/androidTest/java/dev/toolbox/UsedFilesTest.kt) · [Editor import workflow](../app/src/androidTest/java/dev/toolbox/AdvancedToolWorkflowTest.kt)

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

To inspect the release dependencies, run `./gradlew :app:dependencies --configuration releaseRuntimeClasspath`. To check permissions independently, run `aapt2 dump permissions app/build/outputs/apk/release/app-release-unsigned.apk` using the Android SDK Build Tools. [Installed permission checks](../app/src/androidTest/java/dev/toolbox/ToolboxSmokeTest.kt)

The app-lock instrumentation suite requires a clean Toolbox test profile. For the successful biometric case, enroll an emulator fingerprint, pass `-e touchBiometric true` to `am instrument`, and use `adb emu finger touch <enrolled-id>` at the prompt after the `ToolboxLockFixture` log message. [App lock tests](../app/src/androidTest/java/dev/toolbox/AppLockWorkflowTest.kt) · [Secure notes tests](../app/src/androidTest/java/dev/toolbox/SecureNotesWorkflowTest.kt) · [Password and clipboard tests](../app/src/androidTest/java/dev/toolbox/PasswordClipboardTest.kt)

The notes database stores an opaque ID and a versioned encrypted blob. Each save generates a fresh salt and nonce. PBKDF2-HMAC-SHA256 with 600,000 iterations derives an AES-256-GCM key. The note ID and version are authenticated. Passwords and plaintext notes stay out of Room, job history and saved activity state. The editor locks when the activity pauses and asks the keyboard to disable personalized learning. Clipboard masking depends on the Android version and the receiving app. [Note format and limits](../feature/security/src/main/kotlin/dev/toolbox/feature/security/NoteCipher.kt) · [Android clipboard handling](https://developer.android.com/privacy-and-security/risks/secure-clipboard-handling)

## Developer tools support matrix

| Operation | Input and output | Available behavior and limits |
| --- | --- | --- |
| APK analyzer | A local standalone or base `.apk` → UTF-8 text report | Reports app label, package ID, version, minimum and target Android API, file size and SHA-256, requested permissions, root DEX count, native library count and ABIs. Includes SHA-256 fingerprints of current signing certificates when Android supplies them. Read the report in the tool or History. |
| APK extractor | A visible installed app → `.apk` or `.zip` | Copies a single installed APK byte for byte. For a split installation, the ZIP contains `base.apk` and one numbered `split-N.apk` per installed split, in Android’s split-name order. The original signed contents are preserved. A change to the installation during export requires a new selection. |

The extractor lists launcher apps in the current Android profile, plus Toolbox. Android supplies the installed package paths. A narrow launcher-intent query enables discovery on Android 11 and later. The tool reads the publicly accessible APKs and exports through the system file picker. App settings, accounts, databases, OBB files and uninstalled optional modules are outside an APK export. The package set represents the selected device’s installation. Files shows the completed document and never indexes the installation paths. [Android package visibility](https://developer.android.com/training/package-visibility/declaring) · [Android split APK ordering](https://developer.android.com/reference/android/content/pm/ApplicationInfo#splitSourceDirs)

Both jobs accept less than 4 GiB of combined input, a visible progress notification and cancellation. The analyzer inspects one APK per job. Its archive limits are 60,000 entries, less than 4 GiB of declared expanded content, a 4 MiB manifest and a 64 MiB resource table. It lists up to 256 permissions, 64 ABIs and 32 certificate fingerprints. Unsigned archives may yield metadata with signer information marked unavailable. A fingerprint identifies the certificate Android reported. The analyzer does not install an APK or assess its safety. [Engine and device tests](../feature/devtools/src/androidTest) · [Archive and export tests](../feature/devtools/src/test) · [System picker workflows](../app/src/androidTest/java/dev/toolbox/ApkWorkflowTest.kt)

To repeat the device-level byte comparison on a split installation, run `AndroidApkExtractorTest.visiblePackagesAndExportMatchAndroidsInstalledBytes` with the instrumentation argument `apkFixture` set to the package ID of a launchable split app on the test device. The default test compares the installed test APK. Neither workflow needs root.

## Advanced Media & Creation support matrix

Open **Advanced Media & Creation** from Tools. Its file pickers, controls and output formats are shared with the corresponding Image, PDF, Text & Data, Video and Audio tools.

| Operation | Output | Behavior and limits |
| --- | --- | --- |
| Scan a document | PNG | Mark four corners on a photo. The scanner straightens the page and exports it in grayscale. |
| Make a collage | PNG | Arrange 2–16 photos in a grid. Rotate, drag and zoom each photo in its tile. The first photo supplies the initial tile shape. |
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

The portfolio cover is readable in ordinary PDF viewers. Storyboard decoding uses Android’s video decoder. On a file with several picture tracks, Toolbox isolates the same track used for video export before sampling frames. Multi-picture Matroska storyboards require the bundled FFmpeg runtime. Slideshow and the other FFmpeg-backed exports use the bundled arm64-v8a or x86_64 libraries. [Video formats and codecs](../feature/video/FFMPEG-CAPABILITIES.md)

To exercise this group on an emulator with the system Files picker, run the app instrumentation class `dev.toolbox.CreationWorkflowTest`. It opens every catalog entry and saves a storyboard, slideshow, mixed-file portfolio, watermarked image batch and annotated scan. The engine suites also inspect frame timing, cancellation, duplicate attachment names and unchanged attachment bytes. [System picker workflows](../app/src/androidTest/java/dev/toolbox/CreationWorkflowTest.kt) · [Video output tests](../feature/video/src/androidTest/java/dev/toolbox/feature/video/VideoEditsTest.kt) · [PDF portfolio tests](../feature/convert/src/androidTest/java/dev/toolbox/feature/convert/PdfPortfolioTest.kt)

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

The signed Toolbox 1.6.0 APK is **21,590,130 bytes (20.59 MiB)**. The universal debug APK is 37.19 MiB and the R8-optimized unsigned APK is 20.56 MiB. Installed size varies by device. Run `./gradlew :app:assembleRelease` to build the optimized artifact in `app/build/outputs/apk/release/`. Distribution requires signing with the publisher’s release key.

FFmpegKit Min 8.1.9 bundles FFmpeg n8.1.3 for arm64-v8a and x86_64. The AAR is 16.35 MiB. Its 20 shared libraries occupy 36.51 MiB uncompressed across both ABIs. APKs compress these libraries and Android extracts the installed ABI at install time. See the measured binary inventory for the available encoders, decoders, muxers and demuxers. General-purpose archive libraries contribute zero bytes. The ZIP exports use the platform writer. AndroidX HeifWriter delegates HEIC encoding to the device. [FFmpeg capability inventory](../feature/video/FFMPEG-CAPABILITIES.md) · [HeifWriter release notes](https://developer.android.com/jetpack/androidx/releases/heifwriter)
