package ru.astrainteractive.klibs.kstorage.directory

import kotlinx.coroutines.flow.StateFlow
import ru.astrainteractive.klibs.kstorage.directory.impl.DefaultStateFlowKrateDirectory

/**
 * Reactive [KrateDirectory] that maintains an explicit in-memory [entriesFlow] snapshot
 * synchronized with every read, write, and delete performed through this directory.
 */
interface StateFlowKrateDirectory<K, V> : KrateDirectory<K, V> {
    /**
     * Hot snapshot of entries currently loaded or saved through this directory.
     */
    val entriesFlow: StateFlow<Map<K, V>>

    /**
     * Removes [key] from [entriesFlow] without modifying backing storage.
     */
    suspend fun evict(key: K)

    /**
     * Resets [entriesFlow] to an empty map without modifying backing storage.
     */
    suspend fun clearCache()
}

/**
 * Wraps this stateless [KrateDirectory] in a [StateFlowKrateDirectory] that keeps loaded and saved
 * entries in an in-memory [StateFlowKrateDirectory.entriesFlow].
 */
fun <K, V> KrateDirectory<K, V>.asStateFlowKrateDirectory(): StateFlowKrateDirectory<K, V> {
    return DefaultStateFlowKrateDirectory(delegate = this)
}
