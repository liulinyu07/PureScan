package com.purescan.app.engine

import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ZipEntryData(
    val fileName: String,
    val bytes: ByteArray
)

/**
 * Pure Kotlin ZIP packager that places all exported page images inside a clean top-level folder
 * (e.g. `<folderName>/01_page.jpg`, `<folderName>/02_page.jpg`, ...).
 */
object ZipPacker {

    fun packIntoFolder(
        folderName: String,
        entries: List<ZipEntryData>,
        outputStream: OutputStream
    ) {
        val safeFolder = QuadGeometry.sanitizeFileName(folderName, fallback = "PureScan_Images")
        val folderPrefix = "$safeFolder/"

        ZipOutputStream(outputStream, StandardCharsets.UTF_8).use { zos ->
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)

            // Write explicit folder entry so archive viewers show a neat directory immediately.
            zos.putNextEntry(ZipEntry(folderPrefix))
            zos.closeEntry()

            val usedNames = mutableSetOf<String>()
            for (entry in entries) {
                val base = QuadGeometry.sanitizeFileName(entry.fileName, fallback = "file")
                var unique = base
                var counter = 2
                while (!usedNames.add(unique)) {
                    val dot = base.lastIndexOf('.')
                    unique = if (dot > 0) {
                        "${base.substring(0, dot)}_$counter${base.substring(dot)}"
                    } else {
                        "${base}_$counter"
                    }
                    counter++
                }
                val zipEntry = ZipEntry("$folderPrefix$unique")
                zos.putNextEntry(zipEntry)
                zos.write(entry.bytes)
                zos.closeEntry()
            }
            zos.finish()
        }
    }
}
