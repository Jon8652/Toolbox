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
// This reference is also stored in the activity's shared Binder saved-state budget.
private const val MAX_URI_CHARS = 16_384

// Keep only these fields across recreation. Sender extras must never become navigation or ViewModel arguments.
internal class IncomingShare private constructor(
    val uri: Uri?,
    val declaredType: String?,
    val flags: Int,
    val error: String?,
) {
    fun save() = Bundle().apply {
        putString("uri", uri?.toString())
        putString("mime", declaredType)
        putInt("flags", flags)
        putString("error", error)
    }

    companion object {
        fun restore(state: Bundle) = IncomingShare(state.getString("uri")?.let(Uri::parse), state.getString("mime"),
            state.getInt("flags"), state.getString("error"))

        private fun invalid(message: String) = IncomingShare(null, null, 0, message)

        fun from(intent: Intent): IncomingShare? {
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) return invalid(SINGLE_FILE)
            if (intent.action != Intent.ACTION_VIEW && intent.action != Intent.ACTION_SEND) return null
            return try {
                val clip = intent.clipData
                if (clip != null && clip.itemCount != 1) return invalid(SINGLE_FILE)
                val clipped = clip?.getItemAt(0)?.uri
                val extra = if (intent.action == Intent.ACTION_SEND && intent.hasExtra(Intent.EXTRA_STREAM)) {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return invalid(SINGLE_FILE)
                } else null
                val uri = if (intent.action == Intent.ACTION_VIEW) intent.data else extra ?: clipped ?: intent.data
                if (uri == null || uri.toString().length > MAX_URI_CHARS ||
                    uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank() ||
                    listOfNotNull(extra, clipped, intent.data).any { it != uri }) return invalid(SINGLE_FILE)
                // Android migrates EXTRA_STREAM to ClipData when dispatching SEND. A different ClipData
                // must not be used to substitute an unrelated URI from the app's existing grants.
                if (intent.flags and READ == 0 || (clipped != uri && intent.data != uri)) return invalid(NO_ACCESS)
                IncomingShare(uri, intent.type?.take(255), intent.flags and (READ or PERSIST), null)
            } catch (_: RuntimeException) {
                invalid(SINGLE_FILE)
            }
        }
    }
}

private val genericMime = setOf("*/*", "application/octet-stream", "binary/octet-stream")

private fun normalizeMime(raw: String?): String? = raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
    ?.takeUnless { it.isEmpty() || it in genericMime }

internal fun sharedMime(provider: String?, sender: String?, name: String?): String? {
    val resolved = normalizeMime(provider)
    val declared = normalizeMime(sender)
    val byName = name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
    // A concrete provider type takes precedence, including a provider's refusal to identify this as media.
    val family = resolved?.takeIf { it.endsWith("/*") }?.substringBefore('/')
    val type = resolved?.takeUnless { it.endsWith("/*") } ?: listOfNotNull(declared, byName)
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

private suspend fun resolveShare(context: Context, documents: LocalDocuments, request: IncomingShare): SharedFile =
    withContext(Dispatchers.IO) {
        val uri = requireNotNull(request.uri)
        val authority = requireNotNull(uri.authority).substringAfterLast('@')
        @Suppress("DEPRECATION")
        val ownProviders = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS).providers
        if (ownProviders.orEmpty().any { authority in it.authority.split(';') }) throw SecurityException(NO_ACCESS)
        documents.requireLocal(uri)
        val providerType = try {
            context.contentResolver.getType(uri)
        } catch (_: UnsupportedOperationException) {
            null // Some stream providers only implement openFile.
        } catch (_: IllegalArgumentException) {
            null // The provider may accept the URI for openFile but not for MIME lookup.
        }
        val name = resolveDocumentName(context, uri)?.take(255)?.filterNot(Char::isISOControl)?.trim()?.takeIf(String::isNotEmpty)
        val mime = requireNotNull(sharedMime(providerType, request.declaredType, name ?: uri.lastPathSegment)) { SINGLE_FILE }
        ensureActive()
        if (request.flags and PERSIST != 0) documents.persist(uri, READ)
        SharedFile(uri, mime, name ?: "Shared file")
    }

// Called inside AppLockGate so neither provider queries nor filenames are exposed before unlock.
@Composable
internal fun SharedFileEntry(request: IncomingShare?, documents: LocalDocuments, dismiss: () -> Unit,
    content: @Composable (SharedFile?) -> Unit) {
    val context = LocalContext.current.applicationContext
    var file by remember(request) { mutableStateOf<SharedFile?>(null) }
    var error by remember(request) { mutableStateOf(request?.error) }
    LaunchedEffect(request) {
        if (request?.uri != null) {
            try {
                file = resolveShare(context, documents, request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalArgumentException) {
                error = SINGLE_FILE
            } catch (_: Exception) {
                error = NO_ACCESS
            }
        }
    }
    content(file)
    error?.let { message ->
        AlertDialog(onDismissRequest = dismiss, title = { Text("Couldn’t open shared file") },
            text = { Text(message) }, confirmButton = { TextButton(onClick = dismiss) { Text("Dismiss") } })
    }
}
