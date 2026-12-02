package com.attoai.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.attoai.app.core.AppSettings
import com.attoai.app.core.OrbState
import com.attoai.app.core.VoiceOption

@Composable
fun OnboardingWizard(
    settings: AppSettings,
    apiKeyHint: String,
    previewingVoice: VoiceOption?,
    onRequestMic: () -> Unit,
    onRequestOverlay: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onSelectVoice: (VoiceOption) -> Unit,
    onPreviewVoice: (VoiceOption) -> Unit,
    onStopPreview: () -> Unit,
    onSaveCallname: (String) -> Unit,
    onFinish: () -> Unit
) {
    DisposableEffect(Unit) {
        onDispose { onStopPreview() }
    }

    var step by remember { mutableStateOf(1) }
    var keyDraft by remember { mutableStateOf("") }
    var callnameDraft by remember(settings.userCallname) { mutableStateOf(settings.userCallname) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AttoTokens.BgCanvas)
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp),
            shape = RoundedCornerShape(26.dp),
            color = AttoTokens.SurfaceCard,
            border = BorderStroke(1.dp, AttoTokens.BorderStrong)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("attoAI · ตั้งค่าเริ่มต้น ($step/5)", color = AttoTokens.AccentPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (i in 1..5) {
                            Box(
                                modifier = Modifier
                                    .size(if (i == step) 12.dp else 8.dp)
                                    .background(
                                        if (i <= step) AttoTokens.AccentPrimary else AttoTokens.SurfaceElevated,
                                        CircleShape
                                    )
                            )
                        }
                    }
                }

                when (step) {
                    1 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("1. ความเป็นส่วนตัว & ความปลอดภัย", color = AttoTokens.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        Text("• คีย์ Gemini เข้ารหัส AES-256-GCM ในเครื่องเท่านั้น ไม่ส่งออกเซิร์ฟเวอร์อื่น", color = AttoTokens.TextSecondary, fontSize = 14.sp)
                        Text("• ความจำและ Audit Log 30 วันเก็บใน SQLite ในเครื่อง · งานเสี่ยงต้องจอดเกียร์ P", color = AttoTokens.TextSecondary, fontSize = 14.sp)
                    }
                    2 -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("2. อนุญาตสิทธิ์ไมโครโฟน & ลูกบอลลอย", color = AttoTokens.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = onRequestMic,
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AttoTokens.AccentPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                            ) {
                                Text("อนุญาตไมโครโฟน", color = AttoTokens.OnAccentDark, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onRequestOverlay,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                            ) {
                                Text("สิทธิ์ลูกบอลลอย", color = AttoTokens.TextPrimary, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    3 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("3. ใส่ Gemini API Key (BYOK)", color = AttoTokens.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        val keyReady = apiKeyHint != "ยังไม่ได้ใส่คีย์"
                        Text(
                            text = if (keyReady) "✅ พร้อมใช้งานแล้ว: $apiKeyHint (กดถัดไปได้เลย หรือกรอกคีย์ใหม่เพื่อแทนที่)" else "สถานะปัจจุบัน: $apiKeyHint (ข้ามได้หากต้องการลองโหมดออฟไลน์ก่อน)",
                            color = if (keyReady) AttoTokens.StatusOk else AttoTokens.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (keyReady) FontWeight.Bold else FontWeight.Normal
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = keyDraft,
                                onValueChange = { keyDraft = it },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                placeholder = { Text("วาง Gemini API Key") },
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    if (keyDraft.isNotBlank()) {
                                        onSaveApiKey(keyDraft)
                                        keyDraft = ""
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AttoTokens.AccentPrimary),
                                modifier = Modifier.height(56.dp)
                            ) {
                                Text("บันทึก", color = AttoTokens.OnAccentDark, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    4 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("4. เลือกเสียง & ชื่อเรียก", color = AttoTokens.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                        VoiceOption.entries.forEach { v ->
                            val sel = settings.voice == v
                            val playing = previewingVoice == v
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = if (sel) AttoTokens.AccentPrimary.copy(alpha = 0.2f) else AttoTokens.SurfaceElevated,
                                border = BorderStroke(1.dp, if (sel) AttoTokens.AccentPrimary else AttoTokens.BorderHair)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { onSelectVoice(v) }
                                    ) {
                                        Text("${v.voiceName} · ${v.thaiLabel}", color = AttoTokens.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text(v.toneEn, color = AttoTokens.TextSecondary, fontSize = 12.sp)
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clickable { onPreviewVoice(v) },
                                        shape = RoundedCornerShape(14.dp),
                                        color = AttoTokens.BgCanvas
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (playing) Icons.AutoMirrored.Rounded.VolumeUp else Icons.Rounded.PlayArrow,
                                                contentDescription = "ลองฟัง",
                                                tint = AttoTokens.AccentPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = callnameDraft,
                            onValueChange = {
                                callnameDraft = it
                                onSaveCallname(it)
                            },
                            singleLine = true,
                            label = { Text("ให้ attoAI เรียกว่า") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        VoiceOrb(state = OrbState.IDLE, visualSize = 72.dp, hitSize = 78.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("5. พร้อมออกเดินทางแล้วค่า${settings.userCallname}!", color = AttoTokens.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                            Text("แตะ Orb 1 ครั้งเพื่อคุยสด · Double Tap ปิดเสียง · กดค้างเปิดทางลัด · หรือกดปุ่มเสียงบนพวงมาลัย", color = AttoTokens.TextSecondary, fontSize = 14.sp)
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (step > 1) {
                        OutlinedButton(
                            onClick = {
                                onStopPreview()
                                step -= 1
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.height(54.dp)
                        ) {
                            Text("ย้อนกลับ", color = AttoTokens.TextSecondary)
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                onStopPreview()
                                onFinish()
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.height(54.dp)
                        ) {
                            Text("ข้ามไปหน้าหลัก", color = AttoTokens.TextMuted)
                        }
                    }
                    Button(
                        onClick = {
                            onStopPreview()
                            if (step < 5) step += 1 else onFinish()
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AttoTokens.AccentPrimary),
                        modifier = Modifier.height(54.dp)
                    ) {
                        Text(if (step < 5) "ถัดไป" else "เริ่มใช้งาน attoAI", color = AttoTokens.OnAccentDark, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
