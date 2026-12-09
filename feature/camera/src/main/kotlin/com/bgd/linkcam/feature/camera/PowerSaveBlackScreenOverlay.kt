package com.bgd.linkcam.feature.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bgd.linkcam.core.ui.theme.CameraHudColors
import com.bgd.linkcam.core.ui.theme.LocalAppSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 伪黑屏防烧屏省电覆盖层
 *
 * 设计要点：
 * 1. OLED 纯黑背景（`#000000`），配合宿主窗口最低亮度，使挂机功耗接近真息屏且规避部分 ROM 锁屏杀相机策略。
 * 2. 每 60 秒按预设轨迹微移中心文字偏移量，防止长期挂机导致 OLED 烧屏。
 * 3. 拦截单击防止误触唤醒，仅双击屏幕任意位置退出省电模式。
 */
@Composable
internal fun PowerSaveBlackScreenOverlay(
    isServiceActive: Boolean,
    connectedViewers: Int,
    batteryPercent: Int,
    isCharging: Boolean,
    signalingUrl: String?,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    var clockText by remember { mutableStateOf(formatCurrentClock()) }
    var shiftStep by remember { mutableIntStateOf(0) }

    // 每 30 秒刷新时钟，每 60 秒微移防烧屏像素位置
    LaunchedEffect(Unit) {
        var tick = 0
        while (isActive) {
            delay(30_000L)
            tick += 1
            clockText = formatCurrentClock()
            if (tick % 2 == 0) {
                shiftStep = (shiftStep + 1) % BURN_IN_SHIFT_OFFSETS.size
            }
        }
    }

    val (shiftX, shiftY) = BURN_IN_SHIFT_OFFSETS[shiftStep]

    val statusText = when {
        isServiceActive && isCharging -> stringResource(
            R.string.camera_black_screen_status_charging,
            connectedViewers,
            batteryPercent,
        )
        isServiceActive -> stringResource(
            R.string.camera_black_screen_status_active,
            connectedViewers,
            batteryPercent,
        )
        else -> stringResource(
            R.string.camera_black_screen_status_preview,
            batteryPercent,
        )
    }

    val indicatorColor = if (isServiceActive) {
        CameraHudColors.StatusOnlineGreen.copy(alpha = 0.55f)
    } else {
        CameraHudColors.StatusStandbyAmber.copy(alpha = 0.45f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CameraHudColors.PowerSavePureBlack)
            .pointerInput(onExit) {
                detectTapGestures(
                    onDoubleTap = { onExit() },
                )
            },
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .offset { IntOffset(shiftX, shiftY) }
                .padding(horizontal = spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Text(
                text = clockText,
                color = CameraHudColors.HudOnScrim.copy(alpha = 0.22f),
                fontSize = 56.sp,
                fontWeight = FontWeight.Light,
                fontFamily = FontFamily.Monospace,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(indicatorColor),
                )
                Text(
                    text = statusText,
                    color = CameraHudColors.HudOnScrim.copy(alpha = 0.30f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }

            if (signalingUrl != null) {
                Text(
                    text = signalingUrl,
                    color = CameraHudColors.HudOnScrim.copy(alpha = 0.18f),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        Text(
            text = stringResource(R.string.camera_black_screen_exit_hint),
            color = CameraHudColors.HudOnScrim.copy(alpha = 0.22f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = spacing.lg, vertical = spacing.xxl),
        )
    }
}

private fun formatCurrentClock(): String {
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
}

/** 轻量循环像素偏移表（单位 px），用于 OLED 防烧屏 */
private val BURN_IN_SHIFT_OFFSETS: List<Pair<Int, Int>> = listOf(
    0 to 0,
    18 to -24,
    -20 to 16,
    24 to 20,
    -16 to -20,
    12 to 28,
)
