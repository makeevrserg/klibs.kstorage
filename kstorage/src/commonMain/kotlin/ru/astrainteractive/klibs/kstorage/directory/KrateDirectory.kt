package ru.astrainteractive.klibs.kstorage.directory

import ru.astrainteractive.klibs.kstorage.suspend.SuspendMutableKrate

/**
 * Reactive keyed directory managing per-key [SuspendMutableKrate] instances backed by [KrateDirectoryStorage].
 */
interface KrateDirectory<K, V> : ReadOnlyKrateDirectory<K, V> {
    /**
     * Returns the per-key [SuspendMutableKrate] for [key], creating and caching it on first access.
     */
    suspend fun krateOf(key: K): SuspendMutableKrate<V>

    /**
     * Persists [value] under [key] and updates [entriesFlow].
     */
    suspend fun save(key: K, value: V)

    /**
     * Atomically loads the current value (or default) for [key], transforms it with [block],
     * persists the result, updates [entriesFlow], and returns the updated value.
     */
    suspend fun update(key: K, block: suspend (V) -> V): V

    /**
     * Deletes [key] from backing storage, evicts its cached krate, and removes it from [entriesFlow].
     *
     * @return `true` if an entry existed in storage and was removed, `false` otherwise.
     */
    suspend fun delete(key: K): Boolean

    /**
     * Drops [key] from the in-memory krate cache and [entriesFlow] without modifying backing storage.
     */
    suspend fun evict(key: K)

    /**
     * Clears the in-memory krate cache and resets [entriesFlow] to an empty map without modifying backing storage.
     */
    suspend fun clearCache()
}
