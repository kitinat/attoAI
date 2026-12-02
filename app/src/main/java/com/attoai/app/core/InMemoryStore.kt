package com.attoai.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class InMemoryStore(
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) : MemoryPort {

    private var seq = 1L
    private val _items = MutableStateFlow<List<MemoryItem>>(emptyList())
    override val items: StateFlow<List<MemoryItem>> = _items.asStateFlow()

    override fun save(category: MemoryCategory, key: String, value: String): MemoryItem {
        val cleanKey = key.trim().ifEmpty { "note_${seq}" }
        val cleanVal = value.trim()
        val existing = if (category != MemoryCategory.NOTE) {
            _items.value.firstOrNull { it.category == category && it.key.equals(cleanKey, ignoreCase = true) }
        } else null

        val item = MemoryItem(
            id = existing?.id ?: seq++,
            category = category,
            key = cleanKey,
            value = cleanVal,
            updatedAtMs = nowMs()
        )
        _items.value = (_items.value.filterNot { it.id == item.id } + item).sortedByDescending { it.updatedAtMs }
        return item
    }

    override fun recall(query: String): List<MemoryItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return _items.value.take(10)
        return _items.value.filter {
            it.key.lowercase().contains(q) || it.value.lowercase().contains(q) || it.category.name.lowercase().contains(q)
        }
    }

    override fun findPlace(name: String): MemoryItem? {
        val q = name.trim().lowercase()
        return _items.value.firstOrNull {
            it.category == MemoryCategory.PLACE &&
                (it.key.lowercase() == q || q.contains(it.key.lowercase()) || it.key.lowercase().contains(q))
        }
    }

    override fun delete(id: Long): Boolean {
        val before = _items.value.size
        _items.value = _items.value.filterNot { it.id == id }
        return _items.value.size < before
    }

    override fun clearAll() {
        _items.value = emptyList()
    }

    override fun buildPromptSummary(maxChars: Int): String {
        val list = _items.value
        if (list.isEmpty()) return ""
        val sb = StringBuilder()
        for (item in list.take(12)) {
            val tag = when (item.category) {
                MemoryCategory.PREF -> "ชอบ"
                MemoryCategory.PLACE -> "สถานที่"
                MemoryCategory.NOTE -> "โน้ต"
            }
            val line = "- [$tag] ${item.key}: ${item.value}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trim()
    }
}
