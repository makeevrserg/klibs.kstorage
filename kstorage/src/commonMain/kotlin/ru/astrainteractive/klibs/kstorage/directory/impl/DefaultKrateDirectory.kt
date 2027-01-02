package ru.astrainteractive.klibs.kstorage.directory.impl

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import ru.astrainteractive.klibs.kstorage.directory.KrateDirectory
import ru.astrainteractive.klibs.kstorage.directory.KrateDirectoryStorage
import ru.astrainteractive.klibs.kstorage.internal.lock.LockOwner
import ru.astrainteractive.klibs.kstorage.suspend.SuspendMutableKrate

/**
 * Stateless [KrateDirectory] with per-key concurrency isolation and bounded parallel [loadAll].
 *
 * No values or per-key krates are retained in memory; per-key locks exist only while an operation
 * for that key is actively running. Wrap with `asStateFlowKrateDirectory()` when an in-memory
 * reactive snapshot is needed.
 *
 * @param factory produces the default value for a key when none is stored.
 * @param maxConcurrency upper bound on parallel loads in [loadAll]; values below 1 are coerced to 1.
 */
class DefaultKrateDirectory<K, V>(
    private val storage: KrateDirectoryStorage<K, V>,
    private val factory: (K) -> V,
    maxConcurrency: Int = 8,
    lockOwner: LockOwner = LockOwner.Default()
) : KrateDirectory<K, V>, LockOwner by lockOwner {
    private val safeMaxConcurrency = maxConcurrency.coerceAtLeast(1)
    internal val keyedMutex = KeyedMutex<K>(lockOwner = this)

    override suspend fun keys(): Set<K> {
        return storage.listKeys()
    }

    override suspend fun get(key: K): V? {
        return keyedMutex.withKeyLock(key) {
            storage.load(key)
        }
    }

    override suspend fun getOrDefault(key: K): V {
        return keyedMutex.withKeyLock(key) {
            storage.load(key) ?: factory(key)
        }
    }

    override fun krateOf(key: K): SuspendMutableKrate<V> {
        return DirectoryEntryKrate(
            key = key,
            storage = storage,
            factory = factory,
            keyedMutex = keyedMutex
        )
    }

    override suspend fun save(key: K, value: V) {
        keyedMutex.withKeyLock(key) {
            storage.save(key, value)
        }
    }

    override suspend fun update(key: K, block: suspend (V) -> V): V {
        return keyedMutex.withKeyLock(key) {
            val oldValue = storage.load(key) ?: factory(key)
            val newValue = block(oldValue)
            storage.save(key, newValue)
            newValue
        }
    }

    override suspend fun delete(key: K): Boolean {
        return keyedMutex.withKeyLock(key) {
            storage.delete(key)
        }
    }

    override suspend fun loadAll(): Map<K, V> {
        val allKeys = storage.listKeys()
        if (allKeys.isEmpty()) return emptyMap()
        val semaphore = Semaphore(safeMaxConcurrency)
        val loadedEntries = coroutineScope {
            allKeys.map { key ->
                async {
                    semaphore.withPermit {
                        get(key)?.let { value -> LoadedEntry(key = key, value = value) }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        return buildMap(loadedEntries.size) {
            loadedEntries.forEach { loaded ->
                put(loaded.key, loaded.value)
            }
        }
    }

    private class LoadedEntry<K, V>(
        val key: K,
        val value: V
    )
}
