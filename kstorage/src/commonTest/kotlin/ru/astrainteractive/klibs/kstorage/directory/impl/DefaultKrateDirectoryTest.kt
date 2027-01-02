package ru.astrainteractive.klibs.kstorage.directory.impl

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import ru.astrainteractive.klibs.kstorage.directory.KrateDirectoryStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

internal class DefaultKrateDirectoryTest {
    @Test
    fun GIVEN_empty_storage_WHEN_get_missing_key_THEN_returns_null_and_retains_zero_locks(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { DEFAULT_VALUE })

            val loaded = directory.get("missing")

            assertNull(loaded)
            assertTrue(directory.keys().isEmpty())
            assertEquals(0, directory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_populated_storage_WHEN_get_existing_key_THEN_returns_value_and_retains_zero_locks(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage(initialEntries = mapOf("alpha" to 123))
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })

            val loaded = directory.get("alpha")

            assertEquals(123, loaded)
            assertEquals(0, directory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_empty_storage_WHEN_getOrDefault_called_THEN_returns_factory_value_without_persisting(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, String>()
            val directory = DefaultKrateDirectory(
                storage = storage,
                factory = { key -> "default-$key" }
            )

            val value = directory.getOrDefault("alpha")

            assertEquals("default-alpha", value)
            assertNull(storage.load("alpha"))
            assertEquals(0, directory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_directory_WHEN_save_and_update_called_THEN_persists_to_storage_and_retains_zero_locks(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })

            directory.save("score", 10)
            assertEquals(10, storage.load("score"))

            val updated = directory.update("score") { current -> current + 5 }

            assertEquals(15, updated)
            assertEquals(15, storage.load("score"))
            assertEquals(setOf("score"), directory.keys())
            assertEquals(0, directory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_directory_WHEN_krateOf_called_repeatedly_THEN_shares_per_key_lock_and_retains_zero_locks(): TestResult {
        return runTest {
            val storage = DelayingStorage<String, Int>(initialEntries = emptyMap())
            val directory = DefaultKrateDirectory(storage = storage, factory = { DEFAULT_VALUE })

            val first = directory.krateOf("player-1")
            val second = directory.krateOf("player-1")

            assertEquals(DEFAULT_VALUE, first.getValue())
            first.save(0)

            val updatesPerView = 20
            coroutineScope {
                val firstJobs = (1..updatesPerView).map {
                    async {
                        first.save { current ->
                            delay(1.milliseconds)
                            current + 1
                        }
                    }
                }
                val secondJobs = (1..updatesPerView).map {
                    async {
                        second.saveAndGet { current ->
                            delay(1.milliseconds)
                            current + 1
                        }
                    }
                }
                firstJobs.awaitAll()
                secondJobs.awaitAll()
            }

            assertEquals(updatesPerView * 2, storage.load("player-1"))
            assertEquals(updatesPerView * 2, second.getValue())

            first.reset()
            assertEquals(DEFAULT_VALUE, storage.load("player-1"))

            second.save(99)
            val resetValue = first.resetAndGet()
            assertEquals(DEFAULT_VALUE, resetValue)
            assertEquals(DEFAULT_VALUE, storage.load("player-1"))
            assertEquals(0, directory.keyedLock.activeLockCount)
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
            assertEquals(0, directory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_populated_storage_WHEN_loadAll_called_THEN_respects_max_concurrency_and_retains_zero_locks(): TestResult {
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
            assertEquals(maxConcurrency, storage.peakActiveLoads)
            assertEquals(0, directory.keyedLock.activeLockCount)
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
            assertEquals(0, directory.keyedLock.activeLockCount)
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
            assertEquals(0, directory.keyedLock.activeLockCount)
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

            assertEquals("value-a", storage.load("key-a"))
            assertEquals("value-b", storage.load("key-b"))
            assertEquals(0, directory.keyedLock.activeLockCount)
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
            assertEquals(0, directory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_failing_storage_WHEN_operation_throws_THEN_lock_is_released_and_retains_zero_locks(): TestResult {
        return runTest {
            val storage = FailingStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })

            storage.failNextSave = true
            assertFailsWith<IllegalStateException> {
                directory.save("broken", 10)
            }
            assertEquals(0, directory.keyedLock.activeLockCount)

            storage.failNextLoad = true
            assertFailsWith<IllegalStateException> {
                directory.get("broken")
            }
            assertEquals(0, directory.keyedLock.activeLockCount)

            directory.save("broken", 20)
            assertEquals(20, directory.get("broken"))
            assertEquals(0, directory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_in_flight_operations_WHEN_cancelled_THEN_locks_are_released(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage<String, Int>()
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })
            val holderEntered = CompletableDeferred<Unit>()

            val holderJob = launch {
                directory.update("cancel-key") {
                    holderEntered.complete(Unit)
                    CompletableDeferred<Int>().await()
                }
            }
            holderEntered.await()
            assertEquals(1, directory.keyedLock.activeLockCount)

            val waiterJob = launch {
                directory.save("cancel-key", 99)
            }
            delay(1.milliseconds)

            waiterJob.cancel()
            waiterJob.join()
            assertEquals(1, directory.keyedLock.activeLockCount)

            holderJob.cancel()
            holderJob.join()
            assertEquals(0, directory.keyedLock.activeLockCount)

            directory.save("cancel-key", 42)
            assertEquals(42, directory.get("cancel-key"))
            assertEquals(0, directory.keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_directory_WHEN_get_is_called_inside_update_THEN_reenters_without_deadlock(): TestResult {
        return runTest {
            val storage = InMemoryKrateDirectoryStorage(initialEntries = mapOf("reentrant" to 10))
            val directory = DefaultKrateDirectory(storage = storage, factory = { 0 })

            val updated = directory.update("reentrant") { current ->
                val nestedLoaded = directory.get("reentrant")
                assertEquals(10, nestedLoaded)
                current + 5
            }

            assertEquals(15, updated)
            assertEquals(15, directory.get("reentrant"))
            assertEquals(0, directory.keyedLock.activeLockCount)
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

    private class FailingStorage<K, V> : KrateDirectoryStorage<K, V> {
        private val delegate = InMemoryKrateDirectoryStorage<K, V>()
        var failNextLoad = false
        var failNextSave = false

        override suspend fun listKeys(): Set<K> {
            return delegate.listKeys()
        }

        override suspend fun load(key: K): V? {
            if (failNextLoad) {
                failNextLoad = false
                error("Simulated load failure")
            }
            return delegate.load(key)
        }

        override suspend fun save(key: K, value: V) {
            if (failNextSave) {
                failNextSave = false
                error("Simulated save failure")
            }
            delegate.save(key, value)
        }

        override suspend fun delete(key: K): Boolean {
            return delegate.delete(key)
        }
    }

    companion object {
        private const val DEFAULT_VALUE = 42
    }
}
