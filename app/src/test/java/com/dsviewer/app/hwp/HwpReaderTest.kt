package com.dsviewer.app.hwp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

class HwpReaderTest {
    @get:Rule val temp = TemporaryFolder()

    private fun buffer(size: Int) = ByteBuffer.allocate(size).order(LITTLE_ENDIAN)

    private fun deflate(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val deflater = Deflater(6, true)
        try {
            DeflaterOutputStream(out, deflater).use { it.write(data) }
        } finally {
            deflater.end()
        }
        return out.toByteArray()
    }

    /** 문서 내용 없이 구역의 2단 설정과 빈 문단, 강제 단 나눔만 만든다. */
    private fun body(): ByteArray {
        val out = ByteArrayOutputStream()
        fun record(tag: Int, level: Int, data: ByteArray) {
            out.write(buffer(4).putInt(tag or (level shl 10) or (data.size shl 20)).array())
            out.write(data)
        }
        record(0x42, 0, ByteArray(24))
        record(0x43, 1, buffer(18).putShort(2).putInt(HwpReader.id("cold")).putShort(14, 2).putShort(16, 13).array())
        record(0x47, 1, buffer(16).putInt(HwpReader.id("cold")).putShort(0x1008).putShort(2268)
            .putShort(10, 0x0101).array())
        repeat(1000) {
            record(0x42, 0, ByteArray(24).apply { if (it == 500) this[11] = 8 })
            record(0x44, 1, buffer(8).putInt(4, it).array())
        }
        return deflate(out.toByteArray())
    }

    @Test
    fun readsCompressedParagraphsInOrderAcrossSectors() {
        val data = body()
        // 0 FAT, 1·2 디렉터리, 3 miniFAT, 4부터 미니 스트림
        val blocks = (128 + data.size + 511) / 512
        val file = buffer((5 + blocks) * 512)
        file.putInt(0, 0xE011CFD0.toInt()).putShort(30, 9).putShort(32, 6)
        file.putInt(44, 1).putInt(48, 1).putInt(56, 4096).putInt(60, 3).putInt(68, -2).putInt(76, 0)
        file.putInt(512, -3).putInt(516, 2).putInt(520, -2).putInt(524, -2)
        repeat(blocks) { file.putInt(528 + 4 * it, if (it + 1 < blocks) 5 + it else -2) }
        fun entry(i: Int, name: String, type: Int, start: Int, size: Int, next: Int = -1, child: Int = -1) {
            val offset = 1024 + i * 128
            file.position(offset)
            file.put(name.toByteArray(Charsets.UTF_16LE))
            file.putShort(offset + 64, (name.length * 2 + 2).toShort()).put(offset + 66, type.toByte())
            file.putInt(offset + 68, -1).putInt(offset + 72, next).putInt(offset + 76, child)
            file.putInt(offset + 116, start).putLong(offset + 120, size.toLong())
        }
        val info = deflate(ByteArray(0))
        entry(0, "Root Entry", 5, 4, blocks * 512, child = 1)
        entry(1, "FileHeader", 2, 0, 40, next = 2)
        entry(2, "DocInfo", 2, 1, info.size, next = 3)
        entry(3, "BodyText", 1, -2, 0, child = 4)
        entry(4, "Section0", 2, 2, data.size)
        file.putInt(2048, -2).putInt(2052, -2)
        val minis = (data.size + 63) / 64
        repeat(minis) { file.putInt(2056 + 4 * it, if (it + 1 < minis) 3 + it else -2) }
        file.position(2560)
        file.put("HWP Document File".toByteArray()).putInt(2560 + 36, 1)
        file.position(2624)
        file.put(info)
        file.position(2688)
        file.put(data)
        val input = temp.newFile("columns.hwp").apply { writeBytes(file.array()) }
        val section = HwpReader.read(input).sections.single()
        assertEquals(2, section.page.columns.count)
        assertEquals(2268, section.page.columns.gap)
        assertTrue(section.page.columns.separator.visible)
        assertEquals(1001, section.paras.size)
        assertEquals(501, section.paras.indexOfFirst { it.columnBreak })
        assertEquals(999, section.paras.last().endCharShape)
    }
}
