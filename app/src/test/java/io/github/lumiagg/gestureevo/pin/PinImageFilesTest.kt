package io.github.lumiagg.gestureevo.pin

import io.github.lumiagg.gestureevo.utils.rebaseBackupFilePaths
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class PinImageFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun validImageCanBeRestoredAndDeleted() {
        val directory = temporary.newFolder("pin_pool")
        val image = File(directory, "pin_example.png").apply { writeText("image") }
        val restored = validatePinImagePaths(directory, listOf(imagePin(image.path)))

        assertEquals(image.canonicalPath, restored.single().imagePath)
        assertTrue(deletePinImageFile(directory, restored.single().imagePath))
        assertFalse(image.exists())
    }

    @Test fun craftedBackupCannotDeleteAnAppIcon() {
        val directory = temporary.newFolder("pin_pool")
        val icon = File(temporary.newFolder("icon"), "saveIcon-example.png").apply { writeText("keep") }

        assertRejected(directory, icon.path)
        assertFalse(deletePinImageFile(directory, icon.path))
        assertEquals("keep", icon.readText())
    }

    @Test fun traversalAndSimilarDirectoryPrefixCannotEscape() {
        val directory = temporary.newFolder("pin_pool")
        val other = File(temporary.newFolder("pin_pool_other"), "image.png").apply { writeText("keep") }
        val traversal = File(directory, "../pin_pool_other/image.png").path

        for (path in listOf(other.path, traversal)) {
            assertRejected(directory, path)
            assertFalse(deletePinImageFile(directory, path))
        }
        assertEquals("keep", other.readText())
    }

    @Test fun symlinkCannotRedirectDeletionOutsideTheDirectory() {
        val directory = temporary.newFolder("pin_pool")
        val outside = temporary.newFile("private-data").apply { writeText("keep") }
        val link = File(directory, "pin_link.png")
        Files.createSymbolicLink(link.toPath(), outside.toPath())

        // Older Windows JVMs do not resolve symlinks through File.canonicalFile.
        // Android and the Linux CI runner must still exercise the full assertion.
        if (File.separatorChar == '\\') {
            assumeTrue(
                "This Windows JVM does not resolve symbolic links through File.canonicalFile",
                link.canonicalFile == outside.canonicalFile,
            )
        }

        assertRejected(directory, link.path)
        assertFalse(deletePinImageFile(directory, link.path))
        assertEquals("keep", outside.readText())
    }

    @Test fun missingImagePathCanBeValidatedBeforeCopyingBackupFiles() {
        val directory = temporary.newFolder("pin_pool")
        val image = File(directory, "pin_restored.png")

        assertEquals(image.canonicalPath,
            validatePinImagePaths(directory, listOf(imagePin(image.path))).single().imagePath)
        assertFalse(deletePinImageFile(directory, image.path))
    }

    @Test fun directoriesRelativePathsAndEmptyPathsAreRejected() {
        val directory = temporary.newFolder("pin_pool")
        val child = File(directory, "nested").apply { mkdir() }
        val nestedImage = File(child, "image.png").apply { writeText("keep") }

        for (path in listOf(null, "", "pin_example.png", directory.path, child.path, nestedImage.path)) {
            assertRejected(directory, path)
            assertFalse(deletePinImageFile(directory, path))
        }
        assertEquals("keep", nestedImage.readText())
    }

    @Test fun legacyBackupPathStillResolvesToTheCurrentImageDirectory() {
        val directory = temporary.newFolder("pin_pool")
        val old = "/data/user/0/com.jwg.gesture_evo/files/pin_pool/pin_old.png"
        val migrated = rebaseBackupFilePaths(old, temporary.root.path)

        assertEquals(File(directory, "pin_old.png").canonicalPath,
            validatePinImagePaths(directory, listOf(imagePin(migrated))).single().imagePath)
    }

    @Test fun textPinsDoNotRetainFileReferences() {
        val directory = temporary.newFolder("pin_pool")
        val item = PinPoolItem(id = "text", type = PinType.TEXT, text = "hello", imagePath = "/private/file")

        val normalized = validatePinImagePaths(directory, listOf(item)).single()
        assertNull(normalized.imagePath)
        assertEquals("hello", normalized.text)
    }

    @Test fun replacementImageIsWrittenUnderItsOwnName() {
        val directory = temporary.newFolder("pin_pool")
        File(directory, "pin_old.png").writeText("old")

        val replacement = writePinImageFile(directory, "pin_new.png") { it.writeText("new"); true }

        assertEquals("new", replacement!!.readText())
        assertEquals(listOf("pin_new.png", "pin_old.png"), directory.listFiles()!!.map { it.name }.sorted())
    }

    @Test fun failedReplacementLeavesNothingBehind() {
        val directory = temporary.newFolder("pin_pool")
        val writes = listOf<(File) -> Boolean>(
            { false },
            { it.writeText(""); true },
            { throw IOException("disk full") },
        )

        writes.forEach { write ->
            assertNull(writePinImageFile(directory, "pin_new.png", write))

            assertTrue(directory.listFiles()!!.isEmpty())
        }
    }

    @Test fun replacementCannotEscapeThePinDirectory() {
        val directory = temporary.newFolder("pin_pool")
        val outsider = File(temporary.newFolder("pin_pool_other"), "image.png").apply { writeText("keep") }
        var written = false

        for (fileName in listOf("../pin_pool_other/image.png", "", ".", "..", "nested/image.png")) {
            assertNull(
                "accepted $fileName",
                writePinImageFile(directory, fileName) {
                    it.writeText("new")
                    written = true
                    true
                }
            )
        }

        assertFalse(written)
        assertEquals("keep", outsider.readText())
        assertTrue(directory.isDirectory)
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun replacementIsKeptOnceAPinRowTookItOver() {
        val directory = temporary.newFolder("pin_pool")
        val replacement = writePinImageFile(directory, "pin_new.png") { it.writeText("new"); true }!!

        assertTrue(runBlocking { commitPinImageFile(replacement) { 1 } })

        assertEquals("new", replacement.readText())
    }

    @Test fun replacementNoPinRowTookOverIsReclaimed() {
        val directory = temporary.newFolder("pin_pool")

        for (rows in listOf(0, 2)) {
            val replacement = File(directory, "pin_new.png").apply { writeText("new") }

            assertFalse(runBlocking { commitPinImageFile(replacement) { rows } })

            assertFalse(replacement.exists())
        }
    }

    @Test fun failedCommitReclaimsTheReplacementAndSurfaces() {
        val directory = temporary.newFolder("pin_pool")
        val replacement = File(directory, "pin_new.png").apply { writeText("new") }

        assertThrows(IOException::class.java) {
            runBlocking { commitPinImageFile(replacement) { throw IOException("disk full") } }
        }

        assertFalse(replacement.exists())
    }

    private fun imagePin(path: String?) = PinPoolItem(id = "image", type = PinType.IMAGE, imagePath = path)

    private fun assertRejected(directory: File, path: String?) {
        assertNull(resolvePinImageFile(directory, path))
        assertThrows(IllegalArgumentException::class.java) {
            validatePinImagePaths(directory, listOf(imagePin(path)))
        }
    }
}
