# Using Toolbox

## Start from another app

1. Select files in Photos, Files or a messaging app and choose **Share → Toolbox**. For one file, you can also use **Open with → Toolbox** in a file manager. If you use app lock, unlock Toolbox to continue.
2. Under **What do you want to do?**, tap an action. For example, choose **Convert to PDF** for a photo, **Sign PDF** for a document or **Trim video** for a clip. The editor opens with your file selected. **Cancel** closes the sheet.
3. Adjust the settings and choose where to save the result. You can follow an export in **History** or its notification.

Share **2–32 PDFs** and choose **Merge PDFs**. For **2–16 photos**, choose **Compress photos** for a ZIP of JPEGs, **Make a collage** for a PNG grid, or **Images to PDF** for one page per photo. Use the up and down controls in the editor to change their order before saving. If the sending app’s temporary read access expires, share the files again. [Supported actions and formats](support-matrix.md#android-share-and-open-with)

Share **2–8 videos** and choose **Merge videos** to make one MP4. For **2–8 audio files**, choose **Merge audio** to play them in sequence, or **Mix tracks** to hear them together from the beginning. Both audio tools let you choose the output format before saving.

To keep the results separate, share **2–16 videos or 2–16 audio files**. Choose the compression or conversion action, adjust the settings, then choose a writable local folder and tap **Save files separately**. Each file has its own job in History and can be cancelled individually.

## PDFs

- **Merge PDFs.** Select two or more local PDFs. Use the order controls to arrange documents. Pages within each document retain their original sequence. Choose **Save merged PDF…** and create a destination in on-device storage. Select up to 32 documents and 2,000 pages with a combined input size below 2 GiB.
- **All PDF tools.** Open this entry on the home screen, choose an operation, then select a source PDF. Comparison uses a second PDF, and imported signatures use a second image. Pages start at 1. For example, `4,1-3` selects four pages in that order. Ranges are inclusive and ascending. Each page may appear once. For multiple split files, separate groups with a semicolon, as in `4,1;2-3`. The output picker suggests the correct filename and type. File-dependent validation runs in the foreground job and reports errors in History.
- **All PDF tools → Edit PDF text.** Choose a PDF, then tap **Edit on page…**. Tap the text, type its replacement and review it on the rendered page. Zoom in to select small text or use **Choose text**. Use **Done** and **Save PDF…** to export your edits as a new file. **Find and replace** still changes every exact match on the selected pages.
- **All PDF tools → PDF to Markdown.** Choose a PDF with selectable text and use **Save as…** to write a UTF-8 `.md` file with numbered page headings. This operation is also available under Convert.

## Images

- **Compress image.** Select a JPEG or static PNG smaller than 2 GiB, set JPEG quality from 1 to 100 and choose **Save compressed JPEG…**. Toolbox applies EXIF orientation, composites transparency onto white and omits source EXIF from the newly encoded image. Large inputs may be downsampled to fit the device’s memory budget. Output size depends on the source and chosen quality.
- **All image tools.** Choose a still image. For a lasso, stroke, sample or perspective selection, work directly on the oriented preview. For a collage, contact sheet or batch, arrange the sources in output order. Tap a collage photo to rotate it left or right in 90° steps, drag to reposition it and use the zoom slider for a tighter crop. Reset framing restores that tile. Save the image, report or ZIP using the system picker.

- **Upscale image.** Choose a still image, select **2×**, **3×** or **4×**, and save a PNG. Use **Smooth photo** for photos or **Pixel art** to keep pixel boundaries sharp. The tool displays the output dimensions before export.

## Text, video and audio

- **All text tools.** Type, paste or import text, select a mode, and choose **Run tool**. Markdown previews while you type. To import a workbook, choose an **XLSX to …** mode before opening the file. The worksheet appears as editable CSV. **Save result…** writes the selected format. The encoding tool lets you select the source encoding before import and the destination encoding before saving.
- **All video tools.** Select a tool, choose its sources and create a new destination in Files. For a merge or montage, arrange clips in playback order. Subtitle cues can be entered by hand or imported. Camera and screen recording each have a separate capture screen. Tap a History record to open its tool. Back returns to History. Opening a record leaves the original result in place. New batch and preset jobs remember which tool launched them. Older entries open the operation recorded at the time. Read report and Cancel job remain separate actions.
- **Upscale video (experimental).** Enable **Settings → Experimental features → Video upscaling**, then open **All video tools → Upscale video**. The editor shows the doubled dimensions for a readable source. Save an MP4 and follow or cancel the re-encode in History. For another scale, such as 720p to 1080p, use **Change video resolution** with the aspect ratio locked.
- **Audio.** Choose an edit, set its controls and select your tracks. Save a new document or queue individual conversions and MP3 tag edits to a chosen output folder. Use **Record audio** to capture the microphone, **View waveform** to inspect signal levels and **Timestamped notes** to write a transcript while listening.

## Files, privacy and APK tools

- **Files → Files used by Toolbox.** Search by filename and filter sources or outputs. A successful text-editor import appears even before export. **Open file** gives an Android viewer temporary read access to that document.
- **Security & Privacy.** Choose **App lock** to set a PIN or pattern and optionally enable enrolled biometrics. Choose **Secure notes** to protect a note with its own password. **Password generator** copies a password only when you tap **Copy password**. **Clipboard clearing** removes the current Android clipboard item.
- **Developer tools.** Choose **APK analyzer**, select a local APK, and save the text report. **Read report** opens it inside Toolbox. For **APK extractor**, search for an installed app by name or package ID, select it and choose a destination. Toolbox suggests `.apk` for a single package or `.zip` when Android installed multiple APKs.

## Advanced Media & Creation

- **Advanced Media & Creation.** Choose **Create a storyboard** for a timestamped contact sheet from one video, or **Create a slideshow** to turn ordered photos into a silent MP4. **Build a PDF portfolio** packages the original files together with a printable index. **Annotate scanned documents** can start from a PDF or from page photos.

## History and settings

- **Track a job.** The History screen shows progress, cancellation and errors. The foreground notification provides a cancel action while the app is in the background. Android 13 and later prompt for notification permission when the user first submits a job. Processing requires an enabled notification channel.
- **Settings.** Choose Light, Dark or Follow system. Under **Pinned tools**, add, remove or reorder home shortcuts. Merge PDFs and Compress image are pinned by default. Pins appear in a color-coded tile grid in the saved order. As you add pins, the grid uses more columns and shorter tiles, with a minimum tile height of 56 dp. Larger system text reduces the number of columns. Turn on **Remember last used tool** to put the most recently opened tool first in each category. Privacy is available in Settings.
