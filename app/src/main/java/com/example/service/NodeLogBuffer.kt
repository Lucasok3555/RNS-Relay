package com.example.service

import com.example.data.model.LogCategory
import com.example.data.model.LogLevel
import com.example.data.model.NodeLogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Strictly bounded circular log store (max 60 entries) to keep RAM usage minimal.
 */
object NodeLogBuffer {
    private const val MAX_ENTRIES = 60
    private val seq = AtomicLong(1L)
    private val _entries = MutableStateFlow<List<NodeLogEntry>>(emptyList())
    val entries: StateFlow<List<NodeLogEntry>> = _entries.asStateFlow()

    fun add(category: LogCategory, level: LogLevel, message: String) {
        val entry = NodeLogEntry(
            id = seq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            category = category,
            level = level,
            message = message
        )
        val current = _entries.value
        val updated = if (current.size >= MAX_ENTRIES) {
            listOf(entry) + current.subList(0, MAX_ENTRIES - 1)
        } else {
            listOf(entry) + current
        }
        _entries.value = updated
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
