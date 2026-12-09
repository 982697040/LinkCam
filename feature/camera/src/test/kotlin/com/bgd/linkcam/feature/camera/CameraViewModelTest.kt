package com.bgd.linkcam.feature.camera

import android.content.Context
import android.view.View
import app.cash.turbine.test
import com.bgd.linkcam.core.common.i18n.UiText
import com.bgd.linkcam.core.data.repository.CameraConfigRepository
import com.bgd.linkcam.core.data.repository.CameraMonitorRepository
import com.bgd.linkcam.core.model.CameraLensFacing
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.MonitorServicePhase
import com.bgd.linkcam.core.model.MonitorSessionState
import com.bgd.linkcam.core.model.SignalingMessage
import com.bgd.linkcam.core.model.VideoFpsPreset
import com.bgd.linkcam.core.model.VideoResolutionPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [CameraViewModel] 核心 MVI 状态流转与信令协议序列化单元测试
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CameraViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeMonitorRepository: FakeCameraMonitorRepository
    private lateinit var fakeConfigRepository: FakeCameraConfigRepository
    private lateinit var viewModel: CameraViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeMonitorRepository = FakeCameraMonitorRepository()
        fakeConfigRepository = FakeCameraConfigRepository()
        viewModel = CameraViewModel(
            monitorRepository = fakeMonitorRepository,
            configRepository = fakeConfigRepository,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `授予权限且页面可见后应自动启动本地相机预览`() = runTest {
        viewModel.onIntent(CameraUiIntent.OnScreenResumed)
        viewModel.onIntent(CameraUiIntent.OnPermissionsUpdated(granted = true))
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.hasRequiredPermissions)
        assertEquals(MonitorServicePhase.PREVIEW_ONLY, viewModel.uiState.value.session.phase)
    }

    @Test
    fun `进入伪黑屏模式会自动关闭设置抽屉并支持退出`() = runTest {
        viewModel.onIntent(CameraUiIntent.OpenSettings)
        assertTrue(viewModel.uiState.value.isSettingsSheetVisible)

        viewModel.onIntent(CameraUiIntent.EnterPowerSaveBlackScreen)
        assertTrue(viewModel.uiState.value.isPowerSaveBlackScreen)
        assertFalse(viewModel.uiState.value.isSettingsSheetVisible)

        viewModel.onIntent(CameraUiIntent.ExitPowerSaveBlackScreen)
        assertFalse(viewModel.uiState.value.isPowerSaveBlackScreen)
    }

    @Test
    fun `输入非法端口号时应拦截保存并发送错误提示`() = runTest {
        viewModel.uiEffect.test {
            viewModel.onIntent(
                CameraUiIntent.UpdateNetworkSettings(
                    deviceName = "客厅监控",
                    portText = "80",
                ),
            )
            advanceUntilIdle()

            val effect = awaitItem() as CameraUiEffect.ShowMessage
            val uiText = effect.message as UiText.StringResource
            assertEquals(R.string.camera_port_invalid, uiText.resId)
            assertEquals(CameraStreamConfig.DEFAULT_SIGNALING_PORT, viewModel.uiState.value.config.signalingPort)
        }
    }

    @Test
    fun `保存合法设备名和端口后配置流应即时更新`() = runTest {
        viewModel.onIntent(
            CameraUiIntent.UpdateNetworkSettings(
                deviceName = "书房监控",
                portText = "9090",
            ),
        )
        advanceUntilIdle()

        assertEquals("书房监控", viewModel.uiState.value.config.deviceName)
        assertEquals(9090, viewModel.uiState.value.config.signalingPort)
    }

    @Test
    fun `信令协议 JSON 序列化与反序列化应保持字段与类型标识一致`() {
        val json = Json { ignoreUnknownKeys = true }
        val original: SignalingMessage = SignalingMessage.DeviceStatus(
            batteryPercent = 86,
            isCharging = true,
            lensFacing = CameraLensFacing.BACK,
            torchEnabled = false,
            micMuted = true,
        )

        val encoded = json.encodeToString(SignalingMessage.serializer(), original)
        assertTrue(encoded.contains("\"type\":\"status\""))

        val decoded = json.decodeFromString(SignalingMessage.serializer(), encoded)
        assertEquals(original, decoded)
    }
}

private class FakeCameraMonitorRepository : CameraMonitorRepository {

    private val _sessionState = MutableStateFlow(
        MonitorSessionState(localIpAddress = "192.168.1.105"),
    )
    override val sessionState: StateFlow<MonitorSessionState> = _sessionState.asStateFlow()

    override fun startPreview(config: CameraStreamConfig) {
        _sessionState.update {
            it.copy(
                phase = MonitorServicePhase.PREVIEW_ONLY,
                signalingPort = config.signalingPort,
            )
        }
    }

    override fun stopPreview() {
        _sessionState.update { it.copy(phase = MonitorServicePhase.IDLE) }
    }

    override fun toggleMonitoringService(config: CameraStreamConfig) {
        _sessionState.update { current ->
            if (current.isServiceActive) {
                current.copy(phase = MonitorServicePhase.PREVIEW_ONLY, startedAtEpochMs = null)
            } else {
                current.copy(
                    phase = MonitorServicePhase.LISTENING,
                    signalingPort = config.signalingPort,
                    startedAtEpochMs = 1_000L,
                )
            }
        }
    }

    override fun updateStreamConfig(config: CameraStreamConfig) {
        _sessionState.update { it.copy(signalingPort = config.signalingPort) }
    }

    override fun switchCamera() {
        _sessionState.update {
            it.copy(
                lensFacing = if (it.lensFacing == CameraLensFacing.BACK) {
                    CameraLensFacing.FRONT
                } else {
                    CameraLensFacing.BACK
                },
            )
        }
    }

    override fun toggleTorch(): Boolean = false

    override fun toggleMicMute() {
        _sessionState.update { it.copy(isMicMuted = !it.isMicMuted) }
    }

    override fun refreshNetworkAddress() = Unit

    override fun createPreviewView(context: Context): View = throw UnsupportedOperationException()

    override fun attachPreviewView(view: View) = Unit

    override fun detachPreviewView(view: View, releaseRenderer: Boolean) = Unit
}

private class FakeCameraConfigRepository : CameraConfigRepository {

    private val _cameraConfig = MutableStateFlow(CameraStreamConfig())
    override val cameraConfig: Flow<CameraStreamConfig> = _cameraConfig.asStateFlow()

    override suspend fun setDeviceName(name: String) {
        _cameraConfig.update { it.copy(deviceName = name) }
    }

    override suspend fun setSignalingPort(port: Int) {
        _cameraConfig.update { it.copy(signalingPort = port) }
    }

    override suspend fun setResolution(resolution: VideoResolutionPreset) {
        _cameraConfig.update { it.copy(resolution = resolution) }
    }

    override suspend fun setFps(fps: VideoFpsPreset) {
        _cameraConfig.update { it.copy(fps = fps) }
    }

    override suspend fun setLensFacing(lensFacing: CameraLensFacing) {
        _cameraConfig.update { it.copy(lensFacing = lensFacing) }
    }
}
