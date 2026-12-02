package com.attoai.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prevents spreadsheet CSV formula injection (=, +, -, @, tab, CR) as recommended by QA.
 */
object CsvSanitizer {
    private val dangerousStart = setOf('=', '+', '-', '@', '\t', '\r')

    fun escapeCell(raw: String): String {
        val cleaned = raw.replace('\n', ' ').replace('\r', ' ')
        val guarded = if (cleaned.isNotEmpty() && cleaned[0] in dangerousStart) "'$cleaned" else cleaned
        return if (guarded.contains(',') || guarded.contains('"')) {
            "\"${guarded.replace("\"", "\"\"")}\""
        } else {
            guarded
        }
    }
}

data class AuditLogEntry(
    val tid: String,
    val timestampMs: Long,
    val op: String,
    val redactedArgs: String,
    val ok: Boolean,
    val verify: VerifyVerdict,
    val ms: Long
)

interface AuditLogPort {
    val entries: StateFlow<List<AuditLogEntry>>
    fun record(entry: AuditLogEntry)
    fun pruneOlderThan(days: Int = 30): Int
    fun exportCsv(): String
    fun clearAll()

    companion object {
        private val secretKeys = setOf("key", "api_key", "apikey", "token", "secret", "password", "auth")

        fun redactArgs(args: Map<String, Any?>): String {
            if (args.isEmpty()) return "{}"
            return args.entries.joinToString("; ") { (k, v) ->
                val lower = k.lowercase()
                val safeVal = if (secretKeys.any { lower.contains(it) }) "***" else v?.toString().orEmpty().take(80)
                "$k=$safeVal"
            }
        }
    }
}

class InMemoryAuditLogStore(
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) : AuditLogPort {

    private val _entries = MutableStateFlow<List<AuditLogEntry>>(emptyList())
    override val entries: StateFlow<List<AuditLogEntry>> = _entries.asStateFlow()

    override fun record(entry: AuditLogEntry) {
        _entries.value = (listOf(entry) + _entries.value).take(2000)
        pruneOlderThan(30)
    }

    override fun pruneOlderThan(days: Int): Int {
        val cutoff = nowMs() - days.toLong() * 24L * 60L * 60L * 1000L
        val before = _entries.value.size
        _entries.value = _entries.value.filter { it.timestampMs >= cutoff }
        return before - _entries.value.size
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
        _entries.value = emptyList()
    }
}
