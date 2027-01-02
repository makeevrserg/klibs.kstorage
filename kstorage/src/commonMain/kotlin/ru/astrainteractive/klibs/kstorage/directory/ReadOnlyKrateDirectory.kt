package ru.astrainteractive.klibs.kstorage.directory

import kotlinx.coroutines.flow.StateFlow

/**
 * Read-only view of a reactive keyed directory backed by [KrateDirectoryStorage].
 */
interface ReadOnlyKrateDirectory<K, V> {
    /**
     * Hot snapshot of entries currently loaded or saved through this directory.
     */
    val entriesFlow: StateFlow<Map<K, V>>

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
     * Loads every key reported by storage concurrently and replaces [entriesFlow] with the loaded snapshot.
     */
    suspend fun loadAll(): Map<K, V>
}
