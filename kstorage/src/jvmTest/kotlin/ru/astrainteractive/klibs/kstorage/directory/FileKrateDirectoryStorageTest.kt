package ru.astrainteractive.klibs.kstorage.directory

import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import ru.astrainteractive.klibs.kstorage.directory.impl.DefaultKrateDirectory
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class FileKrateDirectoryStorageTest {
    @Test
    fun GIVEN_leading_dot_extension_WHEN_save_load_list_and_delete_THEN_round_trips_cleanly(): TestResult {
        return runTest {
            withTempFolder { folder ->
                val storage = createStringStorage(folder = folder, extension = ".yml")

                storage.save("alpha", "first")
                storage.save("beta", "second")

                assertTrue(File(folder, "alpha.yml").isFile)
                assertEquals(setOf("alpha", "beta"), storage.listKeys())
                assertEquals("first", storage.load("alpha"))
                assertEquals("second", storage.load("beta"))

                assertTrue(storage.delete("alpha"))
                assertFalse(storage.delete("alpha"))
                assertNull(storage.load("alpha"))
                assertEquals(setOf("beta"), storage.listKeys())
            }
        }
    }

    @Test
    fun GIVEN_plain_extension_WHEN_saving_and_overwriting_THEN_no_temp_files_remain(): TestResult {
        return runTest {
            withTempFolder { folder ->
                val storage = createStringStorage(folder = folder, extension = "json")

                storage.save("config", """{"version":1}""")
                storage.save("config", """{"version":2}""")

                assertEquals("""{"version":2}""", storage.load("config"))
                val remainingFiles = folder.listFiles().orEmpty().map(File::getName)
                assertEquals(listOf("config.json"), remainingFiles)
            }
        }
    }

    @Test
    fun GIVEN_unrelated_files_subdirectories_and_empty_files_WHEN_listing_and_loading_THEN_ignored(): TestResult {
        return runTest {
            withTempFolder { folder ->
                val storage = FileKrateDirectoryStorage(
                    folder = folder,
                    extension = ".yml",
                    keyToFileName = { key: Int -> key.toString() },
                    fileNameToKey = { fileName -> fileName.toIntOrNull() },
                    encode = { value: Int -> value.toString() },
                    decode = { raw -> raw.trim().toIntOrNull() }
                )

                storage.save(1, 100)
                File(folder, "notes.txt").writeText("ignored")
                File(folder, "not-an-int.yml").writeText("123")
                File(folder, "2.yml").writeText("")
                File(folder, "3.yml").writeText("corrupted")
                File(folder, "4.yml").mkdirs()

                assertEquals(setOf(1, 2, 3), storage.listKeys())
                assertEquals(100, storage.load(1))
                assertNull(storage.load(2))
                assertNull(storage.load(3))
                assertNull(storage.load(4))
                assertFalse(storage.delete(4))
            }
        }
    }

    @Test
    fun GIVEN_path_traversal_keys_WHEN_accessed_THEN_files_outside_folder_are_untouched(): TestResult {
        return runTest {
            withTempFolder { parent ->
                val outsideFile = File(parent, "escape.yml")
                outsideFile.writeText("secret")
                val storageFolder = File(parent, "entries").apply { mkdirs() }
                val storage = createStringStorage(folder = storageFolder, extension = ".yml")

                val maliciousKeys = listOf(
                    "../escape",
                    "..\\escape",
                    "sub/escape",
                    "..",
                    ".",
                    "",
                    "   "
                )

                maliciousKeys.forEach { key ->
                    assertNull(storage.load(key))
                    storage.save(key, "overwritten")
                    assertFalse(storage.delete(key))
                }

                assertTrue(outsideFile.exists())
                assertEquals("secret", outsideFile.readText())
                assertTrue(storageFolder.listFiles().orEmpty().isEmpty())
            }
        }
    }

    @Test
    fun GIVEN_non_existent_folder_WHEN_listKeys_and_save_called_THEN_creates_folder_on_save(): TestResult {
        return runTest {
            withTempFolder { parent ->
                val nestedFolder = File(parent, "deep/nested/store")
                val storage = createStringStorage(folder = nestedFolder, extension = "json")

                assertTrue(storage.listKeys().isEmpty())

                storage.save("entry", "payload")

                assertTrue(nestedFolder.isDirectory)
                assertEquals("payload", storage.load("entry"))
            }
        }
    }

    @Test
    fun GIVEN_stateless_directory_with_file_storage_WHEN_restarted_THEN_persisted_entries_survive(): TestResult {
        return runTest {
            withTempFolder { folder ->
                val storage = createIntStorage(folder = folder)

                val firstDirectory = DefaultKrateDirectory(storage = storage, factory = { 0 })
                firstDirectory.save("player-a", 10)
                firstDirectory.update("player-b") { current -> current + 25 }
                firstDirectory.krateOf("player-c").save(50)
                assertEquals(0, firstDirectory.keyedLock.activeLockCount)

                val restartedDirectory = DefaultKrateDirectory(storage = storage, factory = { 0 })
                val loaded = restartedDirectory.loadAll()

                assertEquals(
                    mapOf("player-a" to 10, "player-b" to 25, "player-c" to 50),
                    loaded
                )
                assertTrue(restartedDirectory.delete("player-a"))
                assertEquals(setOf("player-b", "player-c"), restartedDirectory.keys())
                assertEquals(0, restartedDirectory.keyedLock.activeLockCount)
            }
        }
    }

    @Test
    fun GIVEN_state_flow_directory_with_file_storage_WHEN_restarted_THEN_flow_and_disk_stay_in_sync(): TestResult {
        return runTest {
            withTempFolder { folder ->
                val storage = createIntStorage(folder = folder)

                val firstBase = DefaultKrateDirectory(storage = storage, factory = { 0 })
                val firstDirectory = firstBase.asStateFlowKrateDirectory()
                firstDirectory.save("player-a", 10)
                firstDirectory.update("player-b") { current -> current + 25 }
                firstDirectory.evict("player-a")
                assertEquals(mapOf("player-b" to 25), firstDirectory.entriesFlow.value)
                assertEquals(0, firstBase.keyedLock.activeLockCount)

                val restartedBase = DefaultKrateDirectory(storage = storage, factory = { 0 })
                val restartedDirectory = restartedBase.asStateFlowKrateDirectory()
                val loaded = restartedDirectory.loadAll()

                assertEquals(mapOf("player-a" to 10, "player-b" to 25), loaded)
                assertEquals(loaded, restartedDirectory.entriesFlow.value)

                assertTrue(restartedDirectory.delete("player-a"))
                assertEquals(mapOf("player-b" to 25), restartedDirectory.entriesFlow.value)
                assertEquals(setOf("player-b"), restartedDirectory.keys())
                assertEquals(0, restartedBase.keyedLock.activeLockCount)
            }
        }
    }

    private fun createStringStorage(folder: File, extension: String): FileKrateDirectoryStorage<String, String> {
        return FileKrateDirectoryStorage(
            folder = folder,
            extension = extension,
            keyToFileName = { key -> key },
            fileNameToKey = { fileName -> fileName },
            encode = { value -> value },
            decode = { raw -> raw }
        )
    }

    private fun createIntStorage(folder: File): FileKrateDirectoryStorage<String, Int> {
        return FileKrateDirectoryStorage(
            folder = folder,
            extension = ".json",
            keyToFileName = { key -> key },
            fileNameToKey = { name -> name },
            encode = { value -> value.toString() },
            decode = { raw -> raw.toIntOrNull() }
        )
    }

    private suspend fun withTempFolder(block: suspend (File) -> Unit) {
        val tempDir = Files.createTempDirectory("kstorage-directory-test").toFile()
        try {
            block(tempDir)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
