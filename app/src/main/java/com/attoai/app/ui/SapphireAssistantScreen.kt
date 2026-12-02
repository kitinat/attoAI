package com.attoai.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.attoai.app.R
import com.attoai.app.core.ActiveTimer
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.OrbState
import com.attoai.app.core.SafetyGate

@Composable
fun SapphireAssistantScreen(
    snapshot: CarSnapshot,
    settings: AppSettings,
    orbState: OrbState,
    lastUserSpeech: String,
    lastTranscript: String,
    activeTimers: List<ActiveTimer>,
    onOrbTap: () -> Unit,
    onOrbDoubleTap: () -> Unit,
    onOrbLongPress: () -> Unit,
    onToggleQuickPanel: () -> Unit,
    onQuickVoiceText: (String) -> Unit,
    onHeroOrbVisibilityChanged: (Boolean) -> Unit
) {
    val canType = SafetyGate.checkSettingsAccess(snapshot, settings.userCallname).allowed
    var showTyping by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    if (!canType && showTyping) showTyping = false

    val isActiveTalk = orbState == OrbState.LISTENING || orbState == OrbState.CONNECTING || orbState == OrbState.THINKING || orbState == OrbState.SPEAKING
    val greeting = "สวัสดีค่า${settings.userCallname}"
    val caption = when {
        lastTranscript.isNotBlank() -> lastTranscript
        lastUserSpeech.isNotBlank() -> "${settings.userCallname}: $lastUserSpeech"
        else -> "พร้อมดูแลตลอดทาง แตะเริ่มคุยหรือแตะลูกแก้วได้เลยค่ะ"
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        val isLandscape = maxWidth >= 701.dp

        if (isLandscape) {
            LaunchedEffect(Unit) { onHeroOrbVisibilityChanged(true) }

            // Sapphire Landscape: ink-blue hero canvas with typography/buttons LEFT, Sapphire Orb RIGHT
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(30.dp),
                color = AttoTokens.BgCanvas,
                border = BorderStroke(1.dp, AttoTokens.BorderStrong)
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Subtle ambient optical background artwork on right
                    Image(
                        painter = painterResource(id = R.drawable.sapphire_orb_hero),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(0.32f)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(24.dp)
                    ) {
                        // Left 54%: Greeting + Status + Primary Start Talk + Nearby Quick Pills
                        Column(
                            modifier = Modifier
                                .weight(0.56f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.Center
                        ) {
                            StateBadgePill(orbState, settings.drivingMode)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = greeting,
                                color = AttoTokens.TextPrimary,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = caption,
                                color = AttoTokens.TextSecondary,
                                fontSize = 15.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )

                            TimerBadgeRow(activeTimers)

                            Spacer(Modifier.height(18.dp))

                            // Primary CTA + nearby action buttons
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PrimaryTalkButton(
                                    isActive = isActiveTalk,
                                    onClick = onOrbTap,
                                    modifier = Modifier.weight(1.3f)
                                )
                                SecondaryIconPill("ทางลัด", Icons.Rounded.Apps, false, true, onToggleQuickPanel, Modifier.weight(0.75f))
                                val isMuted = orbState == OrbState.MUTED
                                SecondaryIconPill(
                                    if (isMuted) "เปิดเสียง" else "ปิดเสียง",
                                    if (isMuted) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                                    isMuted,
                                    true,
                                    onOrbDoubleTap,
                                    Modifier.weight(0.75f)
                                )
                                SecondaryIconPill(
                                    if (canType) "พิมพ์" else "ล็อก",
                                    Icons.Rounded.Keyboard,
                                    showTyping,
                                    canType,
                                    { showTyping = !showTyping },
                                    Modifier.weight(0.7f)
                                )
                            }

                            if (showTyping && canType) {
                                Spacer(Modifier.height(12.dp))
                                TypingCommandBar(draft, { draft = it }) {
                                    if (draft.isNotBlank()) {
                                        onQuickVoiceText(draft)
                                        draft = ""
                                        showTyping = false
                                    }
                                }
                            }
                        }

                        // Right 44%: Prominent Sapphire Voice Orb (160dp)
                        Box(
                            modifier = Modifier
                                .weight(0.44f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            VoiceOrb(
                                state = orbState,
                                visualSize = 160.dp,
                                hitSize = 176.dp,
                                onTap = onOrbTap,
                                onDoubleTap = onOrbDoubleTap,
                                onLongPress = onOrbLongPress
                            )
                        }
                    }
                }
            }
        } else {
            // Sapphire Mobile Portrait: Greeting TOP, Orb CENTER (152dp), Primary + Quick Buttons UNDER Orb
            val scrollState = rememberScrollState()
            LaunchedEffect(scrollState.value) {
                onHeroOrbVisibilityChanged(scrollState.value < 180)
            }

            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(30.dp),
                color = AttoTokens.SurfaceCard,
                border = BorderStroke(1.dp, AttoTokens.BorderStrong)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    StateBadgePill(orbState, settings.drivingMode)

                    Text(
                        text = greeting,
                        color = AttoTokens.TextPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold
                    )

                    Text(
                        text = caption,
                        color = AttoTokens.TextSecondary,
                        fontSize = 14.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(4.dp))

                    VoiceOrb(
                        state = orbState,
                        visualSize = 156.dp,
                        hitSize = 172.dp,
                        onTap = onOrbTap,
                        onDoubleTap = onOrbDoubleTap,
                        onLongPress = onOrbLongPress
                    )

                    TimerBadgeRow(activeTimers)

                    PrimaryTalkButton(
                        isActive = isActiveTalk,
                        onClick = onOrbTap,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SecondaryIconPill("ทางลัด", Icons.Rounded.Apps, false, true, onToggleQuickPanel, Modifier.weight(1f))
                        val isMuted = orbState == OrbState.MUTED
                        SecondaryIconPill(
                            if (isMuted) "เปิดเสียง" else "ปิดเสียง",
                            if (isMuted) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                            isMuted,
                            true,
                            onOrbDoubleTap,
                            Modifier.weight(1f)
                        )
                        SecondaryIconPill(
                            if (canType) "พิมพ์" else "ล็อกขับ",
                            Icons.Rounded.Keyboard,
                            showTyping,
                            canType,
                            { showTyping = !showTyping },
                            Modifier.weight(1f)
                        )
                    }

                    if (showTyping && canType) {
                        TypingCommandBar(draft, { draft = it }) {
                            if (draft.isNotBlank()) {
                                onQuickVoiceText(draft)
                                draft = ""
                                showTyping = false
                            }
                        }
                    }

                    // Compact quick voice suggestions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VoicePromptChip("ตั้งแอร์ 23°", Modifier.weight(1f)) { onQuickVoiceText("ตั้งแอร์ 23 องศา") }
                        VoicePromptChip("หาที่ชาร์จ EV", Modifier.weight(1f)) { onQuickVoiceText("หาสถานีชาร์จ EV ใกล้ฉัน") }
                        VoicePromptChip("เช็กสถานะรถ", Modifier.weight(1f)) { onQuickVoiceText("เช็กสถานะรถหน่อย") }
                    }
                }
            }
        }
    }
}

@Composable
private fun StateBadgePill(orbState: OrbState, mode: DrivingMode) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = AttoTokens.SurfaceElevated,
        border = BorderStroke(1.dp, AttoTokens.BorderHair)
    ) {
        val text = if (mode == DrivingMode.PASSENGER && orbState == OrbState.IDLE) {
            "โหมดผู้โดยสาร · พร้อมฟัง"
        } else {
            orbStateThaiLabel(orbState)
        }
        Text(
            text = text,
            color = when (orbState) {
                OrbState.SPEAKING, OrbState.WAKE_HEARD -> AttoTokens.StatusOk
                OrbState.ALERT -> AttoTokens.StatusWarn
                OrbState.ERROR -> AttoTokens.StatusDanger
                else -> AttoTokens.AccentPrimary
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun TimerBadgeRow(activeTimers: List<ActiveTimer>) {
    if (activeTimers.isEmpty()) return
    val t = activeTimers.first()
    val mm = t.remainingSec / 60
    val ss = t.remainingSec % 60
    Spacer(Modifier.height(6.dp))
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = AttoTokens.StatusWarn.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, AttoTokens.StatusWarn)
    ) {
        Text(
            text = "⏱ ${t.label} %02d:%02d".format(mm, ss),
            color = AttoTokens.StatusWarn,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun PrimaryTalkButton(isActive: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (isActive) AttoTokens.StatusOk else AttoTokens.AccentPrimary
        ),
        modifier = modifier.height(58.dp)
    ) {
        Icon(
            imageVector = if (isActive) Icons.Rounded.Stop else Icons.Rounded.Mic,
            contentDescription = null,
            tint = AttoTokens.OnAccentDark,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (isActive) "หยุดฟัง" else "เริ่มคุย",
            color = AttoTokens.OnAccentDark,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun SecondaryIconPill(
    label: String,
    icon: ImageVector,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    Surface(
        modifier = modifier
            .height(58.dp)
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = when {
            !enabled -> AttoTokens.BgCanvas.copy(alpha = 0.6f)
            active -> AttoTokens.AccentPrimary.copy(alpha = 0.22f)
            else -> AttoTokens.SurfaceElevated
        },
        border = BorderStroke(1.dp, if (active) AttoTokens.AccentPrimary else AttoTokens.BorderHair)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = when {
                    !enabled -> AttoTokens.TextMuted
                    active -> AttoTokens.AccentPrimary
                    else -> AttoTokens.TextPrimary
                },
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                color = if (enabled) AttoTokens.TextPrimary else AttoTokens.TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TypingCommandBar(draft: String, onDraftChange: (String) -> Unit, onSend: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            singleLine = true,
            placeholder = { Text("พิมพ์คำสั่ง เช่น ตั้งแอร์ 23 หรือ หาที่ชาร์จ", color = AttoTokens.TextMuted, fontSize = 13.sp) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AttoTokens.AccentPrimary,
                unfocusedBorderColor = AttoTokens.BorderHair,
                focusedTextColor = AttoTokens.TextPrimary,
                unfocusedTextColor = AttoTokens.TextPrimary
            ),
            modifier = Modifier.weight(1f)
        )
        Button(
            onClick = onSend,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AttoTokens.AccentPrimary),
            modifier = Modifier.size(56.dp)
        ) {
            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "ส่ง", tint = AttoTokens.OnAccentDark)
        }
    }
}

@Composable
private fun VoicePromptChip(label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier
            .height(44.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = AttoTokens.SurfaceElevated,
        border = BorderStroke(1.dp, AttoTokens.BorderHair)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(label, color = AttoTokens.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
