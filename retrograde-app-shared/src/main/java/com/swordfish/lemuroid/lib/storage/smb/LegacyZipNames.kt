package com.swordfish.lemuroid.lib.storage.smb

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The zip readers of many Android versions fail on entry names that are not UTF-8 (GBK names of many ROMs). This
 * rewrites those names in place, keeping their length and extension, so the archive can be read. Only for temporary
 * copies.
 */
internal object LegacyZipNames {
    private const val END_SIGNATURE = 0x06054b50
    private const val CENTRAL_SIGNATURE = 0x02014b50
    private const val LOCAL_SIGNATURE = 0x04034b50
    private const val END_SIZE = 22
    private const val MAX_COMMENT = 0xffff
    private const val CENTRAL_SIZE = 46
    private const val LOCAL_SIZE = 30
    private const val ZIP64_MARKER = 0xffffffffL

    fun sanitize(file: File) {
        RandomAccessFile(file, "rw").use { zip ->
            val tailStart = maxOf(0L, zip.length() - END_SIZE - MAX_COMMENT)
            val tail = read(zip, tailStart, (zip.length() - tailStart).toInt())
            val end = (tail.limit() - END_SIZE downTo 0).firstOrNull { tail.getInt(it) == END_SIGNATURE } ?: return
            val count = tail.u16(end + 10)
            var offset = tail.u32(end + 16)
            // Zip64 archives keep their offsets elsewhere.
            if (offset == ZIP64_MARKER) return
            repeat(count) {
                val central = read(zip, offset, CENTRAL_SIZE)
                if (central.getInt(0) != CENTRAL_SIGNATURE) return
                val nameLength = central.u16(28)
                val name = read(zip, offset + CENTRAL_SIZE, nameLength).array()
                val localOffset = central.u32(42)
                if (!isUtf8(name) && localOffset != ZIP64_MARKER) {
                    val fixed = ByteArray(nameLength) { if (name[it] < 0) '_'.code.toByte() else name[it] }
                    zip.seek(offset + CENTRAL_SIZE)
                    zip.write(fixed)
                    val local = read(zip, localOffset, LOCAL_SIZE)
                    if (local.getInt(0) == LOCAL_SIGNATURE && local.u16(26) == nameLength) {
                        zip.seek(localOffset + LOCAL_SIZE)
                        zip.write(fixed)
                    }
                }
                offset += CENTRAL_SIZE + nameLength + central.u16(30) + central.u16(32)
            }
        }
    }

    private fun isUtf8(bytes: ByteArray): Boolean {
        // Before Android 7 names are read as modified UTF-8, which has no four byte sequences.
        if (bytes.any { (it.toInt() and 0xff) >= 0xf0 }) return false
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            true
        } catch (e: CharacterCodingException) {
            false
        }
    }

    private fun read(
        zip: RandomAccessFile,
        offset: Long,
        length: Int,
    ): ByteBuffer {
        val bytes = ByteArray(length)
        zip.seek(offset)
        zip.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun ByteBuffer.u16(index: Int) = getShort(index).toInt() and 0xffff

    private fun ByteBuffer.u32(index: Int) = getInt(index).toLong() and 0xffffffffL
}
