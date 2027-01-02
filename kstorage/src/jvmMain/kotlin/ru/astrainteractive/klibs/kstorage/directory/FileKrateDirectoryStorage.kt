package ru.astrainteractive.klibs.kstorage.directory

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import ru.astrainteractive.klibs.kstorage.coroutines.getIoDispatcher
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * File-per-key JVM [KrateDirectoryStorage] storing UTF-8 encoded entries inside [folder].
 *
 * Writes go through a temporary file in [folder] followed by an atomic move (falling back to
 * replace-existing move when atomic moves are unsupported). Keys whose mapped filename is blank,
 * contains path separators or `..`, or resolves outside [folder] are ignored on [save], return
 * `null` on [load], and return `false` on [delete].
 *
 * @param extension file extension with or without a leading dot (for example `".yml"` or `"json"`);
 * blank extensions match all regular files.
 */
class FileKrateDirectoryStorage<K, V>(
    private val folder: File,
    extension: String,
    private val keyToFileName: (K) -> String,
    private val fileNameToKey: (String) -> K?,
    private val encode: (V) -> String,
    private val decode: (String) -> V?,
    private val dispatcher: CoroutineDispatcher = getIoDispatcher()
) : KrateDirectoryStorage<K, V> {
    private val normalizedExtension = extension.trim().trimStart('.')
    private val suffix = if (normalizedExtension.isEmpty()) "" else ".$normalizedExtension"

    override suspend fun listKeys(): Set<K> {
        return withContext(dispatcher) {
            if (!folder.exists() || !folder.isDirectory) return@withContext emptySet()
            val files = folder.listFiles() ?: return@withContext emptySet()
            buildSet {
                files.forEach { file ->
                    if (!file.isFile) return@forEach
                    val fileName = file.name
                    if (isTempFileName(fileName)) return@forEach
                    val rawKey = extractBaseName(fileName) ?: return@forEach
                    val key = runCatching { fileNameToKey(rawKey) }
                        .onFailure { t -> if (t is CancellationException) throw t }
                        .getOrNull()
                    if (key != null) add(key)
                }
            }
        }
    }

    override suspend fun load(key: K): V? {
        return withContext(dispatcher) {
            val targetFile = resolveTargetFile(key) ?: return@withContext null
            if (!targetFile.exists() || !targetFile.isFile || targetFile.length() == 0L) {
                return@withContext null
            }
            runCatching {
                val content = targetFile.readText(Charsets.UTF_8)
                decode(content)
            }.onFailure { t ->
                if (t is CancellationException) throw t
            }.getOrNull()
        }
    }

    override suspend fun save(key: K, value: V) {
        withContext(dispatcher) {
            val targetFile = resolveTargetFile(key) ?: return@withContext
            val targetPath = targetFile.toPath()
            val encoded = encode(value)
            folder.mkdirs()
            val tempPath = Files.createTempFile(folder.toPath(), TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX)
            val writeResult = runCatching {
                Files.write(tempPath, encoded.toByteArray(Charsets.UTF_8))
                moveAtomicallyOrReplace(tempPath = tempPath, targetPath = targetPath)
            }
            val failure = writeResult.exceptionOrNull()
            if (failure != null) {
                runCatching { Files.deleteIfExists(tempPath) }
                    .fold(
                        onSuccess = { _ -> Unit },
                        onFailure = failure::addSuppressed
                    )
                throw failure
            }
        }
    }

    override suspend fun delete(key: K): Boolean {
        return withContext(dispatcher) {
            val targetFile = resolveTargetFile(key) ?: return@withContext false
            if (targetFile.isDirectory) return@withContext false
            runCatching { Files.deleteIfExists(targetFile.toPath()) }
                .onFailure { t -> if (t is CancellationException) throw t }
                .getOrDefault(false)
        }
    }

    private fun moveAtomicallyOrReplace(tempPath: Path, targetPath: Path) {
        val result = runCatching {
            Files.move(
                tempPath,
                targetPath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        }
        val failure = result.exceptionOrNull() ?: return
        if (failure is AtomicMoveNotSupportedException) {
            Files.move(tempPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
        } else {
            throw failure
        }
    }

    private fun resolveTargetFile(key: K): File? {
        val baseName = keyToFileName(key)
        val isInvalidName = baseName.isBlank() ||
            baseName == "." ||
            baseName == ".." ||
            baseName.contains('/') ||
            baseName.contains('\\') ||
            baseName.contains("..") ||
            baseName.contains('\u0000')
        if (isInvalidName) return null
        return runCatching {
            val canonicalFolder = folder.canonicalFile
            val candidate = File(canonicalFolder, "$baseName$suffix").canonicalFile
            val staysInsideFolder = candidate.toPath().startsWith(canonicalFolder.toPath()) &&
                candidate != canonicalFolder
            if (staysInsideFolder) candidate else null
        }.onFailure { t ->
            if (t is CancellationException) throw t
        }.getOrNull()
    }

    private fun extractBaseName(fileName: String): String? {
        if (suffix.isEmpty()) return fileName
        if (!fileName.endsWith(suffix)) return null
        val baseName = fileName.removeSuffix(suffix)
        return baseName.ifEmpty { null }
    }

    private fun isTempFileName(fileName: String): Boolean {
        return fileName.startsWith(TEMP_FILE_PREFIX) && fileName.endsWith(TEMP_FILE_SUFFIX)
    }

    companion object {
        private const val TEMP_FILE_PREFIX = ".krate-"
        private const val TEMP_FILE_SUFFIX = ".tmp"
    }
}
