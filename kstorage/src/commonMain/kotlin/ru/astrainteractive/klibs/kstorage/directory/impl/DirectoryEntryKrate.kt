package ru.astrainteractive.klibs.kstorage.directory.impl

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.astrainteractive.klibs.kstorage.directory.KrateDirectoryStorage
import ru.astrainteractive.klibs.kstorage.internal.lock.LockOwner
import ru.astrainteractive.klibs.kstorage.suspend.SuspendMutableKrate

internal class DirectoryEntryKrate<K, V>(
    private val key: K,
    private val storage: KrateDirectoryStorage<K, V>,
    private val factory: (K) -> V,
    private val entriesFlow: MutableStateFlow<Map<K, V>>,
    private val onDeleteEntry: suspend (K, DirectoryEntryKrate<K, V>) -> Unit,
    lockOwner: LockOwner = LockOwner.Default()
) : SuspendMutableKrate<V>, LockOwner by lockOwner {
    private val mutex = Mutex()
    private var hasTouchedStorage = false

    override suspend fun getValue(): V {
        return mutex.withLock {
            hasTouchedStorage = true
            val value = storage.load(key) ?: factory(key)
            entriesFlow.update { current -> current + (key to value) }
            value
        }
    }

    override suspend fun save(value: V) {
        mutex.withLock {
            hasTouchedStorage = true
            storage.save(key, value)
            entriesFlow.update { current -> current + (key to value) }
        }
    }

    override suspend fun save(block: suspend (V) -> V) {
        mutex.withLock {
            hasTouchedStorage = true
            val oldValue = storage.load(key) ?: factory(key)
            val newValue = block(oldValue)
            storage.save(key, newValue)
            entriesFlow.update { current -> current + (key to newValue) }
        }
    }

    override suspend fun saveAndGet(block: suspend (V) -> V): V {
        return mutex.withLock {
            hasTouchedStorage = true
            val oldValue = storage.load(key) ?: factory(key)
            val newValue = block(oldValue)
            storage.save(key, newValue)
            entriesFlow.update { current -> current + (key to newValue) }
            newValue
        }
    }

    override suspend fun reset() {
        mutex.withLock {
            hasTouchedStorage = true
            val defaultValue = factory(key)
            storage.save(key, defaultValue)
            entriesFlow.update { current -> current + (key to defaultValue) }
        }
    }

    override suspend fun resetAndGet(): V {
        return mutex.withLock {
            hasTouchedStorage = true
            val defaultValue = factory(key)
            storage.save(key, defaultValue)
            entriesFlow.update { current -> current + (key to defaultValue) }
            defaultValue
        }
    }

    suspend fun loadOrNull(): V? {
        return mutex.withLock {
            loadOrNullLocked()
        }
    }

    suspend fun recordLoaded(loaded: V): V? {
        return mutex.withLock {
            if (hasTouchedStorage) {
                loadOrNullLocked()
            } else {
                hasTouchedStorage = true
                entriesFlow.update { current -> current + (key to loaded) }
                loaded
            }
        }
    }

    suspend fun loadValueForSnapshot(): V? {
        return mutex.withLock {
            hasTouchedStorage = true
            storage.load(key)
        }
    }

    suspend fun delete(): Boolean {
        return mutex.withLock {
            hasTouchedStorage = true
            val deleted = storage.delete(key)
            onDeleteEntry(key, this)
            deleted
        }
    }

    private suspend fun loadOrNullLocked(): V? {
        hasTouchedStorage = true
        val loaded = storage.load(key)
        if (loaded != null) {
            entriesFlow.update { current -> current + (key to loaded) }
        } else {
            entriesFlow.update { current -> if (key in current) current - key else current }
        }
        return loaded
    }
}
