package ru.astrainteractive.klibs.kstorage.internal.lock

interface SuspendLock {
    val isLocked: Boolean
    suspend fun <T> withSuspendLock(block: suspend () -> T): T
}

fun SuspendLock(): SuspendLock = DefaultSuspendLock()
