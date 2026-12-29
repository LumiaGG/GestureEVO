package io.github.lumiagg.gestureevo.utils

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

private const val MAX_BACKUP_BYTES = 2L * 1024 * 1024 * 1024
private const val MAX_METADATA_BYTES = 16L * 1024 * 1024
private const val MAX_ENTRIES = 65_536

private fun metadata(file: File) = file.extension == "json" || file.extension == "txt"

internal suspend fun createBackupZip(source: File, archive: File) {
    var remaining = MAX_BACKUP_BYTES
    var count = 0
    ZipOutputStream(archive.outputStream().buffered()).use { zip ->
        source.walk().onFail { _, error -> throw error }.forEach { file ->
            coroutineContext.ensureActive()
            if (file.isFile) {
                remaining -= file.length()
                if (++count > MAX_ENTRIES || remaining < 0 || (metadata(file) && file.length() > MAX_METADATA_BYTES)) {
                    throw IOException("Backup size limit exceeded")
                }
                zip.putNextEntry(ZipEntry(file.relativeTo(source).invariantSeparatorsPath))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }
}

internal fun writeBackupFile(source: File, output: OutputStream?) {
    if (output == null) throw IOException("Cannot open backup for writing")
    output.use { stream ->
        source.inputStream().use { input ->
            if (input.copyTo(stream) != source.length()) throw IOException("Incomplete backup write")
        }
    }
}

// A truncated ZIP can still contain valid local records. Require its central directory too.
internal suspend fun unpackBackup(archive: File, destination: File) {
    val count = ZipFile(archive).use { it.size() }
    val context = coroutineContext
    archive.inputStream().use { input ->
        if (extractBackupZip(input, destination) { context.ensureActive() } != count) {
            throw IOException("Incomplete backup archive")
        }
    }
}

/** All entries stay inside the fresh extraction directory, including legacy ZIPs. */
internal fun extractBackupZip(input: InputStream, destination: File, checkActive: () -> Unit = {}): Int {
    val root = destination.canonicalFile
    if (!root.isDirectory && !root.mkdirs()) throw IOException("Cannot create backup extraction directory")
    var remaining = MAX_BACKUP_BYTES
    val entries = HashSet<File>()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    ZipInputStream(input).use { zip ->
        while (true) {
            checkActive()
            val entry = zip.nextEntry ?: break
            val name = entry.name.replace('\\', '/')
            if (name.startsWith('/') || Regex("^[A-Za-z]:").containsMatchIn(name)) {
                throw IOException("Absolute backup entry is not allowed")
            }
            val file = File(root, name).canonicalFile
            if (!file.path.startsWith(root.path + File.separator)) {
                throw IOException("Backup entry escapes extraction directory")
            }
            if (!entries.add(file) || entries.size > MAX_ENTRIES) throw IOException("Invalid backup entries")
            if (entry.isDirectory) {
                if (!file.isDirectory && !file.mkdirs()) throw IOException("Cannot create backup directory")
                if (zip.read() != -1) throw IOException("Invalid backup directory")
            } else {
                val parent = file.parentFile ?: throw IOException("Backup entry has no parent")
                if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create backup directory")
                var limit = if (metadata(file)) MAX_METADATA_BYTES else remaining
                file.outputStream().use { output ->
                    while (true) {
                        checkActive()
                        val count = zip.read(buffer)
                        if (count < 0) break
                        limit -= count
                        remaining -= count
                        if (limit < 0 || remaining < 0) throw IOException("Backup size limit exceeded")
                        output.write(buffer, 0, count)
                    }
                }
            }
            zip.closeEntry()
        }
    }
    if (entries.isEmpty()) throw IOException("Empty or invalid backup")
    return entries.size
}
