// ==============================================================================
// :core:media 音视频采集、WebRTC 引擎与局域网信令核心模块
// 职责：封装 WebRTC 本地预览/推流、音频对讲控制、局域网 IP 解析与后续信令/前台保活服务。
// ==============================================================================

plugins {
    alias(libs.plugins.linkcam.android.library)
    alias(libs.plugins.linkcam.android.hilt)
}

android {
    namespace = "com.bgd.linkcam.core.media"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.model)

    implementation(libs.stream.webrtc.android)
    implementation(libs.java.websocket)
    implementation(libs.kotlinx.serialization.json)
}
