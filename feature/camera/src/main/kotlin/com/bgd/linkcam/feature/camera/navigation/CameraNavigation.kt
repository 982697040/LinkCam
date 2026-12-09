package com.bgd.linkcam.feature.camera.navigation

import androidx.navigation3.runtime.NavKey
import com.bgd.linkcam.core.ui.navigation.EntryProviderInstaller
import com.bgd.linkcam.feature.camera.CameraRoute
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.multibindings.IntoSet
import kotlinx.serialization.Serializable

/**
 * 摄像端主控台 Navigation 3 类型安全路由键
 */
@Serializable
data object CameraRouteKey : NavKey

/**
 * 摄像端主控台 Hilt 路由自动注册模块
 */
@Module
@InstallIn(ActivityRetainedComponent::class)
object CameraNavigationModule {

    @IntoSet
    @Provides
    fun provideCameraEntryProviderInstaller(): EntryProviderInstaller = { _ ->
        entry<CameraRouteKey> {
            CameraRoute()
        }
    }
}
