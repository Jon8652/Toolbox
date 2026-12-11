package dev.toolbox.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions
import dev.toolbox.feature.audio.readMp3Fields
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun AudioCompanionSettings(
    options: ConvertOptions, enabled: Boolean, change: (ConvertOptions) -> Unit, source: Uri? = null,
) {
    when (options.operation) {
        ConvertOperation.AUDIO_TAGS -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val resolver = LocalContext.current.contentResolver
            var fields by remember(source) { mutableStateOf<Map<String, String>>(emptyMap()) }
            LaunchedEffect(source) {
                if (source?.scheme == "content") {
                    fields = withContext(Dispatchers.IO) {
                        try { resolver.openInputStream(source)?.buffered()?.use(::readMp3Fields).orEmpty() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { emptyMap() }
                    }
                }
            }
            if (fields.isNotEmpty()) Text(fields.entries.joinToString("\n") { "${it.key}: ${it.value}" })
            OutlinedTextField(options.audioTags, { if (it.length <= 8192) change(options.copy(audioTags = it)) },
                label = { Text("MP3 tags") }, enabled = enabled, minLines = 3, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("title=My recording\nartist=Sam") },
                supportingText = { Text("One key=value per line. Use title, artist, album, genre, track or year. Leave a value empty to clear that field.") })
        }
        ConvertOperation.AUDIO_NOTES -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (source != null) NotePlayback(source, enabled) { ms ->
                val next = options.audioNotes.trimEnd().let { if (it.isEmpty()) "" else "$it\n" } + "$ms | "
                if (next.length <= 32_768) change(options.copy(audioNotes = next))
            }
            OutlinedTextField(options.audioNotes, { if (it.length <= 32_768) change(options.copy(audioNotes = it)) },
                label = { Text("Timestamped notes") }, enabled = enabled, minLines = 4, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("0 | Introduction\n2500 | Second speaker") },
                supportingText = { Text("Type each note after its position in milliseconds. Export saves your words and timestamps as UTF-8 text.") })
        }
        else -> Unit
    }
}

private fun playTime(ms: Int): String = String.format(Locale.ROOT, "%d:%02d.%03d", ms / 60_000, ms / 1000 % 60, ms % 1000)

@Composable
private fun NotePlayback(source: Uri, enabled: Boolean, appendTime: (Int) -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val audio = remember(context) { requireNotNull(context.getSystemService(AudioManager::class.java)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var player by remember(source) { mutableStateOf<MediaPlayer?>(null) }
    var duration by remember(source) { mutableIntStateOf(0) }
    var position by remember(source) { mutableIntStateOf(0) }
    var seeking by remember(source) { mutableStateOf(false) }
    var playing by remember(source) { mutableStateOf(false) }
    var failed by remember(source) { mutableStateOf(false) }
    val attributes = remember { AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build() }
    fun pausePlayback() {
        if (playing) {
            try { player?.pause() } catch (_: IllegalStateException) { failed = true }
            playing = false
        }
    }
    val focus = remember(source) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { if (it < 0) pausePlayback() }
            .build()
    }
    LaunchedEffect(source) {
        val media = MediaPlayer()
        try {
            require(source.scheme == "content")
            media.setAudioAttributes(attributes)
            withContext(Dispatchers.IO) {
                requireNotNull(resolver.openAssetFileDescriptor(source, "r")).use { asset ->
                    if (asset.declaredLength < 0) media.setDataSource(asset.fileDescriptor)
                    else media.setDataSource(asset.fileDescriptor, asset.startOffset, asset.declaredLength)
                }
            }
            media.setOnPreparedListener {
                duration = it.duration.coerceAtLeast(0)
                if (duration > 0) player = it else failed = true
            }
            media.setOnCompletionListener {
                playing = false
                position = duration
                audio.abandonAudioFocusRequest(focus)
            }
            media.setOnErrorListener { _, _, _ ->
                playing = false
                player = null
                failed = true
                audio.abandonAudioFocusRequest(focus)
                true
            }
            media.prepareAsync()
            awaitCancellation()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally {
            audio.abandonAudioFocusRequest(focus)
            media.setOnPreparedListener(null)
            media.setOnCompletionListener(null)
            media.setOnErrorListener(null)
            player = null
            media.release()
        }
    }
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                pausePlayback()
                audio.abandonAudioFocusRequest(focus)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(enabled, player) {
        if (!enabled && playing) {
            pausePlayback()
            audio.abandonAudioFocusRequest(focus)
        }
    }
    LaunchedEffect(playing, player) {
        while (playing) {
            if (!seeking) position = player?.currentPosition?.coerceIn(0, duration) ?: 0
            delay(150)
        }
    }
    if (failed) {
        Text("Playback is unavailable for this document. You can enter timestamps manually.")
    } else {
        val ready = enabled && player != null
        Text("${playTime(position)} / ${playTime(duration)}")
        Slider(value = position.toFloat(), valueRange = 0f..maxOf(1, duration).toFloat(), enabled = ready,
            onValueChange = { seeking = true; position = it.toInt() },
            onValueChangeFinished = { player?.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST); seeking = false })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = ready, onClick = {
                val media = player ?: return@OutlinedButton
                if (playing) {
                    pausePlayback()
                    audio.abandonAudioFocusRequest(focus)
                } else if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    try {
                        if (position >= duration) { media.seekTo(0); position = 0 }
                        media.start()
                        playing = true
                    } catch (_: IllegalStateException) {
                        failed = true
                        audio.abandonAudioFocusRequest(focus)
                    }
                }
            }) { Text(if (playing) "Pause" else "Play") }
            OutlinedButton(enabled = ready && position < duration, onClick = {
                val ms = if (playing) player?.currentPosition ?: position else position
                appendTime(ms.coerceIn(0, maxOf(duration - 1, 0)))
            }) { Text("Insert timestamp") }
        }
    }
}

@Composable
internal fun AudioWaveformPreview(uri: Uri) {
    val resolver = LocalContext.current.contentResolver
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri) {
        bitmap = withContext(Dispatchers.IO) {
            try {
                require(uri.scheme == "content")
                val bytes = requireNotNull(resolver.openInputStream(uri)).use { input ->
                    val data = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val size = input.read(buffer)
                        if (size < 0) break
                        require(data.size() + size <= 4 * 1024 * 1024)
                        data.write(buffer, 0, size)
                    }
                    data.toByteArray()
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth == 1200 && bounds.outHeight in setOf(300, 500) && bounds.outMimeType == "image/png")
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
        failed = bitmap == null
    }
    bitmap?.let {
        Image(it.asImageBitmap(), "Waveform with per-channel amplitude and elapsed time",
            modifier = Modifier.fillMaxWidth().aspectRatio(it.width.toFloat() / it.height))
    }
    if (failed) Text("Waveform preview unavailable. Check access to the saved PNG.")
}
