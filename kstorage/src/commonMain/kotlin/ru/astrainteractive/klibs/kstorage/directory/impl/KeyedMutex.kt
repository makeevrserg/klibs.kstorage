package ru.astrainteractive.klibs.kstorage.directory.impl

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.astrainteractive.klibs.kstorage.internal.lock.LockOwner

internal class KeyedMutex<K>(
    lockOwner: LockOwner = LockOwner.Default()
) : LockOwner by lockOwner {
    private val locks = mutableMapOf<K, RefCountedMutex>()

    suspend fun <T> withKeyLock(key: K, block: suspend () -> T): T {
        val entry = lock.withLock {
            locks.getOrPut(key) { RefCountedMutex() }.also { ref ->
                ref.activeCount += 1
            }
        }
        return try {
            entry.mutex.withLock {
                block()
            }
        } finally {
            lock.withLock {
                entry.activeCount -= 1
                if (entry.activeCount == 0 && locks[key] === entry) {
                    locks.remove(key)
                }
            }
        }
    }

    fun activeLockCount(): Int {
        return lock.withLock { locks.size }
    }

    private class RefCountedMutex(
        val mutex: Mutex = Mutex(),
        var activeCount: Int = 0
    )
}
