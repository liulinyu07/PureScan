package com.purescan.app.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

class ZipPackerTest {

    @Test
    fun packIntoFolder_createsDirectoryAndPreservesEntriesByteForByte() {
        val page1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4)
        val page2 = byteArrayOf(5, 6, 7, 8, 9, 10)
        val ocrTxt = "你好，简扫测试".toByteArray(StandardCharsets.UTF_8)

        val out = ByteArrayOutputStream()
        ZipPacker.packIntoFolder(
            folderName = "测试文档/第1批",
            entries = listOf(
                ZipEntryData("01_page.jpg", page1),
                ZipEntryData("02_page.jpg", page2),
                ZipEntryData("ocr_text.txt", ocrTxt)
            ),
            outputStream = out
        )

        val extracted = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray()), StandardCharsets.UTF_8).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val buf = ByteArrayOutputStream()
                zis.copyTo(buf)
                extracted[entry.name] = buf.toByteArray()
                entry = zis.nextEntry
            }
        }

        assertTrue(extracted.containsKey("测试文档_第1批/"))
        assertEquals(4, extracted.size)
        assertArrayEquals(page1, extracted["测试文档_第1批/01_page.jpg"])
        assertArrayEquals(page2, extracted["测试文档_第1批/02_page.jpg"])
        assertArrayEquals(ocrTxt, extracted["测试文档_第1批/ocr_text.txt"])
    }
}
