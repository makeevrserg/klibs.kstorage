package ru.astrainteractive.klibs.kstorage.directory.impl

import ru.astrainteractive.klibs.kstorage.directory.KrateDirectoryStorage
import ru.astrainteractive.klibs.kstorage.internal.lock.KeyedSuspendLock
import ru.astrainteractive.klibs.kstorage.suspend.SuspendMutableKrate

internal class DirectoryEntryKrate<K, V>(
    private val key: K,
    private val storage: KrateDirectoryStorage<K, V>,
    private val factory: (K) -> V,
    private val keyedLock: KeyedSuspendLock
) : SuspendMutableKrate<V> {
    override suspend fun getValue(): V {
        return keyedLock.withKeyLock(key) {
            storage.load(key) ?: factory(key)
        }
    }

    override suspend fun save(value: V) {
        keyedLock.withKeyLock(key) {
            storage.save(key, value)
        }
    }

    override suspend fun save(block: suspend (V) -> V) {
        keyedLock.withKeyLock(key) {
            val oldValue = storage.load(key) ?: factory(key)
            val newValue = block(oldValue)
            storage.save(key, newValue)
        }
    }

    override suspend fun saveAndGet(block: suspend (V) -> V): V {
        return keyedLock.withKeyLock(key) {
            val oldValue = storage.load(key) ?: factory(key)
            val newValue = block(oldValue)
            storage.save(key, newValue)
            newValue
        }
    }

    override suspend fun reset() {
        keyedLock.withKeyLock(key) {
            val defaultValue = factory(key)
            storage.save(key, defaultValue)
        }
    }

    override suspend fun resetAndGet(): V {
        return keyedLock.withKeyLock(key) {
            val defaultValue = factory(key)
            storage.save(key, defaultValue)
            defaultValue
        }
    }
}
