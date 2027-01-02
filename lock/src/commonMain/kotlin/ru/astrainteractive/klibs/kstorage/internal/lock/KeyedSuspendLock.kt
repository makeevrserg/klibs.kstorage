package ru.astrainteractive.klibs.kstorage.internal.lock

interface KeyedSuspendLock {
    val activeLockCount: Int
    suspend fun <T> withKeyLock(key: Any?, block: suspend () -> T): T
}

fun KeyedSuspendLock(lockOwner: LockOwner = LockOwner.Default()): KeyedSuspendLock {
    return DefaultKeyedSuspendLock(lockOwner = lockOwner)
}
