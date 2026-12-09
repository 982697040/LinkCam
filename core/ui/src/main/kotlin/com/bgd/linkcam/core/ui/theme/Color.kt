package com.bgd.linkcam.core.ui.theme

import androidx.compose.ui.graphics.Color

// ==============================================================================
// 企业级品牌色板 Token（Material 3 浅色 / 深色语义色彩体系）
// 业务页面禁止硬编码十六进制色值，必须统一通过 MaterialTheme.colorScheme 引用。
// ==============================================================================

// ---- 浅色主题色板 ----
val BrandPrimaryLight = Color(0xFF1A56DB)
val BrandOnPrimaryLight = Color(0xFFFFFFFF)
val BrandPrimaryContainerLight = Color(0xFFDCE6FF)
val BrandOnPrimaryContainerLight = Color(0xFF001A4D)

val BrandSecondaryLight = Color(0xFF475569)
val BrandOnSecondaryLight = Color(0xFFFFFFFF)
val BrandSecondaryContainerLight = Color(0xFFE2E8F0)
val BrandOnSecondaryContainerLight = Color(0xFF0F172A)

val BrandTertiaryLight = Color(0xFF0D9488)
val BrandOnTertiaryLight = Color(0xFFFFFFFF)
val BrandTertiaryContainerLight = Color(0xFFCCFBF1)
val BrandOnTertiaryContainerLight = Color(0xFF042F2E)

val BrandBackgroundLight = Color(0xFFF8FAFC)
val BrandOnBackgroundLight = Color(0xFF0F172A)
val BrandSurfaceLight = Color(0xFFFFFFFF)
val BrandOnSurfaceLight = Color(0xFF0F172A)
val BrandSurfaceVariantLight = Color(0xFFF1F5F9)
val BrandOnSurfaceVariantLight = Color(0xFF475569)
val BrandOutlineLight = Color(0xFFCBD5E1)

val BrandErrorLight = Color(0xFFDC2626)
val BrandOnErrorLight = Color(0xFFFFFFFF)

// ---- 深色主题色板 ----
val BrandPrimaryDark = Color(0xFF93B4FF)
val BrandOnPrimaryDark = Color(0xFF002C7A)
val BrandPrimaryContainerDark = Color(0xFF0F3FA8)
val BrandOnPrimaryContainerDark = Color(0xFFDCE6FF)

val BrandSecondaryDark = Color(0xFFCBD5E1)
val BrandOnSecondaryDark = Color(0xFF1E293B)
val BrandSecondaryContainerDark = Color(0xFF334155)
val BrandOnSecondaryContainerDark = Color(0xFFF1F5F9)

val BrandTertiaryDark = Color(0xFF5EEAD4)
val BrandOnTertiaryDark = Color(0xFF003832)
val BrandTertiaryContainerDark = Color(0xFF0F766E)
val BrandOnTertiaryContainerDark = Color(0xFFCCFBF1)

val BrandBackgroundDark = Color(0xFF0B1120)
val BrandOnBackgroundDark = Color(0xFFF8FAFC)
val BrandSurfaceDark = Color(0xFF111827)
val BrandOnSurfaceDark = Color(0xFFF8FAFC)
val BrandSurfaceVariantDark = Color(0xFF1E293B)
val BrandOnSurfaceVariantDark = Color(0xFF94A3B8)
val BrandOutlineDark = Color(0xFF334155)

val BrandErrorDark = Color(0xFFF87171)
val BrandOnErrorDark = Color(0xFF450A0A)

// ---- 摄像端取景器与省电黑屏语义色 Token ----
object CameraHudColors {
    /** 取景器无信号时的深色渐变背景起止色 */
    val ViewfinderBackdropTop = Color(0xFF0F172A)
    val ViewfinderBackdropMiddle = Color(0xFF1E293B)
    val ViewfinderBackdropBottom = Color(0xFF0B1120)

    /** 伪黑屏 OLED 纯黑背景（像素关闭省电） */
    val PowerSavePureBlack = Color(0xFF000000)

    /** 取景器浮层半透明深色底板与文字色 */
    val HudScrim = Color(0x8C000000)
    val HudDockScrim = Color(0xAD000000)
    val HudOnScrim = Color(0xFFFFFFFF)
    val HudOnScrimMuted = Color(0xB8FFFFFF)
    val HudControlInactive = Color(0x1FFFFFFF)

    /** 监控状态语义指示色 */
    val StatusLiveRed = Color(0xFFEF4444)
    val StatusStopAction = Color(0xFFDC2626)
    val StatusOnlineGreen = Color(0xFF22C55E)
    val StatusStandbyAmber = Color(0xFFF59E0B)
    val StatusWifiAccent = Color(0xFF5EEAD4)
    val StatusBadgeContainer = Color(0xD90F766E)
    val StatusBadgeText = Color(0xFFCCFBF1)
}
