package ru.astrainteractive.klibs.kstorage.directory

import ru.astrainteractive.klibs.kstorage.suspend.SuspendMutableKrate

/**
 * Stateless keyed directory managing per-key [SuspendMutableKrate] views backed by [KrateDirectoryStorage].
 */
interface KrateDirectory<K, V> {
    /**
     * Lists all keys currently present in the backing storage.
     */
    suspend fun keys(): Set<K>

    /**
     * Loads the stored value for [key] without creating a default when absent.
     *
     * @return the loaded value, or `null` if no entry exists in storage.
     */
    suspend fun get(key: K): V?

    /**
     * Returns the stored value for [key], or computes a default via the directory factory when absent.
     */
    suspend fun getOrDefault(key: K): V

    /**
     * Returns a lightweight [SuspendMutableKrate] bound to [key] that shares this directory's
     * per-key synchronization without caching values or retaining entries in memory.
     */
    fun krateOf(key: K): SuspendMutableKrate<V>

    /**
     * Persists [value] under [key].
     */
    suspend fun save(key: K, value: V)

    /**
     * Atomically loads the current value (or default) for [key], transforms it with [block],
     * persists the result, and returns the updated value.
     */
    suspend fun update(key: K, block: suspend (V) -> V): V

    /**
     * Deletes [key] from backing storage.
     *
     * @return `true` if an entry existed in storage and was removed, `false` otherwise.
     */
    suspend fun delete(key: K): Boolean

    /**
     * Loads every key reported by storage concurrently and returns the resulting snapshot.
     */
    suspend fun loadAll(): Map<K, V>
}
