// ==============================================================================
// :feature:camera 局域网监控摄像端主控台业务模块
// 职责：相机权限引导、全屏本地预览与悬浮 HUD、伪黑屏防烧屏省电模式及采集参数设置。
// ==============================================================================

plugins {
    alias(libs.plugins.linkcam.android.feature)
}

android {
    namespace = "com.bgd.linkcam.feature.camera"
}
