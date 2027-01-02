package ru.astrainteractive.klibs.kstorage.directory.impl

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import ru.astrainteractive.klibs.kstorage.directory.KrateDirectory
import ru.astrainteractive.klibs.kstorage.directory.KrateDirectoryStorage
import ru.astrainteractive.klibs.kstorage.internal.lock.LockOwner
import ru.astrainteractive.klibs.kstorage.suspend.SuspendMutableKrate

/**
 * Default [KrateDirectory] with per-key concurrency isolation and bounded parallel [loadAll].
 *
 * @param factory produces the default value for a key when none is stored.
 * @param maxConcurrency upper bound on parallel loads in [loadAll]; values below 1 are coerced to 1.
 */
class DefaultKrateDirectory<K, V>(
    private val storage: KrateDirectoryStorage<K, V>,
    private val factory: (K) -> V,
    maxConcurrency: Int = DEFAULT_MAX_CONCURRENCY,
    lockOwner: LockOwner = LockOwner.Default()
) : KrateDirectory<K, V>, LockOwner by lockOwner {
    private val safeMaxConcurrency = maxConcurrency.coerceAtLeast(1)
    private val _entriesFlow = MutableStateFlow<Map<K, V>>(emptyMap())
    override val entriesFlow: StateFlow<Map<K, V>> = _entriesFlow.asStateFlow()
    private val krates = mutableMapOf<K, DirectoryEntryKrate<K, V>>()

    override suspend fun keys(): Set<K> {
        return storage.listKeys()
    }

    override suspend fun get(key: K): V? {
        val existing = lock.withSuspendLock { krates[key] }
        if (existing != null) {
            return existing.loadOrNull()
        }
        val loaded = storage.load(key) ?: return null
        val lookup = lock.withSuspendLock {
            val current = krates[key]
            if (current != null) {
                EntryLookup(entry = current, existed = true)
            } else {
                val created = DirectoryEntryKrate(
                    key = key,
                    storage = storage,
                    factory = factory,
                    entriesFlow = _entriesFlow,
                    onDeleteEntry = { deletedKey, deletedEntry ->
                        lock.withSuspendLock {
                            if (krates[deletedKey] === deletedEntry) {
                                krates.remove(deletedKey)
                            }
                        }
                        _entriesFlow.update { entries -> entries - deletedKey }
                    }
                )
                krates[key] = created
                EntryLookup(entry = created, existed = false)
            }
        }
        return if (lookup.existed) {
            lookup.entry.loadOrNull()
        } else {
            lookup.entry.recordLoaded(loaded)
        }
    }

    override suspend fun getOrDefault(key: K): V {
        return getOrCreateEntry(key).getValue()
    }

    override suspend fun krateOf(key: K): SuspendMutableKrate<V> {
        return getOrCreateEntry(key)
    }

    override suspend fun save(key: K, value: V) {
        getOrCreateEntry(key).save(value)
    }

    override suspend fun update(key: K, block: suspend (V) -> V): V {
        return getOrCreateEntry(key).saveAndGet(block)
    }

    override suspend fun delete(key: K): Boolean {
        val existing = lock.withSuspendLock { krates[key] }
        if (existing != null) {
            return existing.delete()
        }
        val deleted = storage.delete(key)
        _entriesFlow.update { current -> current - key }
        return deleted
    }

    override suspend fun loadAll(): Map<K, V> {
        val allKeys = storage.listKeys()
        if (allKeys.isEmpty()) {
            _entriesFlow.value = emptyMap()
            return emptyMap()
        }
        val semaphore = Semaphore(safeMaxConcurrency)
        val loadedEntries = coroutineScope {
            allKeys.map { key ->
                async {
                    semaphore.withPermit {
                        val entry = getOrCreateEntry(key)
                        entry.loadValueForSnapshot()?.let { value -> LoadedEntry(key = key, value = value) }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        val snapshot = buildMap(loadedEntries.size) {
            loadedEntries.forEach { loaded ->
                put(loaded.key, loaded.value)
            }
        }
        _entriesFlow.value = snapshot
        return snapshot
    }

    override suspend fun evict(key: K) {
        lock.withSuspendLock { krates.remove(key) }
        _entriesFlow.update { current -> current - key }
    }

    override suspend fun clearCache() {
        lock.withSuspendLock { krates.clear() }
        _entriesFlow.value = emptyMap()
    }

    private suspend fun getOrCreateEntry(key: K): DirectoryEntryKrate<K, V> {
        return lock.withSuspendLock {
            krates.getOrPut(key) {
                DirectoryEntryKrate(
                    key = key,
                    storage = storage,
                    factory = factory,
                    entriesFlow = _entriesFlow,
                    onDeleteEntry = { deletedKey, deletedEntry ->
                        lock.withSuspendLock {
                            if (krates[deletedKey] === deletedEntry) {
                                krates.remove(deletedKey)
                            }
                        }
                        _entriesFlow.update { entries -> entries - deletedKey }
                    }
                )
            }
        }
    }

    private class EntryLookup<K, V>(
        val entry: DirectoryEntryKrate<K, V>,
        val existed: Boolean
    )

    private class LoadedEntry<K, V>(
        val key: K,
        val value: V
    )

    companion object {
        const val DEFAULT_MAX_CONCURRENCY = 8
    }
}
