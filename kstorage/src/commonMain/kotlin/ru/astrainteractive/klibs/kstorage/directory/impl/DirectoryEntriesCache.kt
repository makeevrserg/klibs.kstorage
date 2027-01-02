package ru.astrainteractive.klibs.kstorage.directory.impl

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class DirectoryEntriesCache<K, V> {
    private val _entriesFlow = MutableStateFlow<Map<K, V>>(emptyMap())
    val entriesFlow: StateFlow<Map<K, V>> = _entriesFlow.asStateFlow()

    fun put(key: K, value: V) {
        _entriesFlow.update { current ->
            buildMap(current.size + 1) {
                putAll(current)
                put(key, value)
            }
        }
    }

    fun remove(key: K) {
        _entriesFlow.update { current ->
            if (key in current) current - key else current
        }
    }

    fun replaceAll(snapshot: Map<K, V>) {
        _entriesFlow.value = snapshot
    }

    fun clear() {
        _entriesFlow.value = emptyMap()
    }
}
