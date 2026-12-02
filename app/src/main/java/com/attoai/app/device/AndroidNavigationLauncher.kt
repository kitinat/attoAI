package com.attoai.app.device

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.attoai.app.core.MemoryPort
import com.attoai.app.core.NavigationPort
import com.attoai.app.core.ToolResult

class AndroidNavigationLauncher(
    private val context: Context,
    private val memoryPort: MemoryPort
) : NavigationPort {

    override fun navigateTo(destination: String): ToolResult {
        val raw = destination.trim()
        if (raw.isEmpty()) {
            return ToolResult(false, "กรุณาระบุปลายทางที่ต้องการไป", error = "empty_destination")
        }
        val saved = memoryPort.findPlace(raw)
        val resolved = saved?.value ?: raw
        val encoded = Uri.encode(resolved)

        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            setPackage("com.google.android.apps.maps")
        }
        val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val launched = runCatching {
            if (navIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(navIntent)
            } else {
                context.startActivity(fallbackIntent)
            }
            true
        }.getOrDefault(false)

        return if (launched) {
            val label = if (saved != null) "${saved.key} ($resolved)" else resolved
            ToolResult(true, "เปิดแผนที่นำทางไป $label แล้ว", mapOf("destination" to resolved))
        } else {
            ToolResult(false, "ไม่พบแอปแผนที่ในเครื่องนี้", error = "no_maps_app")
        }
    }
}
