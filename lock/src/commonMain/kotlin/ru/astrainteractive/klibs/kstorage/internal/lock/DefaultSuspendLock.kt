package ru.astrainteractive.klibs.kstorage.internal.lock

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

internal class DefaultSuspendLock : SuspendLock {
    private val mutex = Mutex()
    private val contextKey = object : CoroutineContext.Key<ReentrantElement> {}

    override val isLocked: Boolean
        get() = mutex.isLocked

    override suspend fun <T> withSuspendLock(block: suspend () -> T): T {
        if (currentCoroutineContext()[contextKey] != null) {
            return block()
        }
        return mutex.withLock {
            withContext(ReentrantElement(contextKey)) {
                block()
            }
        }
    }

    private class ReentrantElement(
        override val key: CoroutineContext.Key<*>
    ) : CoroutineContext.Element
}
