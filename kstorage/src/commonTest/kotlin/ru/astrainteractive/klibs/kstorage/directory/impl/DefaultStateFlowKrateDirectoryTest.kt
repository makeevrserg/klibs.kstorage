package ru.astrainteractive.klibs.kstorage.directory.impl

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import ru.astrainteractive.klibs.kstorage.directory.KrateDirectoryStorage
import ru.astrainteractive.klibs.kstorage.directory.asStateFlowKrateDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

internal class DefaultStateFlowKrateDirectoryTest {
    @Test
    fun GIVEN_empty_storage_WHEN_get_missing_key_THEN_returns_null_without_polluting_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { DEFAULT_VALUE })
                .asStateFlowKrateDirectory()

            val loaded = directory.get("missing")

            assertNull(loaded)
            assertTrue(directory.entriesFlow.value.isEmpty())
            assertTrue(directory.keys().isEmpty())
        }
    }

    @Test
    fun GIVEN_empty_storage_WHEN_getOrDefault_called_THEN_returns_factory_value_and_updates_entries_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, String>()
            val directory = DefaultKrateDirectory(
                storage = storage,
                factory = { key -> "default-$key" }
            ).asStateFlowKrateDirectory()

            val value = directory.getOrDefault("alpha")

            assertEquals("default-alpha", value)
            assertEquals(mapOf("alpha" to "default-alpha"), directory.entriesFlow.value)
        }
    }

    @Test
    fun GIVEN_directory_WHEN_save_and_update_called_THEN_persists_to_storage_and_updates_entries_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
                .asStateFlowKrateDirectory()

            directory.save("score", 10)
            assertEquals(10, storage.load("score"))
            assertEquals(mapOf("score" to 10), directory.entriesFlow.value)

            val updated = directory.update("score") { current -> current + 5 }

            assertEquals(15, updated)
            assertEquals(15, storage.load("score"))
            assertEquals(mapOf("score" to 15), directory.entriesFlow.value)
            assertEquals(setOf("score"), directory.keys())
        }
    }

    @Test
    fun GIVEN_directory_WHEN_krateOf_mutated_THEN_syncs_storage_and_entries_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { DEFAULT_VALUE })
                .asStateFlowKrateDirectory()

            val krate = directory.krateOf("player-1")

            assertEquals(DEFAULT_VALUE, krate.getValue())
            assertEquals(mapOf("player-1" to DEFAULT_VALUE), directory.entriesFlow.value)

            krate.save(99)
            assertEquals(99, storage.load("player-1"))
            assertEquals(mapOf("player-1" to 99), directory.entriesFlow.value)

            krate.save { current -> current + 1 }
            assertEquals(100, storage.load("player-1"))
            assertEquals(mapOf("player-1" to 100), directory.entriesFlow.value)

            val savedValue = krate.saveAndGet { current -> current + 5 }
            assertEquals(105, savedValue)
            assertEquals(105, storage.load("player-1"))
            assertEquals(mapOf("player-1" to 105), directory.entriesFlow.value)

            krate.reset()
            assertEquals(DEFAULT_VALUE, storage.load("player-1"))
            assertEquals(mapOf("player-1" to DEFAULT_VALUE), directory.entriesFlow.value)

            krate.save(12)
            val resetValue = krate.resetAndGet()
            assertEquals(DEFAULT_VALUE, resetValue)
            assertEquals(DEFAULT_VALUE, storage.load("player-1"))
            assertEquals(mapOf("player-1" to DEFAULT_VALUE), directory.entriesFlow.value)
        }
    }

    @Test
    fun GIVEN_saved_entry_WHEN_delete_called_twice_THEN_removes_from_storage_and_entries_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
                .asStateFlowKrateDirectory()
            directory.save("home", 7)

            val firstDelete = directory.delete("home")
            val secondDelete = directory.delete("home")

            assertTrue(firstDelete)
            assertFalse(secondDelete)
            assertNull(storage.load("home"))
            assertNull(directory.get("home"))
            assertFalse("home" in directory.entriesFlow.value)
        }
    }

    @Test
    fun GIVEN_populated_storage_WHEN_loadAll_called_THEN_replaces_entries_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage(initialEntries = mapOf("a" to 1, "b" to 2))
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
                .asStateFlowKrateDirectory()

            directory.getOrDefault("stale")
            assertEquals(mapOf("stale" to 0), directory.entriesFlow.value)

            val loaded = directory.loadAll()

            assertEquals(mapOf("a" to 1, "b" to 2), loaded)
            assertEquals(mapOf("a" to 1, "b" to 2), directory.entriesFlow.value)
        }
    }

    @Test
    fun GIVEN_cached_entries_WHEN_evicted_or_cleared_THEN_storage_remains_intact(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
                .asStateFlowKrateDirectory()
            directory.save("a", 1)
            directory.save("b", 2)

            directory.evict("a")
            assertEquals(mapOf("b" to 2), directory.entriesFlow.value)
            assertEquals(1, storage.load("a"))

            directory.clearCache()
            assertTrue(directory.entriesFlow.value.isEmpty())
            assertEquals(1, storage.load("a"))
            assertEquals(2, storage.load("b"))

            assertEquals(1, directory.get("a"))
            assertEquals(mapOf("a" to 1), directory.entriesFlow.value)
        }
    }

    @Test
    fun GIVEN_externally_deleted_key_WHEN_get_called_THEN_removes_stale_entry_from_entries_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
                .asStateFlowKrateDirectory()
            directory.save("temp", 77)
            assertEquals(mapOf("temp" to 77), directory.entriesFlow.value)

            storage.delete("temp")
            assertNull(directory.get("temp"))
            assertFalse("temp" in directory.entriesFlow.value)
        }
    }

    @Test
    fun GIVEN_same_key_WHEN_concurrent_updates_and_delete_run_THEN_storage_and_entries_flow_stay_in_sync(): TestResult {
        return runTest {
            val storage = DelayingStorage(initialEntries = mapOf("counter" to 0))
            val baseDirectory = DefaultKrateDirectory(storage = storage, factory = { 0 })
            val stateFlowDirectory = DefaultStateFlowKrateDirectory(delegate = baseDirectory)
            val totalUpdates = 40

            coroutineScope {
                (1..totalUpdates).map {
                    async {
                        stateFlowDirectory.update("counter") { current ->
                            delay(1.milliseconds)
                            current + 1
                        }
                    }
                }.awaitAll()
            }

            assertEquals(totalUpdates, storage.load("counter"))
            assertEquals(totalUpdates, stateFlowDirectory.entriesFlow.value["counter"])

            val updateStarted = CompletableDeferred<Unit>()
            val allowUpdateFinish = CompletableDeferred<Unit>()

            coroutineScope {
                val updateDeferred = async {
                    stateFlowDirectory.update("counter") { current ->
                        updateStarted.complete(Unit)
                        allowUpdateFinish.await()
                        current + 1
                    }
                }
                updateStarted.await()
                val deleteDeferred = async { stateFlowDirectory.delete("counter") }
                allowUpdateFinish.complete(Unit)

                assertEquals(totalUpdates + 1, updateDeferred.await())
                assertTrue(deleteDeferred.await())
            }

            assertNull(storage.load("counter"))
            assertFalse("counter" in stateFlowDirectory.entriesFlow.value)
            assertEquals(0, stateFlowDirectory.keyedLock.activeLockCount)
            assertEquals(0, baseDirectory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_state_flow_directory_WHEN_wrapping_default_THEN_shares_lock_and_allows_reentry(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage(initialEntries = mapOf("reentrant" to 10))
            val baseDirectory = DefaultKrateDirectory(storage = storage, factory = { 0 })
            val stateFlowDirectory = DefaultStateFlowKrateDirectory(delegate = baseDirectory)

            assertSame(baseDirectory.keyedLock, stateFlowDirectory.keyedLock)

            val updated = stateFlowDirectory.update("reentrant") { current ->
                assertEquals(10, stateFlowDirectory.get("reentrant"))
                assertEquals(10, baseDirectory.get("reentrant"))
                current + 7
            }

            assertEquals(17, updated)
            assertEquals(17, storage.load("reentrant"))
            assertEquals(mapOf("reentrant" to 17), stateFlowDirectory.entriesFlow.value)
            assertEquals(0, stateFlowDirectory.keyedLock.activeLockCount)
            assertEquals(0, baseDirectory.keyedLock.activeLockCount)
        }
    }

    private class DelayingStorage<K, V>(
        initialEntries: Map<K, V>
    ) : KrateDirectoryStorage<K, V> {
        private val mutex = Mutex()
        private val entries = initialEntries.toMutableMap()

        override suspend fun listKeys(): Set<K> {
            return mutex.withLock { entries.keys.toSet() }
        }

        override suspend fun load(key: K): V? {
            delay(1.milliseconds)
            return mutex.withLock { entries[key] }
        }

        override suspend fun save(key: K, value: V) {
            delay(1.milliseconds)
            mutex.withLock { entries[key] = value }
        }

        override suspend fun delete(key: K): Boolean {
            return mutex.withLock { entries.remove(key) != null }
        }
    }

    companion object {
        private const val DEFAULT_VALUE = 42
    }
}
