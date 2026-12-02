package com.attoai.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.attoai.app.core.AppSettings
import com.attoai.app.core.AuditLogEntry
import com.attoai.app.core.CarSnapshot
import com.attoai.app.BuildConfig
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.LatencyStats
import com.attoai.app.core.MemoryItem
import com.attoai.app.core.SafetyGate
import com.attoai.app.core.VoiceOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    snapshot: CarSnapshot,
    settings: AppSettings,
    activeModel: String,
    apiKeyHint: String,
    apiKeyTestStatus: String? = null,
    apiKeyTestOk: Boolean? = null,
    apiKeyTesting: Boolean = false,
    previewingVoice: VoiceOption?,
    memories: List<MemoryItem>,
    auditLogs: List<AuditLogEntry>,
    latencyStats: LatencyStats,
    wakeWordStatusNote: String,
    onSelectVoice: (VoiceOption) -> Unit,
    onPreviewVoice: (VoiceOption) -> Unit,
    onStopPreview: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onTestApiKey: (String) -> Unit = {},
    onSaveCallname: (String) -> Unit,
    onTogglePassengerMode: (Boolean) -> Unit,
    onToggleLiveBridge: (Boolean) -> Unit,
    onToggleAutoStartBridge: (Boolean) -> Unit = {},
    onSaveBridgeTokenPath: (String) -> Unit = {},
    onAutoSleepChange: (Int) -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    /** DEBUG builds only: fake a rate-limit episode without using real quota. */
    onSimulateRateLimit: () -> Unit,
    onToggleWebSearch: (Boolean) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleCompactMaps: (Boolean) -> Unit,
    onToggleNightDim: (Boolean) -> Unit,
    onToggleDuckMusic: (Boolean) -> Unit,
    onAddPlace: (String, String) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onExportDiagCsv: () -> Unit,
    onExportAuditCsv: () -> Unit,
    onClearAuditLogs: () -> Unit,
    onReplayOnboarding: () -> Unit
) {
    // Stop offline voice preview immediately on exit from Settings
    DisposableEffect(Unit) {
        onDispose { onStopPreview() }
    }

    val gate = SafetyGate.checkSettingsAccess(snapshot, settings.userCallname)
    if (!gate.allowed) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = AttoTokens.SurfaceCard,
                border = BorderStroke(1.dp, AttoTokens.StatusWarn)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = AttoTokens.StatusWarn, modifier = Modifier.size(36.dp))
                    Text("ล็อกหน้าตั้งค่าเพื่อความปลอดภัย", color = AttoTokens.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                    Text(gate.reason ?: "ต้องจอดเกียร์ P ก่อนแก้ไขการตั้งค่า", color = AttoTokens.TextSecondary, fontSize = 14.sp)
                }
            }
        }
        return
    }

    var keyDraft by remember { mutableStateOf("") }
    var callnameDraft by remember(settings.userCallname) { mutableStateOf(settings.userCallname) }
    var bridgeTokenDraft by remember(settings.bridgeTokenPath) { mutableStateOf(settings.bridgeTokenPath) }
    var placeName by remember { mutableStateOf("") }
    var placeAddr by remember { mutableStateOf("") }
    val timeFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. 4 Voices (separate Select vs Offline Preview ▶)
        SettingsCard("1. เสียงผู้ช่วย (4 เสียง · พรีวิวออฟไลน์ฟรี)") {
            VoiceOption.entries.forEach { v ->
                val selected = settings.voice == v
                val playing = previewingVoice == v
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) AttoTokens.AccentPrimary.copy(alpha = 0.16f) else AttoTokens.SurfaceElevated,
                    border = BorderStroke(1.dp, if (selected) AttoTokens.AccentPrimary else AttoTokens.BorderHair)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onSelectVoice(v) }
                                .padding(vertical = 4.dp)
                        ) {
                            Text(
                                text = "${v.voiceName} · ${v.thaiLabel}${if (selected) " ✓" else ""}",
                                color = AttoTokens.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(v.toneEn, color = AttoTokens.TextSecondary, fontSize = 12.sp)
                        }
                        Surface(
                            modifier = Modifier
                                .size(56.dp)
                                .clickable { onPreviewVoice(v) },
                            shape = RoundedCornerShape(16.dp),
                            color = if (playing) AttoTokens.AccentPrimary else AttoTokens.BgCanvas,
                            border = BorderStroke(1.dp, AttoTokens.AccentPrimary)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (playing) Icons.AutoMirrored.Rounded.VolumeUp else Icons.Rounded.PlayArrow,
                                    contentDescription = "ลองฟังเสียง ${v.voiceName}",
                                    tint = if (playing) AttoTokens.OnAccentDark else AttoTokens.AccentPrimary
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Callname & Passenger Mode
        SettingsCard("2. ชื่อเรียก & โหมดผู้โดยสาร") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = callnameDraft,
                    onValueChange = { callnameDraft = it },
                    singleLine = true,
                    label = { Text("ให้ attoAI เรียกว่า") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AttoTokens.AccentPrimary,
                        unfocusedBorderColor = AttoTokens.BorderHair,
                        focusedTextColor = AttoTokens.TextPrimary,
                        unfocusedTextColor = AttoTokens.TextPrimary
                    ),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { onSaveCallname(callnameDraft) },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AttoTokens.AccentPrimary),
                    modifier = Modifier.height(56.dp)
                ) {
                    Text("บันทึก", color = AttoTokens.OnAccentDark, fontWeight = FontWeight.Bold)
                }
            }
            ToggleRow(
                title = "โหมดผู้โดยสาร (Passenger Mode)",
                subtitle = "ปรับคำพูดให้สุภาพและเป็นทางการขึ้นเมื่อมีผู้โดยสารนั่งด้วย",
                checked = settings.drivingMode == DrivingMode.PASSENGER,
                onCheckedChange = onTogglePassengerMode
            )
        }

        // 3. Gemini API Key (BYOK Keystore AES-256-GCM)
        SettingsCard("3. Gemini API Key (BYOK · AES-256-GCM)") {
            Text(
                text = "สถานะคีย์: $apiKeyHint · โมเดลปัจจุบัน: $activeModel",
                color = AttoTokens.TextSecondary,
                fontSize = 13.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text("วาง Gemini API Key") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AttoTokens.AccentPrimary,
                        unfocusedBorderColor = AttoTokens.BorderHair,
                        focusedTextColor = AttoTokens.TextPrimary,
                        unfocusedTextColor = AttoTokens.TextPrimary
                    ),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        onSaveApiKey(keyDraft)
                        keyDraft = ""
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AttoTokens.AccentPrimary),
                    modifier = Modifier.height(56.dp)
                ) {
                    Text("บันทึก", color = AttoTokens.OnAccentDark, fontWeight = FontWeight.Bold)
                }
            }
            OutlinedButton(
                onClick = { onTestApiKey(keyDraft) },
                enabled = !apiKeyTesting,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text(
                    text = if (apiKeyTesting) "กำลังทดสอบการเชื่อมต่อ Gemini Live..." else "ทดสอบการเชื่อมต่อ API Key",
                    color = AttoTokens.AccentPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
            if (!apiKeyTestStatus.isNullOrBlank()) {
                val resColor = when (apiKeyTestOk) {
                    true -> AttoTokens.StatusOk
                    false -> AttoTokens.StatusDanger
                    null -> AttoTokens.AccentPrimary
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = resColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, resColor)
                ) {
                    Text(
                        text = apiKeyTestStatus,
                        color = resColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
        }

        // 4. Car Connection, Search, Wake Word, Overlay
        SettingsCard("4. เชื่อมต่อรถ, ค้นเว็บ & ลูกบอลลอย") {
            ToggleRow(
                title = "Live Bridge (127.0.0.1:47811)",
                subtitle = if (settings.useLiveBridge) "กำลังเชื่อมต่อรถผ่าน attoAI Bridge (ถ้าไม่ติดจะ Fail-Closed)" else "โหมดจำลอง Mock Car (ปลอดภัยสำหรับทดสอบบนมือถือ)",
                checked = settings.useLiveBridge,
                onCheckedChange = onToggleLiveBridge
            )
            ToggleRow(
                title = "สตาร์ท Bridge อัตโนมัติตอนเปิดแอป (Auto-Start)",
                subtitle = "เชื่อม ADB ในเครื่อง (127.0.0.1:5555) โหมด Read-Only 1 ครั้งตอนเปิดแอป ถ้ายังไม่รัน",
                checked = settings.autoStartBridge,
                onCheckedChange = onToggleAutoStartBridge
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = bridgeTokenDraft,
                    onValueChange = { bridgeTokenDraft = it },
                    singleLine = true,
                    label = { Text("ไฟล์ token ของ Bridge") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AttoTokens.AccentPrimary,
                        unfocusedBorderColor = AttoTokens.BorderHair,
                        focusedTextColor = AttoTokens.TextPrimary,
                        unfocusedTextColor = AttoTokens.TextPrimary
                    ),
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { onSaveBridgeTokenPath(bridgeTokenDraft) }) { Text("บันทึก") }
            }
            ToggleRow(
                title = "เปิด Google Search (ข้อมูลเรียลไทม์)",
                subtitle = "ใช้ค้นหาสภาพอากาศ/ร้าน/สถานที่เพิ่มเติมระหว่างคุยสด",
                checked = settings.webSearchEnabled,
                onCheckedChange = onToggleWebSearch
            )
            ToggleRow(
                title = "Wake Word (\"Hey AI\")",
                subtitle = wakeWordStatusNote,
                checked = settings.wakeWordEnabled,
                onCheckedChange = onToggleWakeWord
            )
            ToggleRow(
                title = "เปิดลูกบอลลอยข้ามแอป (Floating Orb)",
                subtitle = "ลอยทับแอปอื่น · แตะค้างเปิดแผงด่วน · ลากลงล่างสุดเพื่อปิด attoAI · ถ้าไม่เห็นให้อนุญาต \"แสดงทับแอปอื่น\"",
                checked = settings.overlayEnabled,
                onCheckedChange = onToggleOverlay
            )
            ToggleRow(
                title = "โหมดแผนที่ขนาดเล็ก (40dp)",
                subtitle = "ลดขนาดลูกบอลลอยเหลือ 40dp (พื้นที่กดยังกว้าง 74dp)",
                checked = settings.compactMapsMode,
                onCheckedChange = onToggleCompactMaps
            )
            ToggleRow(
                title = "ลดแสงลูกบอลอัตโนมัติกลางคืน (70%)",
                subtitle = "ลดความจ้าช่วง 20:00–06:00",
                checked = settings.nightAutoDim,
                onCheckedChange = onToggleNightDim
            )
            ToggleRow(
                title = "หรี่เพลงขณะคุย (Audio Ducking)",
                subtitle = "ลดเสียงสื่อชั่วคราวระหว่าง attoAI พูด",
                checked = settings.duckMusic,
                onCheckedChange = onToggleDuckMusic
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Auto-Sleep หลังเงียบ", color = AttoTokens.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(25, 30, 60).forEach { sec ->
                        Surface(
                            modifier = Modifier
                                .height(44.dp)
                                .clickable { onAutoSleepChange(sec) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (settings.autoSleepSec == sec) AttoTokens.AccentPrimary else AttoTokens.SurfaceElevated
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                                Text(
                                    text = "${sec}s",
                                    color = if (settings.autoSleepSec == sec) AttoTokens.OnAccentDark else AttoTokens.TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        // 🧪 DEBUG-only: exercise the rate-limit UI, speech and notification without real quota
        if (BuildConfig.DEBUG) {
            SettingsCard("🧪 ทดสอบสถานะ (DEBUG)") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clickable { onSimulateRateLimit() },
                    shape = RoundedCornerShape(14.dp),
                    color = AttoTokens.StatusWarn.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, AttoTokens.StatusWarn)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "ทดสอบสถานะรอลิมิต (8 วิ)",
                            color = AttoTokens.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    "จำลอง RateLimited(8000 ms, ครั้งที่ 1/4) เพื่อดู orb สถานะรอ · banner นับถอยหลัง · เสียงเตือน · notification",
                    color = AttoTokens.TextSecondary,
                    fontSize = 12.sp
                )
            }
        }

        // 5. Memory & Saved Places
        SettingsCard("5. สถานที่ประจำ & ความจำ (${memories.size} รายการ)") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = placeName,
                    onValueChange = { placeName = it },
                    singleLine = true,
                    placeholder = { Text("ชื่อ เช่น บ้าน") },
                    modifier = Modifier.weight(0.4f)
                )
                OutlinedTextField(
                    value = placeAddr,
                    onValueChange = { placeAddr = it },
                    singleLine = true,
                    placeholder = { Text("ที่อยู่/จุดหมาย") },
                    modifier = Modifier.weight(0.6f)
                )
            }
            Button(
                onClick = {
                    onAddPlace(placeName, placeAddr)
                    placeName = ""
                    placeAddr = ""
                },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AttoTokens.AccentPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text("เพิ่มสถานที่ประจำ", color = AttoTokens.OnAccentDark, fontWeight = FontWeight.Bold)
            }
            memories.take(8).forEach { item ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = AttoTokens.SurfaceElevated
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("[${item.category.name}] ${item.key}", color = AttoTokens.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(item.value, color = AttoTokens.TextSecondary, fontSize = 12.sp)
                        }
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "ลบ",
                            tint = AttoTokens.StatusDanger,
                            modifier = Modifier
                                .size(24.dp)
                                .clickable { onDeleteMemory(item.id) }
                        )
                    }
                }
            }
        }

        // 6. 30-day Audit Log & Diagnostics + Safe Export CSV + Clear Log
        SettingsCard("6. Audit Log 30 วัน & Diagnostics") {
            Text(
                text = "Turn ทั้งหมด: ${latencyStats.count} · TTFA p50=${latencyStats.p50TtfaMs}ms / p95=${latencyStats.p95TtfaMs}ms · Audit: ${auditLogs.size} รายการ",
                color = AttoTokens.TextSecondary,
                fontSize = 12.sp,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onExportAuditCsv,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                ) {
                    Text("Export Audit CSV", color = AttoTokens.AccentPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onExportDiagCsv,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                ) {
                    Text("Export Latency CSV", color = AttoTokens.StatusOk, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            OutlinedButton(
                onClick = onClearAuditLogs,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text("ล้าง Audit Log ทั้งหมด", color = AttoTokens.StatusDanger, fontWeight = FontWeight.Bold)
            }
            auditLogs.take(6).forEach { log ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = AttoTokens.SurfaceElevated
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${log.op} · ${log.verify}",
                                color = if (log.ok) AttoTokens.StatusOk else AttoTokens.StatusDanger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${timeFmt.format(Date(log.timestampMs))} · ${log.redactedArgs}",
                                color = AttoTokens.TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        Text(
                            text = "${log.ms}ms",
                            color = AttoTokens.TextSecondary,
                            fontSize = 11.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }
        }

        // 7. Replay Onboarding
        OutlinedButton(
            onClick = onReplayOnboarding,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text("ดูขั้นตอนแนะนำ 5 ขั้นตอนอีกครั้ง (Replay Onboarding)", color = AttoTokens.AccentPrimary, fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderHair)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = AttoTokens.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = AttoTokens.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = AttoTokens.TextSecondary, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
