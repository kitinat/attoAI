package com.attoai.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.attoai.app.core.MemoryCategory
import com.attoai.app.core.MemoryItem
import com.attoai.app.core.MemoryPort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local SQLite Memory Store (attoAI Memory Spec §11):
 * Stores user preferences, saved places, and voice notes on-device.
 */
class SqliteMemoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION),
    MemoryPort {

    private val _items = MutableStateFlow<List<MemoryItem>>(emptyList())
    override val items: StateFlow<List<MemoryItem>> = _items.asStateFlow()

    init {
        refreshFromDb()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                mkey TEXT NOT NULL,
                mval TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 initial schema
    }

    private fun refreshFromDb() {
        val out = mutableListOf<MemoryItem>()
        readableDatabase.query("memories", null, null, null, null, null, "updated_at DESC").use { c ->
            while (c.moveToNext()) {
                val cat = runCatching { MemoryCategory.valueOf(c.getString(1)) }.getOrDefault(MemoryCategory.NOTE)
                out.add(
                    MemoryItem(
                        id = c.getLong(0),
                        category = cat,
                        key = c.getString(2),
                        value = c.getString(3),
                        updatedAtMs = c.getLong(4)
                    )
                )
            }
        }
        _items.value = out
    }

    override fun save(category: MemoryCategory, key: String, value: String): MemoryItem {
        val now = System.currentTimeMillis()
        val cleanKey = key.trim().ifEmpty { "โน้ต" }
        val cleanVal = value.trim()
        val db = writableDatabase

        val existing = if (category != MemoryCategory.NOTE) {
            _items.value.firstOrNull { it.category == category && it.key.equals(cleanKey, ignoreCase = true) }
        } else null

        val cv = ContentValues().apply {
            put("category", category.name)
            put("mkey", cleanKey)
            put("mval", cleanVal)
            put("updated_at", now)
        }
        val id = if (existing != null) {
            db.update("memories", cv, "id=?", arrayOf(existing.id.toString()))
            existing.id
        } else {
            db.insert("memories", null, cv)
        }
        refreshFromDb()
        return MemoryItem(id, category, cleanKey, cleanVal, now)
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
        val rows = writableDatabase.delete("memories", "id=?", arrayOf(id.toString()))
        refreshFromDb()
        return rows > 0
    }

    override fun clearAll() {
        writableDatabase.delete("memories", null, null)
        refreshFromDb()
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

    companion object {
        private const val DB_NAME = "attoai_memory.db"
        private const val DB_VERSION = 1
    }
}
