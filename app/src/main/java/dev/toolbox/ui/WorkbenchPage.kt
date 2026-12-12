package dev.toolbox.ui

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.toolbox.core.jobs.JobService
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.feature.video.videoUnavailableReason
import dev.toolbox.feature.video.description
import dev.toolbox.core.processing.validatePassword
import dev.toolbox.feature.pdf.description
import dev.toolbox.feature.image.description
import kotlin.math.roundToInt

internal fun notificationsEnabled(context: Context): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    val channel = manager.getNotificationChannel(JobService.CHANNEL_ID)
    return manager.areNotificationsEnabled() && channel?.importance != NotificationManager.IMPORTANCE_NONE
}

@Composable
internal fun WorkbenchPage(
    kind: String, model: ToolboxViewModel, state: WorkbenchState, batchWatermark: Boolean = false,
    initialImageMode: String? = null, back: () -> Unit,
) {
    val context = LocalContext.current
    val merge = kind == "pdf"
    val image = kind == "image"
    val operation = PdfOperation.fromKind(kind)
    val imageOperation = ImageOperation.fromKind(kind)
    val video = VideoOperation.fromKind(kind)
    val selected = state.selection(kind)
    val videoError = video?.takeIf { it.requiresNativeMedia }?.let { videoUnavailableReason() }
    var videoEdits by rememberSaveable(kind) { mutableStateOf<Map<String,String>>(emptyMap()) }
    var resize by rememberSaveable(kind, batchWatermark, stateSaver = ResizeDraft.Saver) { mutableStateOf(ResizeDraft()) }
    val videoDefaults = videoSourceFields(video, selected.firstOrNull()?.uri)
    val suggestedVideoFields = videoDefaults?.fields.orEmpty()
    val videoSize = resize.dimensions(suggestedVideoFields["width"] ?: "320", suggestedVideoFields["height"] ?: "240", videoDefaults?.aspect, step = 2)
    val videoValues = if (video == VideoOperation.RESOLUTION) mapOf("width" to videoSize.first, "height" to videoSize.second)
        else suggestedVideoFields + videoEdits
    val (movie, movieError) = remember(video, videoValues, videoDefaults == null) {
        try {
            if (videoDefaults == null) null to "Reading source settings…"
            else video?.let { videoOptions(it, videoValues) } to null
        }
        catch (e: IllegalArgumentException) { null to e.localizedMessage }
    }
    val maxInputs = if (merge) 32 else imageOperation?.maxInputs ?: video?.maxSources ?: 1
    val minInputs = if (merge) 2 else imageOperation?.minInputs ?: video?.minSources ?: 1
    val ordered = maxInputs > 1
    val attachment = state.selection(attachmentKey(kind)).singleOrNull()
    val editSource = if (operation == PdfOperation.EDIT_TEXT) selected.singleOrNull()?.uri else null
    var draft by rememberSaveable(kind, editSource, stateSaver = remember(operation) { PdfDraft.saver(operation) }) { mutableStateOf(PdfDraft.initial(operation)) }
    val batchCompression = imageOperation == ImageOperation.BATCH && initialImageMode == "compress"
    var pictureDraft by rememberSaveable(kind, batchWatermark, initialImageMode, stateSaver = ImageDraft.Saver) {
        val initial = if (batchWatermark) ImageDraft.initial(ImageOperation.WATERMARK).copy(mode = "watermark")
            else ImageDraft.initial(imageOperation, initialImageMode)
        mutableStateOf(initial)
    }
    val suggestedSize = suggestedImageSize(imageOperation, pictureDraft, selected)
    val imageDefaults = suggestedSize as? ImageSizeSuggestion.Ready
    val imageResize = imageOperation == ImageOperation.RESIZE || imageOperation == ImageOperation.BATCH && pictureDraft.mode == "resize"
    val imageRatio = imageDefaults?.ratio.takeIf { imageResize }
    val pendingSize = suggestedSize == ImageSizeSuggestion.Reading
    val readingDimensions = pendingSize && (resize.width == null || resize.height == null || imageResize && resize.locked)
    val imageSize = resize.dimensions(
        imageDefaults?.width?.toString() ?: pictureDraft.width.takeUnless { pendingSize }.orEmpty(),
        imageDefaults?.height?.toString() ?: pictureDraft.height.takeUnless { pendingSize }.orEmpty(),
        imageRatio,
    )
    val picture = pictureDraft.copy(width = imageSize.first, height = imageSize.second)
    fun changePicture(next: ImageDraft) {
        if (next.width != picture.width) resize = resize.editWidth(next.width)
        if (next.height != picture.height) resize = resize.editHeight(next.height)
        pictureDraft = next.copy(width = pictureDraft.width, height = pictureDraft.height)
    }
    val exifSource = selected.singleOrNull()?.uri?.takeIf { imageOperation == ImageOperation.EXIF_EDIT }
    val exifFormat by key(exifSource) {
        produceState<String?>(null) {
            if (exifSource != null) value = model.exifFormat(exifSource).orEmpty()
        }
    }
    var password by remember(kind) { mutableStateOf("") }
    var confirmation by remember(kind) { mutableStateOf("") }
    val passwordTool = operation == PdfOperation.PROTECT || operation == PdfOperation.UNLOCK || operation == PdfOperation.PROPERTIES
    val jobPassword = if (operation == PdfOperation.PROPERTIES) password.takeUnless { it.isBlank() } else if (passwordTool) password else null
    val needsAttachment = operation == PdfOperation.COMPARE || (operation == PdfOperation.SIGN && draft.mode == "image") || video?.hasAttachment == true
    val (options, pdfError) = remember(draft, operation, password, confirmation) {
        try {
            if (passwordTool) {
                operation?.validatePassword(jobPassword)
                require(operation != PdfOperation.PROTECT || password == confirmation) { "The two passwords must match." }
            }
            operation?.let(draft::options) to null
        } catch (invalid: IllegalArgumentException) {
            null to (invalid.message ?: "Check the PDF settings.")
        }
    }
    val framing = rememberSaveable(kind, saver = CollageFraming.Saver) { CollageFraming() }
    val (imageOptions, imageError) = remember(picture, imageOperation, exifSource, exifFormat, readingDimensions) {
        try {
            require(!readingDimensions) { "Reading image dimensions…" }
            if (exifSource != null) {
                require(exifFormat != null) { "Reading the source image format…" }
                require(!exifFormat.isNullOrEmpty()) { "Choose a readable JPEG, PNG or WebP for EXIF editing." }
            }
            imageOperation?.let { picture.options(it, exifFormat) } to null
        } catch (invalid: IllegalArgumentException) {
            null to (invalid.message ?: "Check the image settings.")
        }
    }
    val settingsError = pdfError ?: imageError ?: videoError ?: movieError
    var settingsPrompt by rememberSaveable { mutableStateOf(false) }
    val openContract = remember { DocumentPicker(create = false) }
    val createContract = remember(imageOptions, movie) { DocumentPicker(create = true, imageOutput = imageOptions, videoOutput = movie) }
    val open = rememberLauncherForActivityResult(openContract) { result ->
        if (result != null) {
            if (operation == PdfOperation.REDACT) draft = draft.copy(confirmed = false)
            if (imageOperation != null && !ordered && result.uris.singleOrNull() != selected.singleOrNull()?.uri) {
                pictureDraft = pictureDraft.copy(points = "")
            }
            model.select(kind, result)
        }
    }
    val second = rememberLauncherForActivityResult(openContract) { result ->
        if (result != null) model.select(attachmentKey(kind), result)
    }
    val create = rememberLauncherForActivityResult(createContract) { result ->
        if (result != null) {
            if (settingsError != null) model.report(settingsError) else {
                val outputImage = if (imageOperation == ImageOperation.COLLAGE) {
                    imageOptions?.copy(placements = selected.map { framing[it.uri] })
                } else imageOptions
                model.submit(kind, result, options, outputImage, jobPassword, movie,
                    originTool = if (batchWatermark) dev.toolbox.feature.media.MEDIA_BATCH_WATERMARK else kind)
                password = ""
                confirmation = ""
            }
        }
    }
    fun launchPicker(forOutput: Boolean) {
        try {
            if (forOutput) create.launch(kind) else open.launch(kind)
        } catch (_: ActivityNotFoundException) {
            model.report("The system file picker is unavailable. Enable the Android Files app and try again.")
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && notificationsEnabled(context)) launchPicker(true) else settingsPrompt = true
    }
    Page {
        item {
            Heading(
                when {
                    batchWatermark -> "Batch watermark images"
                    batchCompression -> "Compress photos"
                    else -> operation?.title ?: imageOperation?.title ?: video?.title ?: if (merge) "Merge PDFs" else "Compress image"
                },
                when {
                    batchWatermark -> "Choose a text watermark and its position for every selected image."
                    batchCompression -> "Save one JPEG per photo in a ZIP. Lower quality usually makes smaller files."
                    else -> operation?.description ?: imageOperation?.description ?: video?.description ?:
                        if (merge) "Combine 2–32 unencrypted PDFs into a single document." else "Convert a JPEG or PNG into a new JPEG."
                },
                back,
            )
        }
        item { SectionTitle(when {
            merge -> "Merge order · ${selected.size}"
            ordered && video != null && video != VideoOperation.SLIDESHOW -> "Video order · ${selected.size} of $maxInputs"
            ordered -> "Image order · ${selected.size} of $maxInputs"
            image || imageOperation != null -> "Source image"
            video != null -> "Source video"
            else -> "Source PDF"
        }) }
        itemsIndexed(selected, key = { _, file -> file.uri.toString() }) { index, file ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (ordered) Text((index + 1).toString(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        Text(file.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        LabeledIconButton("Remove ${file.name}", Symbol.REMOVE, !state.busy) {
                            framing.remove(file.uri)
                            model.remove(kind, file.uri)
                        }
                    }
                    if (ordered && selected.size > 1) {
                        Row(Modifier.align(Alignment.End)) {
                            LabeledIconButton("Move ${file.name} earlier", Symbol.UP, !state.busy && index > 0) {
                                model.moveInput(kind, index, -1)
                            }
                            LabeledIconButton("Move ${file.name} later", Symbol.DOWN, !state.busy && index < selected.lastIndex) {
                                model.moveInput(kind, index, 1)
                            }
                        }
                    }
                }
            }
        }
        item {
            OutlinedButton(
                onClick = { launchPicker(false) }, enabled = !state.busy && (!ordered || selected.size < maxInputs),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(when {
                    merge && selected.isEmpty() -> "Choose PDFs"
                    merge -> "Add PDFs"
                    video != null && video != VideoOperation.SLIDESHOW && ordered -> if (selected.isEmpty()) "Choose videos" else "Add videos"
                    ordered && selected.isEmpty() -> "Choose images"
                    ordered -> "Add images"
                    video != null -> if (selected.isNotEmpty()) "Replace video" else if (video in listOf(VideoOperation.MUTE, VideoOperation.EXTRACT_AUDIO, VideoOperation.METADATA_EDIT, VideoOperation.METADATA_VIEW)) "Choose MP4" else "Choose video"
                    operation != null && selected.isEmpty() -> "Choose PDF"
                    operation != null -> "Replace PDF"
                    selected.isEmpty() -> "Choose image"
                    else -> "Replace image"
                })
            }
        }
        if (image) {
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("JPEG quality", style = MaterialTheme.typography.titleMedium)
                            Text("${state.quality}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = state.quality.toFloat(), onValueChange = { model.setQuality(it.roundToInt()) },
                            valueRange = 1f..100f, steps = 98, enabled = !state.busy,
                            modifier = Modifier.semantics { contentDescription = "JPEG quality"; stateDescription = "${state.quality} of 100" },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Supporting("Smaller file")
                            Supporting("Higher quality")
                        }
                    }
                }
            }
            item { Supporting("Choose a static image smaller than 2 GiB. Transparency becomes white and metadata is removed. Large images may be downsampled. The output can be larger than the source.") }
        } else if (imageOperation != null) {
            item {
                ImageSettings(imageOperation, picture, ::changePicture, !state.busy, exifFormat, showBatchActions = !batchWatermark && !batchCompression) {
                    CheckOption("Lock aspect ratio", resize.locked && imageRatio != null, !state.busy && imageRatio != null) {
                        resize = resize.toggle(it, imageSize)
                    }
                }
            }
            if (selected.size == 1 && imageOperation in interactiveImageTools) {
                item { ImageTouchEditor(selected.first().uri, imageOperation, picture, ::changePicture, !state.busy) }
            }
            if (selected.isNotEmpty() && (imageOperation == ImageOperation.COLLAGE || imageOperation == ImageOperation.CONTACT_SHEET)) {
                item {
                    ImageGridPreview(selected, picture, numbered = imageOperation == ImageOperation.CONTACT_SHEET,
                        framing = framing, enabled = !state.busy)
                }
            }
            item {
                Supporting(when {
                    imageOperation == ImageOperation.EXIF_EDIT -> "Choose a JPEG, PNG or WebP. The output uses the source format."
                    ordered -> "Choose $minInputs–$maxInputs still images. Files are processed in the order shown."
                    else -> "Choose a still JPEG, PNG, WebP, GIF, BMP, TIFF or supported HEIC. Edits use the displayed orientation."
                })
            }
            if (imageError != null) item { Supporting(imageError, MaterialTheme.colorScheme.error) }
        } else if (video != null) {
            item {
                VideoSettings(video, videoValues, !state.busy) { key, value ->
                    when {
                        video == VideoOperation.RESOLUTION && key == "width" -> resize = resize.editWidth(value)
                        video == VideoOperation.RESOLUTION && key == "height" -> resize = resize.editHeight(value)
                        else -> videoEdits = videoEdits + (key to value)
                    }
                }
                if (video == VideoOperation.RESOLUTION) {
                    CheckOption("Lock aspect ratio", resize.locked && videoDefaults?.aspect != null, !state.busy && videoDefaults?.aspect != null) {
                        resize = resize.toggle(it, videoSize)
                    }
                }
            }
            item { Supporting(videoError ?: movieError ?: "Allow free space for private working files and the exported video.") }
        } else if (merge) {
            item { Supporting("Up to 2,000 pages and less than 2 GiB combined. Pages appear in the order shown above.") }
        } else if (passwordTool && operation != null) {
            item {
                PasswordFields(operation, password, confirmation, !state.busy,
                    { password = it }, { confirmation = it })
                if (pdfError != null) Supporting(pdfError, MaterialTheme.colorScheme.error)
            }
        } else if (operation != null && operation !in noSettingTools) {
            item { PdfSettings(operation, draft, { draft = it }, pdfError, !state.busy, selected.singleOrNull()?.uri) }
        }
        if (needsAttachment) {
            val signature = operation == PdfOperation.SIGN
            val (attachmentTitle, pickerKind) = when (video) {
                VideoOperation.WATERMARK -> "Watermark PNG" to "video_png_attachment"
                VideoOperation.AUDIO_TRACK -> "AAC soundtrack" to "video_audio_attachment"
                VideoOperation.BURN -> "Subtitle file" to "video_subtitle_attachment"
                else -> if (signature) "Signature image" to "image" else "Comparison PDF" to kind
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionTitle(attachmentTitle)
                    if (attachment != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(attachment.name, Modifier.weight(1f))
                            LabeledIconButton("Remove ${attachment.name}", Symbol.REMOVE, !state.busy) {
                                model.remove(attachmentKey(kind), attachment.uri)
                            }
                        }
                    }
                    OutlinedButton({
                        try { second.launch(pickerKind) }
                        catch (_: ActivityNotFoundException) { model.report("The system file picker is unavailable.") }
                    }, Modifier.fillMaxWidth(), enabled = !state.busy) {
                        Text(if (video != null) "Choose $attachmentTitle" else if (signature) "Choose signature image" else "Choose comparison PDF")
                    }
                }
            }
        }
        if (operation != null) {
            item {
                val restriction = when (operation) {
                    PdfOperation.ROTATE, PdfOperation.CROP -> "Page edits require an unsigned document."
                    PdfOperation.TEXT -> "Text export supports up to 32 MiB of UTF-8 text and 200,000 glyphs per page."
                    PdfOperation.RENDER -> "Images are limited to 8,192 pixels per side and available device memory."
                    PdfOperation.PROPERTIES -> "The report includes document metadata and access permissions."
                    PdfOperation.SPLIT_COUNT, PdfOperation.SPLIT_RANGES, PdfOperation.SPLIT_SIZE -> "Split supports independent pages. Forms, annotations, navigation, layers and output intents can prevent splitting."
                    PdfOperation.SPLIT_BOOKMARKS -> "Splits use top-level local destinations in page order and retain any preface."
                    PdfOperation.EXTRACT, PdfOperation.REORDER, PdfOperation.DELETE, PdfOperation.INSERT_BLANK -> "Use independent pages. Forms, annotations, signatures, tags, outlines and other document navigation can prevent this edit."
                    PdfOperation.IMAGES -> "Each PNG can contain up to 4 million pixels. The export supports 512 images and 48 million pixels in total."
                    PdfOperation.COMPARE -> "Pages are compared at 72 dpi. Changes appear in magenta against grayscale content."
                    PdfOperation.METADATA -> "These edits update Document Info. Separate XMP metadata is retained."
                    PdfOperation.UNLOCK -> "An owner password is required."
                    else -> ""
                }
                val input = when {
                    operation == PdfOperation.UNLOCK -> "Choose a password-encrypted PDF."
                    operation == PdfOperation.PROPERTIES -> "Choose a PDF up to 2,000 pages and smaller than 2 GiB."
                    needsAttachment -> "Choose local files totaling less than 2 GiB. PDFs must be unencrypted and contain up to 2,000 pages."
                    else -> "Choose an unencrypted PDF with up to 2,000 pages and smaller than 2 GiB."
                }
                Supporting("$input $restriction".trim())
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("Output file")
                Supporting("Choose a new file in on-device storage or Downloads. Processing begins when you save the destination.")
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else if (notificationsEnabled(context)) {
                            launchPicker(true)
                        } else {
                            settingsPrompt = true
                        }
                    },
                    enabled = !state.busy && settingsError == null && (!needsAttachment || attachment != null) &&
                        selected.size in minInputs..maxInputs,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(when {
                        merge -> "Save merged PDF…"
                        image -> "Save compressed JPEG…"
                        video != null -> "Save ${(movie?.outputName ?: video.fileName).substringAfterLast('.').uppercase(java.util.Locale.ROOT)}…"
                        imageOperation != null -> when (val mime = imageOptions?.outputMime() ?: imageOperation.mime) {
                            "text/plain" -> "Save report…"
                            "application/zip" -> "Save ZIP…"
                            else -> "Save ${mime.substringAfter('/').uppercase()}…"
                        }
                        operation?.mime == "application/zip" -> "Save ZIP…"
                        operation?.mime == "text/plain" -> "Save text file…"
                        else -> "Save PDF…"
                    })
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
    if (settingsPrompt) {
        AlertDialog(
            onDismissRequest = { settingsPrompt = false },
            title = { Text("Enable job notifications") },
            text = { Text("Toolbox uses a visible notification to show progress and let you cancel while processing a file. Enable notifications, then choose your output again.") },
            confirmButton = {
                TextButton(onClick = {
                    settingsPrompt = false
                    try {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    } catch (_: ActivityNotFoundException) {
                        model.report("Open Android Settings, choose Apps, then Toolbox and Notifications.")
                    }
                }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = { settingsPrompt = false }) { Text("Cancel") } },
        )
    }
}

private val noSettingTools = setOf(PdfOperation.TEXT, PdfOperation.PROPERTIES, PdfOperation.SPLIT_BOOKMARKS,
    PdfOperation.IMAGES, PdfOperation.REPAIR, PdfOperation.COMPRESS, PdfOperation.FLATTEN, PdfOperation.COMPARE)
