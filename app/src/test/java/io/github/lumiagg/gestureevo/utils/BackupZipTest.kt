package io.github.lumiagg.gestureevo.utils

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupZipTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun archive(name: String, content: String = "settings"): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            if (!name.endsWith('/')) zip.write(content.toByteArray())
            zip.closeEntry()
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    @Test fun nestedFilesAndDirectoryEntriesAreRestored() {
        val destination = temporaryFolder.newFolder()
        extractBackupZip(archive("settings/"), destination)
        extractBackupZip(archive("settings/settings.json", "{}"), destination)
        assertEquals("{}", destination.resolve("settings/settings.json").readText())
    }

    @Test fun invalidArchiveCannotBeRestoredAsAnEmptyBackup() {
        assertThrows(IOException::class.java) {
            extractBackupZip("not a backup".byteInputStream(), temporaryFolder.newFolder())
        }
    }

    @Test fun exportedArchiveRoundTripsAndTruncationIsRejected() {
        val source = temporaryFolder.newFolder()
        source.resolve("settings").mkdir()
        source.resolve("settings/settings.json").writeText("""{"entries":[]}""")
        val file = temporaryFolder.newFile()
        val extracted = temporaryFolder.newFolder()
        runBlocking {
            createBackupZip(source, file)
            unpackBackup(file, extracted)
        }
        assertEquals("""{"entries":[]}""", extracted.resolve("settings/settings.json").readText())
        file.writeBytes(file.readBytes().dropLast(22).toByteArray())
        assertThrows(IOException::class.java) {
            runBlocking { unpackBackup(file, temporaryFolder.newFolder()) }
        }
    }

    @Test fun conflictingEntriesCannotOverwriteTheSameFile() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for (name in listOf("settings/settings.json", "settings/./settings.json")) {
                zip.putNextEntry(ZipEntry(name))
                zip.write("{}".toByteArray())
                zip.closeEntry()
            }
        }
        assertThrows(IOException::class.java) {
            extractBackupZip(bytes.toByteArray().inputStream(), temporaryFolder.newFolder())
        }
    }

    @Test fun missingOrFailingDestinationCannotReportSuccess() {
        val source = temporaryFolder.newFile().apply { writeText("backup") }
        assertThrows(IOException::class.java) { writeBackupFile(source, null) }
        val failing = object : ByteArrayOutputStream() {
            override fun close() = throw IOException("storage full")
        }
        assertThrows(IOException::class.java) { writeBackupFile(source, failing) }
        val output = ByteArrayOutputStream()
        writeBackupFile(source, output)
        assertEquals("backup", output.toString())
    }

    @Test fun parentTraversalCannotWriteOutsideTheExtractionRoot() {
        val destination = temporaryFolder.newFolder("backup")
        val outside = temporaryFolder.root.resolve("outside.txt")
        try {
            extractBackupZip(archive("../outside.txt"), destination)
            fail("Expected unsafe ZIP rejection")
        } catch (_: IOException) {
            assertFalse(outside.exists())
        }
    }

    @Test fun absoluteAndWindowsTraversalPathsAreRejected() {
        for (name in listOf("/absolute.txt", "C:/absolute.txt", "..\\outside.txt")) {
            try {
                extractBackupZip(archive(name), temporaryFolder.newFolder())
                fail("Expected unsafe ZIP rejection: $name")
            } catch (_: IOException) {
                // No destination outside the fresh backup directory is opened.
            }
        }
    }
}
