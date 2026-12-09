package com.bgd.linkcam.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bgd.linkcam.core.common.logger.AppLogger
import com.bgd.linkcam.core.model.CameraLensFacing
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.VideoFpsPreset
import com.bgd.linkcam.core.model.VideoResolutionPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 基于 Jetpack DataStore 的摄像端采集与网络配置持久化数据源
 *
 * 负责持久化设备名称、信令监听端口、分辨率、帧率及默认镜头方向，
 * 避免旧手机重启或应用重建后重新配置参数。
 */
@Singleton
class CameraConfigDataSource @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {

    /** 响应式暴露当前摄像端配置 */
    val cameraConfig: Flow<CameraStreamConfig> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                AppLogger.e(TAG, "读取摄像端 DataStore 配置失败，已回退至默认配置", exception)
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val resolution = prefs[KEY_RESOLUTION]
                ?.let { name -> runCatching { VideoResolutionPreset.valueOf(name) }.getOrNull() }
                ?: VideoResolutionPreset.HD_720P
            val fps = prefs[KEY_FPS]
                ?.let { name -> runCatching { VideoFpsPreset.valueOf(name) }.getOrNull() }
                ?: VideoFpsPreset.FPS_25
            val lensFacing = prefs[KEY_LENS_FACING]
                ?.let { name -> runCatching { CameraLensFacing.valueOf(name) }.getOrNull() }
                ?: CameraLensFacing.BACK
            val port = (prefs[KEY_SIGNALING_PORT] ?: CameraStreamConfig.DEFAULT_SIGNALING_PORT)
                .coerceIn(CameraStreamConfig.MIN_PORT, CameraStreamConfig.MAX_PORT)
            val deviceName = prefs[KEY_DEVICE_NAME]
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: CameraStreamConfig.DEFAULT_DEVICE_NAME

            CameraStreamConfig(
                deviceName = deviceName,
                signalingPort = port,
                resolution = resolution,
                fps = fps,
                lensFacing = lensFacing,
            )
        }

    /** 更新局域网广播设备名称 */
    suspend fun setDeviceName(name: String) {
        val sanitized = name.trim().ifEmpty { CameraStreamConfig.DEFAULT_DEVICE_NAME }
        dataStore.edit { prefs ->
            prefs[KEY_DEVICE_NAME] = sanitized
        }
    }

    /** 更新局域网信令服务监听端口 */
    suspend fun setSignalingPort(port: Int) {
        val validPort = port.coerceIn(CameraStreamConfig.MIN_PORT, CameraStreamConfig.MAX_PORT)
        dataStore.edit { prefs ->
            prefs[KEY_SIGNALING_PORT] = validPort
        }
    }

    /** 更新视频分辨率预设 */
    suspend fun setResolution(resolution: VideoResolutionPreset) {
        dataStore.edit { prefs ->
            prefs[KEY_RESOLUTION] = resolution.name
        }
    }

    /** 更新视频帧率预设 */
    suspend fun setFps(fps: VideoFpsPreset) {
        dataStore.edit { prefs ->
            prefs[KEY_FPS] = fps.name
        }
    }

    /** 更新默认镜头朝向 */
    suspend fun setLensFacing(lensFacing: CameraLensFacing) {
        dataStore.edit { prefs ->
            prefs[KEY_LENS_FACING] = lensFacing.name
        }
    }

    private companion object {
        const val TAG = "CameraConfigDS"
        val KEY_DEVICE_NAME = stringPreferencesKey("camera_device_name")
        val KEY_SIGNALING_PORT = intPreferencesKey("camera_signaling_port")
        val KEY_RESOLUTION = stringPreferencesKey("camera_resolution_preset")
        val KEY_FPS = stringPreferencesKey("camera_fps_preset")
        val KEY_LENS_FACING = stringPreferencesKey("camera_lens_facing")
    }
}
