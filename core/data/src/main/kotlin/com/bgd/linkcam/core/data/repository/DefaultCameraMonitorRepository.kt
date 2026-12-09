package com.bgd.linkcam.core.data.repository

import android.content.Context
import android.view.View
import com.bgd.linkcam.core.media.camera.CameraMonitorController
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.MonitorSessionState
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [CameraMonitorRepository] 默认实现，委托至 `:core:media` 的 [CameraMonitorController]
 */
@Singleton
class DefaultCameraMonitorRepository @Inject constructor(
    private val controller: CameraMonitorController,
) : CameraMonitorRepository {

    override val sessionState: StateFlow<MonitorSessionState> = controller.sessionState

    override fun startPreview(config: CameraStreamConfig) {
        controller.startPreview(config)
    }

    override fun stopPreview() {
        controller.stopPreview()
    }

    override fun toggleMonitoringService(config: CameraStreamConfig) {
        controller.toggleMonitoringService(config)
    }

    override fun updateStreamConfig(config: CameraStreamConfig) {
        controller.updateStreamConfig(config)
    }

    override fun switchCamera() {
        controller.switchCamera()
    }

    override fun toggleTorch(): Boolean = controller.toggleTorch()

    override fun toggleMicMute() {
        controller.toggleMicMute()
    }

    override fun refreshNetworkAddress() {
        controller.refreshNetworkAddress()
    }

    override fun createPreviewView(context: Context): View = controller.createPreviewView(context)

    override fun attachPreviewView(view: View) {
        controller.attachPreviewView(view)
    }

    override fun detachPreviewView(view: View, releaseRenderer: Boolean) {
        controller.detachPreviewView(view, releaseRenderer)
    }
}
