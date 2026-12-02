package com.attoai.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.attoai.app.core.CarPollPolicy
import kotlinx.coroutines.delay

/**
 * "อัปเดตล่าสุด: 3 วิที่แล้ว" plus, when the poll is failing, an amber "ข้อมูลค้าง" line with a
 * retry button. Deliberately a quiet 1 s text tick — no animation, no flashing.
 */
@Composable
fun CarUpdatedLine(
    updatedAtMs: Long?,
    stale: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(updatedAtMs, stale) {
        // Ticks once a second only while this line is actually composed (i.e. dashboard on screen).
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(500L)
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val text = if (stale) {
            CarPollPolicy.staleBannerText(updatedAtMs, nowMs)
        } else {
            CarPollPolicy.lastUpdatedLabel(updatedAtMs, nowMs)
        }
        Text(
            text = text,
            color = if (stale) AttoTokens.StatusWarn else AttoTokens.TextMuted,
            fontSize = 11.sp,
            fontWeight = if (stale) FontWeight.SemiBold else FontWeight.Normal
        )
        if (stale) {
            Text(
                text = "ลองใหม่",
                color = AttoTokens.AccentPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(AttoTokens.AccentPrimary.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                    .clickable { onRetry() }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}
