package io.github.lumiagg.gestureevo.pin

import java.io.File

/** Pin images are regular files directly inside the app's dedicated image directory. */
internal fun resolvePinImageFile(directory: File, path: String?): File? {
    if (path.isNullOrBlank()) return null
    return runCatching {
        val root = directory.canonicalFile
        val candidate = File(path)
        if (!candidate.isAbsolute) return null
        val file = candidate.canonicalFile
        file.takeIf { it.parentFile == root && !it.isDirectory }
    }.getOrNull()
}

internal fun deletePinImageFile(directory: File, path: String?): Boolean =
    runCatching {
        resolvePinImageFile(directory, path)?.takeIf { it.isFile }?.delete() ?: false
    }.getOrDefault(false)

/** Writes a new Pin image under [fileName]; a failed write leaves nothing behind. */
internal fun writePinImageFile(directory: File, fileName: String, write: (File) -> Boolean): File? {
    val file = File(directory, fileName)
    // Anything that would not end up as a direct child of the image directory must not reach the cleanup below.
    if (file.canonicalFile.parentFile != directory.canonicalFile) return null
    val written = runCatching { write(file) && file.length() > 0L }.getOrDefault(false)
    if (!written) file.delete()
    return file.takeIf { written }
}

/**
 * Hands a freshly written Pin image to [commit], the step that makes a Pin row reference it.
 * Unless exactly one row takes the image over, the file is reclaimed so it cannot be left orphaned.
 */
internal suspend fun commitPinImageFile(replacement: File, commit: suspend (File) -> Int): Boolean {
    var taken = false
    try {
        taken = commit(replacement) == 1
    } finally {
        if (!taken) replacement.delete()
    }
    return taken
}

internal fun normalizePinImagePath(directory: File, item: PinPoolItem): PinPoolItem? =
    if (item.type == PinType.IMAGE) {
        resolvePinImageFile(directory, item.imagePath)?.let { item.copy(imagePath = it.path) }
    } else {
        item.copy(imagePath = null)
    }

/** Validate the whole index before replacing files or database records. */
internal fun validatePinImagePaths(directory: File, items: List<PinPoolItem>): List<PinPoolItem> =
    items.map { item ->
        requireNotNull(normalizePinImagePath(directory, item)) { "Invalid Pin image path in backup" }
    }
