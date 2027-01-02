package ru.astrainteractive.klibs.kstorage.directory

/**
 * Persistence contract for a directory of keyed entries stored independently.
 */
interface KrateDirectoryStorage<K, V> {
    /**
     * Lists all keys currently present in the underlying storage.
     */
    suspend fun listKeys(): Set<K>

    /**
     * Loads the stored value for [key], or returns `null` if absent or undecodable.
     */
    suspend fun load(key: K): V?

    /**
     * Persists [value] under [key], creating or replacing the stored entry.
     */
    suspend fun save(key: K, value: V)

    /**
     * Deletes the stored entry for [key].
     *
     * @return `true` if an entry existed and was removed, `false` otherwise.
     */
    suspend fun delete(key: K): Boolean
}
