package dev.toolbox.feature.pdf

import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.io.RandomAccessRead
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer

/** PDFBox asks for many individual bytes. Read ahead on the granted descriptor, including private providers. */
internal class PdfDescriptorInput(fd: ParcelFileDescriptor, private val size: Long) : RandomAccessRead {
    private val input = ParcelFileDescriptor.AutoCloseInputStream(fd)
    private val channel = input.channel
    private val buffer = ByteArray(16 * 1024)
    private var position = 0L
    private var start = -1L
    private var end = -1L

    private fun prepare(): Int {
        if (position >= size) return 0
        if (position !in start until end) {
            start = position
            val count = channel.read(ByteBuffer.wrap(buffer, 0, minOf(buffer.size.toLong(), size - position).toInt()), start)
            if (count <= 0) throw EOFException("The selected PDF ended before its reported length.")
            end = start + count
        }
        return (end - position).toInt()
    }

    override fun read(): Int {
        if (prepare() == 0) return -1
        return buffer[(position++ - start).toInt()].toInt() and 255
    }

    override fun read(data: ByteArray) = read(data, 0, data.size)
    override fun read(data: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val count = minOf(length, prepare())
        if (count == 0) return -1
        buffer.copyInto(data, offset, (position - start).toInt(), (position - start).toInt() + count)
        position += count
        return count
    }

    override fun getPosition() = position
    override fun seek(pos: Long) {
        if (pos < 0) throw IOException("Negative PDF offset.")
        position = pos
    }
    override fun rewind(bytes: Int) = seek(position - bytes)
    override fun length() = size
    override fun isClosed() = !channel.isOpen
    override fun close() = input.close()
    override fun peek(): Int {
        if (prepare() == 0) return -1
        return buffer[(position - start).toInt()].toInt() and 255
    }
    override fun readFully(length: Int): ByteArray {
        if (length < 0 || length > size - position) throw EOFException("Truncated PDF data.")
        val result = ByteArray(length)
        var count = 0
        while (count < length) count += read(result, count, length - count)
        return result
    }
    override fun isEOF() = position >= size
    override fun available() = (size - position).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
}
