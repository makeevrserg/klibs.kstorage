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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

internal class DefaultKrateDirectoryTest {
    @Test
    fun GIVEN_empty_storage_WHEN_get_missing_key_THEN_returns_null_without_polluting_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { DEFAULT_VALUE })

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
            )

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
    fun GIVEN_directory_WHEN_krateOf_called_repeatedly_THEN_returns_same_instance_and_syncs_entries_flow(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { DEFAULT_VALUE })

            val first = directory.krateOf("player-1")
            val second = directory.krateOf("player-1")
            assertSame(first, second)

            first.save(99)
            assertEquals(99, storage.load("player-1"))
            assertEquals(mapOf("player-1" to 99), directory.entriesFlow.value)

            val resetValue = first.resetAndGet()
            assertEquals(DEFAULT_VALUE, resetValue)
            assertEquals(DEFAULT_VALUE, storage.load("player-1"))
            assertEquals(mapOf("player-1" to DEFAULT_VALUE), directory.entriesFlow.value)
        }
    }

    @Test
    fun GIVEN_saved_entry_WHEN_delete_called_twice_THEN_removes_entry_and_returns_true_then_false(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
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
    fun GIVEN_populated_storage_WHEN_loadAll_called_THEN_respects_max_concurrency_and_updates_flow(): TestResult {
        return runTest {
            val entries = (1..10).associate { index -> "key-$index" to index * 10 }
            val storage = ConcurrencyTrackingStorage(initialEntries = entries)
            val maxConcurrency = 3
            val directory = DefaultKrateDirectory(
                storage = storage,
                factory = { 0 },
                maxConcurrency = maxConcurrency
            )

            val loaded = directory.loadAll()

            assertEquals(entries, loaded)
            assertEquals(entries, directory.entriesFlow.value)
            assertEquals(maxConcurrency, storage.peakActiveLoads)
        }
    }

    @Test
    fun GIVEN_non_positive_max_concurrency_WHEN_loadAll_called_THEN_coerces_to_one_without_crashing(): TestResult {
        return runTest {
            val entries = mapOf("a" to 1, "b" to 2, "c" to 3)
            val storage = ConcurrencyTrackingStorage(initialEntries = entries)
            val directory = DefaultKrateDirectory(
                storage = storage,
                factory = { 0 },
                maxConcurrency = 0
            )

            val loaded = directory.loadAll()

            assertEquals(entries, loaded)
            assertEquals(1, storage.peakActiveLoads)
        }
    }

    @Test
    fun GIVEN_cached_entries_WHEN_evict_and_clearCache_called_THEN_clears_flow_without_deleting_storage(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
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
    fun GIVEN_same_key_WHEN_concurrent_updates_run_THEN_all_increments_are_preserved(): TestResult {
        return runTest {
            val storage = DelayingStorage(initialEntries = mapOf("counter" to 0))
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
            val totalUpdates = 40

            coroutineScope {
                (1..totalUpdates).map {
                    async {
                        directory.update("counter") { current ->
                            delay(1.milliseconds)
                            current + 1
                        }
                    }
                }.awaitAll()
            }

            assertEquals(totalUpdates, storage.load("counter"))
            assertEquals(totalUpdates, directory.entriesFlow.value["counter"])
        }
    }

    @Test
    fun GIVEN_different_keys_WHEN_concurrent_updates_run_THEN_execute_independently(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, String>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { "" })
            val keyAEntered = CompletableDeferred<Unit>()
            val keyBEntered = CompletableDeferred<Unit>()

            coroutineScope {
                val first = async {
                    directory.update("key-a") {
                        keyAEntered.complete(Unit)
                        keyBEntered.await()
                        "value-a"
                    }
                }
                val second = async {
                    directory.update("key-b") {
                        keyBEntered.complete(Unit)
                        keyAEntered.await()
                        "value-b"
                    }
                }
                assertEquals("value-a", first.await())
                assertEquals("value-b", second.await())
            }

            assertEquals(
                mapOf("key-a" to "value-a", "key-b" to "value-b"),
                directory.entriesFlow.value
            )
        }
    }

    @Test
    fun GIVEN_in_flight_update_WHEN_delete_called_on_same_key_THEN_serializes_without_deadlock(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
            directory.save("shared", 1)

            val updateStarted = CompletableDeferred<Unit>()
            val allowUpdateFinish = CompletableDeferred<Unit>()

            coroutineScope {
                val updateDeferred = async {
                    directory.update("shared") { current ->
                        updateStarted.complete(Unit)
                        allowUpdateFinish.await()
                        current + 1
                    }
                }
                updateStarted.await()
                val deleteDeferred = async { directory.delete("shared") }
                allowUpdateFinish.complete(Unit)

                assertEquals(2, updateDeferred.await())
                assertTrue(deleteDeferred.await())
            }

            assertNull(directory.get("shared"))
            assertFalse("shared" in directory.entriesFlow.value)
        }
    }

    private class ConcurrencyTrackingStorage<K, V>(
        initialEntries: Map<K, V>
    ) : KrateDirectoryStorage<K, V> {
        private val mutex = Mutex()
        private val entries = initialEntries.toMutableMap()
        private var activeLoads = 0
        var peakActiveLoads = 0
            private set

        override suspend fun listKeys(): Set<K> {
            return mutex.withLock { entries.keys.toSet() }
        }

        override suspend fun load(key: K): V? {
            mutex.withLock {
                activeLoads += 1
                if (activeLoads > peakActiveLoads) {
                    peakActiveLoads = activeLoads
                }
            }
            delay(10.milliseconds)
            return mutex.withLock {
                activeLoads -= 1
                entries[key]
            }
        }

        override suspend fun save(key: K, value: V) {
            mutex.withLock { entries[key] = value }
        }

        override suspend fun delete(key: K): Boolean {
            return mutex.withLock { entries.remove(key) != null }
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
