package dev.toolbox.feature.image

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Size
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@SdkSuppress(minSdkVersion = 29)
class ImageSizeProviderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)
    private val authority = "dev.toolbox.size.fixture"
    private val uri = Uri.parse("content://$authority/photo")

    private fun source(open: () -> AssetFileDescriptor): ContextWrapper {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = "image/png"
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun openAssetFile(uri: Uri, mode: String) = open()
        }
        provider.attachInfo(context, ProviderInfo().apply { authority = this@ImageSizeProviderTest.authority })
        return object : ContextWrapper(context) {
            private val resolver = ContentResolver.wrap(provider)
            override fun getContentResolver() = resolver
        }
    }

    private fun pipe(bytes: ByteArray): AssetFileDescriptor {
        val ends = ParcelFileDescriptor.createPipe()
        ParcelFileDescriptor.AutoCloseOutputStream(ends[1]).use { it.write(bytes) }
        return AssetFileDescriptor(ends[0], 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    @Test fun regularAssetRangeAndPipeReportTheSameSelectedPng() = runBlocking {
        val png = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(65, 37, Bitmap.Config.ARGB_8888)
        try { bitmap.compress(Bitmap.CompressFormat.PNG, 100, png) } finally { bitmap.recycle() }
        val bytes = png.toByteArray()
        val file = folder.newFile().apply { writeBytes(ByteArray(159) + bytes + ByteArray(27)) }
        val slice = source { AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 159, bytes.size.toLong()) }
        assertEquals(Size(65, 37), readDisplayImageSize(slice, uri))
        assertEquals(Size(65, 37), readDisplayImageSize(source { pipe(bytes) }, uri))
    }

    @Test fun corruptOffsetsAndChunkLengthsReturnEditableFallback() = runBlocking {
        val distantDirectory = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0x4949).putShort(42).putInt(0x70000000).array()
        assertNull(readDisplayImageSize(source { pipe(distantDirectory) }, uri))
        val oversizedChunk = ByteBuffer.allocate(24).putLong(0x89504e470d0a1a0aUL.toLong())
            .putInt(Int.MAX_VALUE).putInt(0x65584966).putLong(0).array()
        val file = folder.newFile().apply { writeBytes(oversizedChunk) }
        assertNull(readDisplayImageSize(context, Uri.fromFile(file)))
    }

    @Test fun readsBigEndianTiffDimensionsAndMirroredQuarterTurnFromDirectory() = runBlocking {
        val header = ByteBuffer.allocate(50).order(ByteOrder.BIG_ENDIAN)
        header.putShort(0x4d4d).putShort(42).putInt(8).putShort(3)
        for ((tag, value) in listOf(256 to 31, 257 to 47, 274 to 7)) {
            header.putShort(tag.toShort()).putShort(3).putInt(1).putShort(value.toShort()).putShort(0)
        }
        assertEquals(Size(47, 31), readDisplayImageSize(source { pipe(header.array()) }, uri))
    }
}
