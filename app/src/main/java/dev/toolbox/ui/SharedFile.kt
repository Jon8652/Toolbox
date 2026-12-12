package dev.toolbox.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.IntentCompat
import dev.toolbox.core.jobs.LocalDocuments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

internal data class SharedFile(val uri: Uri, val mimeType: String, val displayName: String)

private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
private const val PERSIST = Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
private const val NO_ACCESS = "Share the file again and allow Toolbox to read it."
private const val SINGLE_FILE = "Choose one photo, PDF, video or audio file stored on your device."
private const val MULTIPLE_FILES = "Choose each file once and share PDFs, photos, videos or audio files in separate groups."
private const val MAX_SHARED_FILES = 32 // PDF merge has the largest input count of the share actions.
// The activity and editor retain these URI strings in their shared Binder saved-state budget.
private const val MAX_URI_CHARS = 16_384
private const val MAX_TOTAL_URI_CHARS = 65_536

// Keep only these fields across recreation. Sender extras must never become navigation or ViewModel arguments.
internal class IncomingShare private constructor(
    val uris: List<Uri>,
    val declaredType: String?,
    val flags: Int,
    val error: String?,
) {
    fun save() = Bundle().apply {
        putStringArrayList("uris", ArrayList(uris.map(Uri::toString)))
        putString("mime", declaredType)
        putInt("flags", flags)
        putString("error", error)
    }

    companion object {
        fun restore(state: Bundle): IncomingShare {
            val uris = state.getStringArrayList("uris") ?: listOfNotNull(state.getString("uri")) // v1.5 single file
            return IncomingShare(uris.map(Uri::parse), state.getString("mime"), state.getInt("flags"), state.getString("error"))
        }

        private fun invalid(message: String) = IncomingShare(emptyList(), null, 0, message)

        fun from(intent: Intent): IncomingShare? {
            val multiple = intent.action == Intent.ACTION_SEND_MULTIPLE
            if (!multiple && intent.action != Intent.ACTION_VIEW && intent.action != Intent.ACTION_SEND) return null
            val invalidFiles = if (multiple) MULTIPLE_FILES else SINGLE_FILE
            return try {
                val clip = intent.clipData
                val max = if (multiple) MAX_SHARED_FILES else 1
                val limitError = if (multiple) "Share up to $MAX_SHARED_FILES files at a time." else SINGLE_FILE
                if (clip != null && clip.itemCount > max) return invalid(limitError)
                val clipped = if (clip == null) emptyList() else List(clip.itemCount) {
                    clip.getItemAt(it).uri ?: return invalid(invalidFiles)
                }
                val streams = if (intent.action != Intent.ACTION_VIEW && intent.hasExtra(Intent.EXTRA_STREAM)) {
                    if (multiple) IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                        ?: return invalid(invalidFiles)
                    else listOf(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                        ?: return invalid(invalidFiles))
                } else null
                val data = intent.data
                val uris = if (intent.action == Intent.ACTION_VIEW) listOfNotNull(data)
                    else streams ?: clipped.ifEmpty { listOfNotNull(data) }
                if (uris.size > max) return invalid(limitError)
                if (uris.isEmpty() || uris.any { it.scheme != ContentResolver.SCHEME_CONTENT || it.authority.isNullOrBlank() ||
                            it.toString().length > MAX_URI_CHARS } ||
                    uris.sumOf { it.toString().length } > MAX_TOTAL_URI_CHARS) return invalid(invalidFiles)
                val unique = uris.toSet()
                if (unique.size != uris.size || (data != null && data !in unique)) return invalid(invalidFiles)
                // EXTRA_STREAM supplies the order; Android transfers grants via ClipData or data.
                // Require matching items so an extra cannot borrow one of Toolbox's existing grants.
                if (clip != null && (clipped.size != uris.size || clipped.toSet() != unique)) return invalid(invalidFiles)
                if (intent.flags and READ == 0 || (clip == null && (uris.size != 1 || data != uris.first()))) {
                    return invalid(NO_ACCESS)
                }
                IncomingShare(uris.toList(), intent.type?.take(255), intent.flags and (READ or PERSIST), null)
            } catch (_: RuntimeException) {
                invalid(invalidFiles)
            }
        }
    }
}

private val genericMime = setOf("*/*", "application/octet-stream", "binary/octet-stream")

private fun normalizeMime(raw: String?): String? = raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
    ?.takeUnless { it.isEmpty() || it in genericMime }

internal fun sharedMime(provider: String?, sender: String?, name: String?, multiple: Boolean = false): String? {
    val resolved = normalizeMime(provider)
    val declared = normalizeMime(sender)
    val byName = name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
    // A concrete provider type takes precedence, including a provider's refusal to identify this as media.
    val family = resolved?.takeIf { it.endsWith("/*") }?.substringBefore('/')
    val fallback = if (multiple) listOfNotNull(byName, declared) else listOfNotNull(declared, byName)
    val type = resolved?.takeUnless { it.endsWith("/*") } ?: fallback
        .firstOrNull { !it.endsWith("/*") && (family == null || it.substringBefore('/') == family) }
        ?: resolved ?: declared
    return when (type) {
        "application/ogg" -> "audio/ogg"
        "audio/m4a" -> "audio/mp4"
        "audio/mp3", "audio/x-mp3" -> "audio/mpeg"
        "audio/wave", "audio/vnd.wave" -> "audio/wav"
        "video/matroska", "video/mkv" -> "video/x-matroska"
        "image/jpg", "image/pjpeg" -> "image/jpeg"
        "image/x-png" -> "image/png"
        else -> type?.takeIf { it == "application/pdf" || it.substringBefore('/') in setOf("image", "audio", "video") &&
            it.substringAfter('/', "").isNotBlank() }
    }
}

private suspend fun resolveShare(context: Context, documents: LocalDocuments, request: IncomingShare): List<SharedFile> =
    withContext(Dispatchers.IO) {
        @Suppress("DEPRECATION")
        val ownProviders = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS).providers
        val ownAuthorities = ownProviders.orEmpty().flatMap { it.authority.split(';') }.toSet()
        val multiple = request.uris.size > 1
        val files = request.uris.map { uri ->
            ensureActive()
            if (uri.authority?.substringAfterLast('@') in ownAuthorities) throw SecurityException(NO_ACCESS)
            documents.requireLocal(uri)
            val providerType = try {
                context.contentResolver.getType(uri)
            } catch (_: UnsupportedOperationException) {
                null // Some stream providers only implement openFile.
            } catch (_: IllegalArgumentException) {
                null // The provider may accept the URI for openFile but not for MIME lookup.
            }
            val name = resolveDocumentName(context, uri)?.take(255)?.filterNot(Char::isISOControl)?.trim()?.takeIf(String::isNotEmpty)
            val mime = requireNotNull(sharedMime(providerType, request.declaredType, name ?: uri.lastPathSegment, multiple))
            SharedFile(uri, mime, name ?: "Shared file")
        }
        // Check the entire delivery before retaining any grants or presenting an editor.
        if (request.flags and PERSIST != 0) for (file in files) {
            ensureActive()
            documents.persist(file.uri, READ)
        }
        files
    }

// Called inside AppLockGate so neither provider queries nor filenames are exposed before unlock.
@Composable
internal fun SharedFileEntry(request: IncomingShare?, documents: LocalDocuments, dismiss: () -> Unit,
    content: @Composable (List<SharedFile>?) -> Unit) {
    val context = LocalContext.current.applicationContext
    var files by remember(request) { mutableStateOf<List<SharedFile>?>(null) }
    var error by remember(request) { mutableStateOf(request?.error) }
    LaunchedEffect(request) {
        if (request != null && request.uris.isNotEmpty()) {
            try {
                files = resolveShare(context, documents, request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalArgumentException) {
                error = if (request.uris.size > 1) MULTIPLE_FILES else SINGLE_FILE
            } catch (_: Exception) {
                error = if (request.uris.size > 1) "Share the files again and allow Toolbox to read every item." else NO_ACCESS
            }
        }
    }
    content(files)
    error?.let { message ->
        AlertDialog(onDismissRequest = dismiss, title = { Text("Couldn’t open shared file") },
            text = { Text(message) }, confirmButton = { TextButton(onClick = dismiss) { Text("Dismiss") } })
    }
}
