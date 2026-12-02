package com.attoai.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.DrivingMode

@Composable
fun QuickPanelCard(
    snapshot: CarSnapshot,
    settings: AppSettings,
    onClose: () -> Unit,
    onToggleMode: () -> Unit,
    onAcToggle: () -> Unit,
    onWindowsClose: () -> Unit,
    onStatusCheck: () -> Unit,
    onOpenMaps: () -> Unit,
    onMediaToggle: () -> Unit,
    onOpenSettings: () -> Unit,
    onTalkNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.widthIn(min = 320.dp, max = 440.dp),
        shape = RoundedCornerShape(26.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderStrong)
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("ทางลัด attoAI", color = AttoTokens.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (settings.drivingMode == DrivingMode.PASSENGER) AttoTokens.StatusOk.copy(alpha = 0.2f) else AttoTokens.SurfaceElevated,
                        border = BorderStroke(1.dp, AttoTokens.BorderStrong),
                        modifier = Modifier.clickable(onClick = onToggleMode)
                    ) {
                        Text(
                            text = if (settings.drivingMode == DrivingMode.PASSENGER) "โหมดผู้โดยสาร" else "โหมดคนขับ",
                            color = AttoTokens.AccentPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = AttoTokens.SurfaceElevated,
                        modifier = Modifier.clickable(onClick = onClose)
                    ) {
                        Text("ปิด", color = AttoTokens.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickGridCell(if (snapshot.acOn == true) "ปิดแอร์" else "เปิดแอร์", Modifier.weight(1f), onAcToggle)
                QuickGridCell("ปิดกระจก", Modifier.weight(1f), onWindowsClose)
                QuickGridCell("เช็กสถานะ", Modifier.weight(1f), onStatusCheck)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickGridCell("แผนที่/EV", Modifier.weight(1f), onOpenMaps)
                QuickGridCell("เล่น/หยุดเพลง", Modifier.weight(1f), onMediaToggle)
                QuickGridCell("ตั้งค่า", Modifier.weight(1f), onOpenSettings)
            }

            Spacer(Modifier.height(2.dp))
            Button(
                onClick = onTalkNow,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AttoTokens.AccentPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("คุยกับ attoAI ตอนนี้", color = AttoTokens.OnAccentDark, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun QuickGridCell(label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier
            .height(58.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = AttoTokens.SurfaceElevated,
        border = BorderStroke(1.dp, AttoTokens.BorderHair)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(label, color = AttoTokens.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}
