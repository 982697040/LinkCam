package com.bgd.linkcam.core.media.di

import com.bgd.linkcam.core.media.camera.CameraMonitorController
import com.bgd.linkcam.core.media.camera.WebRtcCameraMonitorController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 媒体核心层 Hilt 依赖注入绑定模块
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class MediaModule {

    @Binds
    @Singleton
    abstract fun bindCameraMonitorController(
        impl: WebRtcCameraMonitorController,
    ): CameraMonitorController
}
