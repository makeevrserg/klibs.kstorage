package ru.astrainteractive.klibs.kstorage.directory.impl

import ru.astrainteractive.klibs.kstorage.internal.lock.KeyedSuspendLock
import ru.astrainteractive.klibs.kstorage.suspend.SuspendMutableKrate

internal class StateFlowDirectoryEntryKrate<K, V>(
    private val key: K,
    private val delegate: SuspendMutableKrate<V>,
    private val keyedLock: KeyedSuspendLock,
    private val cache: DirectoryEntriesCache<K, V>
) : SuspendMutableKrate<V> {
    override suspend fun getValue(): V {
        return keyedLock.withKeyLock(key) {
            val value = delegate.getValue()
            cache.put(key = key, value = value)
            value
        }
    }

    override suspend fun save(value: V) {
        keyedLock.withKeyLock(key) {
            delegate.save(value)
            cache.put(key = key, value = value)
        }
    }

    override suspend fun save(block: suspend (V) -> V) {
        keyedLock.withKeyLock(key) {
            val newValue = delegate.saveAndGet(block)
            cache.put(key = key, value = newValue)
        }
    }

    override suspend fun saveAndGet(block: suspend (V) -> V): V {
        return keyedLock.withKeyLock(key) {
            val newValue = delegate.saveAndGet(block)
            cache.put(key = key, value = newValue)
            newValue
        }
    }

    override suspend fun reset() {
        keyedLock.withKeyLock(key) {
            val defaultValue = delegate.resetAndGet()
            cache.put(key = key, value = defaultValue)
        }
    }

    override suspend fun resetAndGet(): V {
        return keyedLock.withKeyLock(key) {
            val defaultValue = delegate.resetAndGet()
            cache.put(key = key, value = defaultValue)
            defaultValue
        }
    }
}
