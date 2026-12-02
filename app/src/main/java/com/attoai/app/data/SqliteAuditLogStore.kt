package com.attoai.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.attoai.app.core.AuditLogEntry
import com.attoai.app.core.AuditLogPort
import com.attoai.app.core.CsvSanitizer
import com.attoai.app.core.VerifyVerdict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SqliteAuditLogStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION),
    AuditLogPort {

    private val _entries = MutableStateFlow<List<AuditLogEntry>>(emptyList())
    override val entries: StateFlow<List<AuditLogEntry>> = _entries.asStateFlow()

    init {
        pruneOlderThan(30)
        refreshFromDb()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE audit_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                tid TEXT NOT NULL,
                ts_ms INTEGER NOT NULL,
                op TEXT NOT NULL,
                redacted_args TEXT NOT NULL,
                ok INTEGER NOT NULL,
                verify TEXT NOT NULL,
                ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_audit_ts ON audit_logs(ts_ms DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun refreshFromDb() {
        val out = mutableListOf<AuditLogEntry>()
        readableDatabase.query("audit_logs", null, null, null, null, null, "ts_ms DESC", "500").use { c ->
            while (c.moveToNext()) {
                val verdict = runCatching { VerifyVerdict.valueOf(c.getString(6)) }.getOrDefault(VerifyVerdict.ERROR)
                out.add(
                    AuditLogEntry(
                        tid = c.getString(1),
                        timestampMs = c.getLong(2),
                        op = c.getString(3),
                        redactedArgs = c.getString(4),
                        ok = c.getInt(5) == 1,
                        verify = verdict,
                        ms = c.getLong(7)
                    )
                )
            }
        }
        _entries.value = out
    }

    override fun record(entry: AuditLogEntry) {
        val cv = ContentValues().apply {
            put("tid", entry.tid)
            put("ts_ms", entry.timestampMs)
            put("op", entry.op)
            put("redacted_args", entry.redactedArgs)
            put("ok", if (entry.ok) 1 else 0)
            put("verify", entry.verify.name)
            put("ms", entry.ms)
        }
        writableDatabase.insert("audit_logs", null, cv)
        pruneOlderThan(30)
        refreshFromDb()
    }

    override fun pruneOlderThan(days: Int): Int {
        val cutoff = System.currentTimeMillis() - days.toLong() * 24L * 60L * 60L * 1000L
        return writableDatabase.delete("audit_logs", "ts_ms < ?", arrayOf(cutoff.toString()))
    }

    override fun exportCsv(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return buildString {
            appendLine("timestamp,tid,op,args,ok,verify,ms")
            _entries.value.forEach { e ->
                appendLine(
                    listOf(
                        CsvSanitizer.escapeCell(sdf.format(Date(e.timestampMs))),
                        CsvSanitizer.escapeCell(e.tid),
                        CsvSanitizer.escapeCell(e.op),
                        CsvSanitizer.escapeCell(e.redactedArgs),
                        e.ok.toString(),
                        e.verify.name,
                        e.ms.toString()
                    ).joinToString(",")
                )
            }
        }
    }

    override fun clearAll() {
        writableDatabase.delete("audit_logs", null, null)
        refreshFromDb()
    }

    companion object {
        private const val DB_NAME = "attoai_audit.db"
        private const val DB_VERSION = 1
    }
}
