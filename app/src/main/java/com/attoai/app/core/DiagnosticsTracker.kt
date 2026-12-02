package com.attoai.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LatencyStats(
    val count: Int = 0,
    val p50TtfaMs: Long = 0,
    val p95TtfaMs: Long = 0
)

class DiagnosticsTracker(private val maxEntries: Int = 50) {

    private val _metrics = MutableStateFlow<List<TurnMetric>>(emptyList())
    val metrics: StateFlow<List<TurnMetric>> = _metrics.asStateFlow()

    fun record(metric: TurnMetric) {
        _metrics.value = (_metrics.value + metric).takeLast(maxEntries)
    }

    fun stats(): LatencyStats {
        val ttfas = _metrics.value.map { it.ttfaMs }.filter { it > 0 }.sorted()
        if (ttfas.isEmpty()) return LatencyStats(count = _metrics.value.size)
        val p50 = ttfas[((ttfas.size - 1) * 0.50).toInt()]
        val p95 = ttfas[((ttfas.size - 1) * 0.95).toInt()]
        return LatencyStats(count = _metrics.value.size, p50TtfaMs = p50, p95TtfaMs = p95)
    }

    fun exportCsv(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return buildString {
            appendLine("timestamp,model,voice,setup_ms,ttfa_ms,tool_name,tool_ms,ok,note")
            _metrics.value.forEach { m ->
                appendLine(
                    listOf(
                        CsvSanitizer.escapeCell(sdf.format(Date(m.timestampMs))),
                        CsvSanitizer.escapeCell(m.model),
                        CsvSanitizer.escapeCell(m.voice),
                        m.setupMs.toString(),
                        m.ttfaMs.toString(),
                        CsvSanitizer.escapeCell(m.toolName ?: ""),
                        m.toolMs.toString(),
                        m.ok.toString(),
                        CsvSanitizer.escapeCell(m.note.take(120))
                    ).joinToString(",")
                )
            }
        }
    }

    fun clear() {
        _metrics.value = emptyList()
    }
}
