package ru.astrainteractive.klibs.kstorage.internal.lock

internal class DefaultKeyedSuspendLock(
    lockOwner: LockOwner = LockOwner.Default()
) : KeyedSuspendLock, LockOwner by lockOwner {
    private val locks = mutableMapOf<Any?, RefCountedLock>()

    override val activeLockCount: Int
        get() = lock.withLock { locks.size }

    override suspend fun <T> withKeyLock(key: Any?, block: suspend () -> T): T {
        val entry = lock.withLock {
            locks.getOrPut(key) { RefCountedLock() }.also { ref ->
                ref.activeCount += 1
            }
        }
        return try {
            entry.suspendLock.withSuspendLock(block)
        } finally {
            lock.withLock {
                entry.activeCount -= 1
                if (entry.activeCount == 0 && locks[key] === entry) {
                    locks.remove(key)
                }
            }
        }
    }

    private class RefCountedLock(
        val suspendLock: SuspendLock = SuspendLock(),
        var activeCount: Int = 0
    )
}
