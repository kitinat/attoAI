package com.attoai.app.core

import kotlinx.coroutines.flow.StateFlow

enum class MemoryCategory { PREF, PLACE, NOTE }

data class MemoryItem(
    val id: Long,
    val category: MemoryCategory,
    val key: String,
    val value: String,
    val updatedAtMs: Long
)

data class ActiveTimer(
    val id: String,
    val label: String,
    val remainingSec: Int,
    val totalSec: Int
)

data class TurnMetric(
    val timestampMs: Long,
    val model: String,
    val voice: String,
    val setupMs: Long,
    val ttfaMs: Long,
    val toolName: String?,
    val toolMs: Long,
    val ok: Boolean,
    val note: String
)

interface MemoryPort {
    val items: StateFlow<List<MemoryItem>>
    fun save(category: MemoryCategory, key: String, value: String): MemoryItem
    fun recall(query: String): List<MemoryItem>
    fun findPlace(name: String): MemoryItem?
    fun delete(id: Long): Boolean
    fun clearAll()
    fun buildPromptSummary(maxChars: Int = 550): String
}

interface MediaPort {
    fun control(action: String): ToolResult
}

interface NavigationPort {
    fun navigateTo(destination: String): ToolResult
}

interface TimerPort {
    val activeTimers: StateFlow<List<ActiveTimer>>
    fun startTimer(minutes: Int, label: String): ToolResult
    fun cancelAll(): ToolResult
}

interface ClockPort {
    fun nowTimeHm(): String
    fun nowFullThai(): String
    fun nowEpochMs(): Long
}
