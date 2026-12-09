package com.bgd.linkcam.core.data.repository

import com.bgd.linkcam.core.database.datastore.CameraConfigDataSource
import com.bgd.linkcam.core.model.CameraLensFacing
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.VideoFpsPreset
import com.bgd.linkcam.core.model.VideoResolutionPreset
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [CameraConfigRepository] 默认实现，桥接 DataStore 持久化数据源
 */
@Singleton
class DefaultCameraConfigRepository @Inject constructor(
    private val dataSource: CameraConfigDataSource,
) : CameraConfigRepository {

    override val cameraConfig: Flow<CameraStreamConfig> = dataSource.cameraConfig

    override suspend fun setDeviceName(name: String) {
        dataSource.setDeviceName(name)
    }

    override suspend fun setSignalingPort(port: Int) {
        dataSource.setSignalingPort(port)
    }

    override suspend fun setResolution(resolution: VideoResolutionPreset) {
        dataSource.setResolution(resolution)
    }

    override suspend fun setFps(fps: VideoFpsPreset) {
        dataSource.setFps(fps)
    }

    override suspend fun setLensFacing(lensFacing: CameraLensFacing) {
        dataSource.setLensFacing(lensFacing)
    }
}
