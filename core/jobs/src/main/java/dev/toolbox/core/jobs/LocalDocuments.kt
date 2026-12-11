package dev.toolbox.core.jobs

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class LocalDocuments internal constructor(
    private val resolver: ContentResolver,
    private val isOpaqueProvider: (String) -> Boolean = { false },
    private val granted: (Uri, Int) -> Boolean,
) {
    internal constructor(context: Context) : this(
        context.contentResolver,
        { authority ->
            context.packageManager.resolveContentProvider(authority.substringAfterLast('@'), 0)?.let {
                it.readPermission != android.Manifest.permission.MANAGE_DOCUMENTS
            } == true
        },
        { uri, mode ->
            context.checkUriPermission(uri, Process.myPid(), Process.myUid(), mode) == PackageManager.PERMISSION_GRANTED
        },
    )

    // The system picker filters local roots. An explicit URI grant ties each access to the user's selection.
    fun requireLocal(uri: Uri) {
        require(isFileUri(uri)) { "Choose an individual file stored on this device." }
        checkAccess(uri, READ)
    }

    fun isFileUri(uri: Uri): Boolean {
        val authority = uri.authority ?: return false
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || authority.isBlank() || uri.fragment != null) return false
        val path = uri.pathSegments
        if (path.isEmpty()) return false
        if (authority.substringAfterLast('@') == "media") {
            return when (path[0]) {
                "picker", "picker_get_content" -> path.size == 5 && path[2] == "com.android.providers.media.photopicker" &&
                    path[3] == "media" && path.last().isNotBlank()
                else -> !path[0].startsWith("picker") &&
                    (path.size == 3 && path[1] in setOf("file", "downloads") ||
                        path.size == 4 && path[1] in setOf("images", "video", "audio") && path[2] == "media")
            }
        }
        return when (path[0]) {
            "tree" -> path.size == 4 && path[1].isNotBlank() && path[2] == "document" && path[3].isNotBlank() && path[1] != path[3] ||
                isOpaqueProvider(authority)
            "document" -> path.size == 2 && path[1].isNotBlank() || isOpaqueProvider(authority)
            "root" -> isOpaqueProvider(authority) // A FileProvider can name its path "root".
            else -> true // OEM file pickers may return an opaque content URI for the selected item.
        }
    }

    private fun checkAccess(uri: Uri, modes: Int) {
        // A persisted read grant and a temporary write grant can be held separately.
        if (modes and READ != 0 && !granted(uri, READ) || modes and WRITE != 0 && !granted(uri, WRITE)) {
            throw SecurityException("File access has expired. Select this file again.")
        }
    }

    fun documentId(uri: Uri): String? {
        if (uri.query != null || uri.pathSegments.firstOrNull() !in setOf("document", "tree")) return null
        if (!isFileUri(uri) || isOpaqueProvider(requireNotNull(uri.authority))) return null
        return DocumentsContract.getDocumentId(uri)
    }

    fun parentTree(uri: Uri): Uri? {
        val path = uri.pathSegments
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank() || uri.fragment != null ||
            path.size !in setOf(2, 4) || path[0] != "tree" || path[1].isBlank() ||
            (path.size == 4 && (path[2] != "document" || path[3].isBlank()))) return null
        val authority = requireNotNull(uri.authority)
        if (isOpaqueProvider(authority)) return null
        return DocumentsContract.buildTreeDocumentUri(authority, path[1])
    }

    internal fun displayName(uri: Uri): String? {
        requireLocal(uri)
        return resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            val name = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
            if (name >= 0 && cursor.moveToFirst()) cursor.getString(name)?.take(255)?.takeIf { it.isNotBlank() } else null
        }
    }

    fun persistFolder(tree: Uri, flags: Int) {
        require(tree == parentTree(tree)) { "Choose a folder in on-device storage." }
        val modes = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        require(flags and modes == modes) { "Choose a readable and writable output folder." }
        checkAccess(tree, modes)
        val directory = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val properties = arrayOf(Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS)
        val writable = resolver.query(directory, properties, null, null, null)?.use { cursor ->
            cursor.moveToFirst() && cursor.getString(0) == Document.MIME_TYPE_DIR &&
                cursor.getInt(1) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
        }
        require(writable == true) { "This folder cannot create new files." }
        resolver.takePersistableUriPermission(tree, modes)
    }

    fun createInFolder(tree: Uri, mime: String, name: String): Uri {
        require(tree == parentTree(tree) && name.isNotBlank() && '/' !in name && '\\' !in name)
        val directory = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return requireNotNull(DocumentsContract.createDocument(resolver, directory, mime, name)) {
            "Could not create a document in the selected folder."
        }.also {
            requireLocal(it)
            require(parentTree(it) == tree && it != directory) { "Unexpected destination from the document provider." }
        }
    }

    fun persist(uri: Uri, flags: Int) {
        requireLocal(uri)
        val modes = (flags and (READ or WRITE)).takeIf { it != 0 } ?: READ
        checkAccess(uri, modes)
        val tree = parentTree(uri)
        if (tree != null && resolver.persistedUriPermissions.any {
                it.uri == tree && (modes and READ == 0 || it.isReadPermission) && (modes and WRITE == 0 || it.isWritePermission)
            }) return
        try {
            resolver.takePersistableUriPermission(uri, modes)
        } catch (_: SecurityException) {
            // Some OEM pickers grant access for this task only. Revocation still fails every access check.
            checkAccess(uri, modes)
        }
    }

    internal suspend fun stage(
        uri: Uri,
        destination: File,
        remaining: Long,
        progress: suspend (Int) -> Unit,
    ): Long {
        requireLocal(uri)
        val descriptor = resolver.openFileDescriptor(uri, "r") ?: throw IOException("Could not open input.")
        val expected = descriptor.statSize
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            require(expected <= remaining) { SIZE_ERROR }
            val freeBytes = destination.absoluteFile.parentFile!!.usableSpace
            val spaceError = "There is not enough free space on this device for the selected file."
            if (expected > freeBytes) throw IOException(spaceError)
            val limit = minOf(remaining, freeBytes)
            destination.outputStream().use { output ->
                copy(input, output, expected, limit, progress, if (limit < remaining) spaceError else SIZE_ERROR)
            }
        }
    }

    suspend fun publish(file: File, uri: Uri, allowEmpty: Boolean = false, progress: suspend (Int) -> Unit) {
        requireLocal(uri)
        checkAccess(uri, WRITE)
        require(file.isFile && (allowEmpty || file.length() > 0)) { "The processor produced an empty file." }
        // "rw" requests seekable access without truncating existing data.
        val descriptor = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Could not open output.")
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
            val channel = output.channel
            require(channel.size() == 0L) { "Choose a new, empty output file. Existing files are protected." }
            channel.position(0)
            try {
                file.inputStream().use { input ->
                    copy(input, output, file.length(), Long.MAX_VALUE, progress)
                }
                channel.force(true)
                currentCoroutineContext().ensureActive()
            } catch (failure: Throwable) {
                // Roll back only the bytes written to this originally empty, still-open descriptor.
                runCatching { channel.truncate(0); channel.force(true) }.onFailure { failure.addSuppressed(it) }
                throw failure
            }
        }
    }

    private suspend fun copy(
        input: InputStream,
        output: OutputStream,
        expected: Long,
        limit: Long,
        progress: suspend (Int) -> Unit,
        sizeError: String = SIZE_ERROR,
    ): Long {
        val buffer = ByteArray(128 * 1024)
        var written = 0L
        var previous = -1
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            require(count.toLong() <= limit - written) { sizeError }
            output.write(buffer, 0, count)
            written += count
            if (expected > 0) {
                val percent = (written.toDouble() / expected * 100).toInt().coerceIn(0, 100)
                if (percent != previous) {
                    progress(percent)
                    previous = percent
                }
            }
        }
        return written
    }

    private companion object {
        const val SIZE_ERROR = "The inputs exceed this tool’s size limit."
        const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
        const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
