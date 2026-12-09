// ==============================================================================
// :core:database 本地持久化基础设施模块
// 统一管理 Room 关系型数据库（结构化业务数据缓存）与 DataStore Preferences（轻量级偏好配置）。
// ==============================================================================

plugins {
    alias(libs.plugins.linkcam.android.library)
    alias(libs.plugins.linkcam.android.hilt)
    alias(libs.plugins.linkcam.android.room)
}

android {
    namespace = "com.bgd.linkcam.core.database"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.model)
    implementation(libs.androidx.datastore.preferences)
}
