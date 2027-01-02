package ru.astrainteractive.klibs.kstorage.directory.impl

import ru.astrainteractive.klibs.kstorage.directory.KrateDirectoryStorage
import ru.astrainteractive.klibs.kstorage.internal.lock.LockOwner

/**
 * Thread-safe multiplatform in-memory [KrateDirectoryStorage] guarded by [LockOwner].
 */
class InMemoryKrateDirectoryStorage<K, V>(
    initialEntries: Map<K, V> = emptyMap(),
    lockOwner: LockOwner = LockOwner.Default()
) : KrateDirectoryStorage<K, V>, LockOwner by lockOwner {
    private val entries = initialEntries.toMutableMap()

    override suspend fun listKeys(): Set<K> {
        return lock.withSuspendLock { entries.keys.toSet() }
    }

    override suspend fun load(key: K): V? {
        return lock.withSuspendLock { entries[key] }
    }

    override suspend fun save(key: K, value: V) {
        lock.withSuspendLock { entries[key] = value }
    }

    override suspend fun delete(key: K): Boolean {
        return lock.withSuspendLock { entries.remove(key) != null }
    }
}
