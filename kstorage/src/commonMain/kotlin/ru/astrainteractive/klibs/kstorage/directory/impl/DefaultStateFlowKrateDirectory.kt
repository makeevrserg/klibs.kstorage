package ru.astrainteractive.klibs.kstorage.directory.impl

import kotlinx.coroutines.flow.StateFlow
import ru.astrainteractive.klibs.kstorage.directory.KrateDirectory
import ru.astrainteractive.klibs.kstorage.directory.StateFlowKrateDirectory
import ru.astrainteractive.klibs.kstorage.internal.lock.KeyedSuspendLockOwner
import ru.astrainteractive.klibs.kstorage.suspend.SuspendMutableKrate

/**
 * Default [StateFlowKrateDirectory] decorator over a [KrateDirectory] that keeps an in-memory
 * [entriesFlow] synchronized with every operation performed through this wrapper.
 */
class DefaultStateFlowKrateDirectory<K, V>(
    private val delegate: KrateDirectory<K, V>,
    keyedLockOwner: KeyedSuspendLockOwner = KeyedSuspendLockOwner.Reusable(delegate)
) : StateFlowKrateDirectory<K, V>, KeyedSuspendLockOwner by keyedLockOwner {
    private val cache = DirectoryEntriesCache<K, V>()
    override val entriesFlow: StateFlow<Map<K, V>> = cache.entriesFlow

    override suspend fun keys(): Set<K> {
        return delegate.keys()
    }

    override suspend fun get(key: K): V? {
        return keyedLock.withKeyLock(key) {
            val loaded = delegate.get(key)
            if (loaded != null) {
                cache.put(key = key, value = loaded)
            } else {
                cache.remove(key = key)
            }
            loaded
        }
    }

    override suspend fun getOrDefault(key: K): V {
        return keyedLock.withKeyLock(key) {
            val value = delegate.getOrDefault(key)
            cache.put(key = key, value = value)
            value
        }
    }

    override fun krateOf(key: K): SuspendMutableKrate<V> {
        return StateFlowDirectoryEntryKrate(
            key = key,
            delegate = delegate.krateOf(key),
            keyedLock = keyedLock,
            cache = cache
        )
    }

    override suspend fun save(key: K, value: V) {
        keyedLock.withKeyLock(key) {
            delegate.save(key, value)
            cache.put(key = key, value = value)
        }
    }

    override suspend fun update(key: K, block: suspend (V) -> V): V {
        return keyedLock.withKeyLock(key) {
            val updated = delegate.update(key, block)
            cache.put(key = key, value = updated)
            updated
        }
    }

    override suspend fun delete(key: K): Boolean {
        return keyedLock.withKeyLock(key) {
            val deleted = delegate.delete(key)
            cache.remove(key = key)
            deleted
        }
    }

    override suspend fun loadAll(): Map<K, V> {
        val snapshot = delegate.loadAll()
        cache.replaceAll(snapshot)
        return snapshot
    }

    override suspend fun evict(key: K) {
        keyedLock.withKeyLock(key) {
            cache.remove(key = key)
        }
    }

    override suspend fun clearCache() {
        cache.clear()
    }
}
