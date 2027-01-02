package ru.astrainteractive.klibs.kstorage.internal.lock

interface KeyedSuspendLockOwner {
    val keyedLock: KeyedSuspendLock

    class Reusable(instance: Any) : KeyedSuspendLockOwner {
        override val keyedLock: KeyedSuspendLock =
            (instance as? KeyedSuspendLockOwner)?.keyedLock ?: KeyedSuspendLock()
    }

    class Default : KeyedSuspendLockOwner {
        override val keyedLock: KeyedSuspendLock = KeyedSuspendLock()
    }
}
