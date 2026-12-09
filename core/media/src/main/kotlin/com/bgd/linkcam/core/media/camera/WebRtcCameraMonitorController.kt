package com.bgd.linkcam.core.media.camera

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.view.View
import com.bgd.linkcam.core.common.logger.AppLogger
import com.bgd.linkcam.core.media.network.LanAddressResolver
import com.bgd.linkcam.core.media.network.LanNsdAdvertiser
import com.bgd.linkcam.core.media.signaling.LanSignalingListener
import com.bgd.linkcam.core.media.signaling.LanSignalingServerManager
import com.bgd.linkcam.core.model.CameraLensFacing
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.MonitorServicePhase
import com.bgd.linkcam.core.model.MonitorSessionState
import com.bgd.linkcam.core.model.SignalingMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 基于 WebRTC 的摄像端采集、局域网信令服务与 NSD 广播核心控制器
 *
 * 设计要点：
 * 1. 全应用复用同一 [EglBase] 与 [PeerConnectionFactory]，阶段 3 接入 `PeerConnection` 与音频对讲时
 *    直接复用当前 [VideoTrack]，无需重启相机。
 * 2. 开启监控服务时自动启动内嵌 WebSocket 信令服务端，并在端口绑定成功后注册 `_linkcam._tcp.` NSD 广播。
 * 3. 查看端握手成功后立即同步设备电量/镜头/补光灯/静音状态，并实时响应远程控制指令（切镜头、补光灯、静音）。
 * 4. 本地预览视图（[SurfaceViewRenderer]）与底层采集管线解耦：进伪黑屏或退后台仅解绑绘制，不断采集。
 */
@Singleton
class WebRtcCameraMonitorController @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val lanAddressResolver: LanAddressResolver,
    private val signalingServerManager: LanSignalingServerManager,
    private val nsdAdvertiser: LanNsdAdvertiser,
) : CameraMonitorController {

    private val lock = Any()
    private val factoryInitialized = AtomicBoolean(false)

    private var eglBase: EglBase? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var activeCameraId: String? = null
    private var isCapturing: Boolean = false
    private var activeConfig: CameraStreamConfig = CameraStreamConfig()

    private var attachedRenderer: SurfaceViewRenderer? = null
    private val initializedRenderers = mutableSetOf<Int>()

    private val _sessionState = MutableStateFlow(
        MonitorSessionState(
            localIpAddress = lanAddressResolver.resolveLocalIpv4Address(),
        ),
    )
    override val sessionState: StateFlow<MonitorSessionState> = _sessionState.asStateFlow()

    override fun startPreview(config: CameraStreamConfig) {
        synchronized(lock) {
            activeConfig = config
            val ip = lanAddressResolver.resolveLocalIpv4Address()

            if (isCapturing && videoCapturer != null) {
                applyCaptureFormatLocked(config)
                _sessionState.update { current ->
                    current.copy(
                        localIpAddress = ip,
                        signalingPort = config.signalingPort,
                        phase = if (current.isServiceActive) current.phase else MonitorServicePhase.PREVIEW_ONLY,
                        errorMessage = null,
                    )
                }
                return
            }

            runCatching {
                ensureWebRtcInitializedLocked()
                startCameraCaptureLocked(config)
            }.onSuccess { lensFacing ->
                val torchSupported = hasFlashUnit(activeCameraId) && lensFacing == CameraLensFacing.BACK
                _sessionState.update { current ->
                    current.copy(
                        phase = if (current.isServiceActive) current.phase else MonitorServicePhase.PREVIEW_ONLY,
                        localIpAddress = ip,
                        signalingPort = config.signalingPort,
                        lensFacing = lensFacing,
                        isTorchEnabled = false,
                        isTorchAvailable = torchSupported,
                        errorMessage = null,
                    )
                }
                attachedRenderer?.let { renderer ->
                    renderer.setMirror(lensFacing == CameraLensFacing.FRONT)
                    localVideoTrack?.addSink(renderer)
                }
                AppLogger.i(
                    TAG,
                    "本地相机预览已启动: ${config.resolution.width}x${config.resolution.height}@${config.fps.fps}fps, lens=$lensFacing",
                )
            }.onFailure { throwable ->
                AppLogger.e(TAG, "启动本地相机预览失败", throwable)
                releaseCameraPipelineLocked()
                _sessionState.update { current ->
                    current.copy(
                        phase = MonitorServicePhase.ERROR,
                        localIpAddress = ip,
                        signalingPort = config.signalingPort,
                        errorMessage = throwable.localizedMessage ?: "Camera unavailable",
                    )
                }
            }
        }
    }

    override fun stopPreview() {
        synchronized(lock) {
            if (_sessionState.value.isServiceActive) {
                AppLogger.d(TAG, "监控服务运行中，跳过停止采集以保持后台不断流")
                return
            }
            releaseCameraPipelineLocked()
            _sessionState.update { current ->
                current.copy(
                    phase = MonitorServicePhase.IDLE,
                    isTorchEnabled = false,
                    errorMessage = null,
                )
            }
        }
    }

    override fun toggleMonitoringService(config: CameraStreamConfig) {
        synchronized(lock) {
            activeConfig = config
            val current = _sessionState.value
            if (current.isServiceActive) {
                nsdAdvertiser.stop()
                signalingServerManager.stop()
                _sessionState.update { state ->
                    state.copy(
                        phase = if (isCapturing) MonitorServicePhase.PREVIEW_ONLY else MonitorServicePhase.IDLE,
                        isNsdAdvertising = false,
                        connectedViewers = 0,
                        connectedViewerName = null,
                        isIntercomActive = false,
                        startedAtEpochMs = null,
                        errorMessage = null,
                    )
                }
                AppLogger.i(TAG, "局域网监控服务（信令 + NSD 广播）已停止")
            } else {
                if (!isCapturing) {
                    startPreview(config)
                }
                if (_sessionState.value.phase == MonitorServicePhase.ERROR) {
                    return
                }
                val ip = lanAddressResolver.resolveLocalIpv4Address()
                _sessionState.update { state ->
                    state.copy(
                        phase = MonitorServicePhase.LISTENING,
                        localIpAddress = ip,
                        signalingPort = config.signalingPort,
                        isNsdAdvertising = false,
                        connectedViewers = 0,
                        connectedViewerName = null,
                        startedAtEpochMs = System.currentTimeMillis(),
                        errorMessage = null,
                    )
                }
                signalingServerManager.start(
                    port = config.signalingPort,
                    deviceName = config.deviceName,
                    listener = signalingListener,
                )
                AppLogger.i(
                    TAG,
                    "正在启动局域网监控服务: ws://${ip ?: "offline"}:${config.signalingPort} (name=${config.deviceName})",
                )
            }
        }
    }

    override fun updateStreamConfig(config: CameraStreamConfig) {
        synchronized(lock) {
            val previous = activeConfig
            activeConfig = config
            _sessionState.update { current ->
                current.copy(signalingPort = config.signalingPort)
            }
            if (isCapturing && (previous.resolution != config.resolution || previous.fps != config.fps)) {
                applyCaptureFormatLocked(config)
            }

            if (_sessionState.value.isServiceActive) {
                if (previous.signalingPort != config.signalingPort) {
                    // 监听端口变更：注销旧 NSD 并重启信令服务端，绑定成功后由回调自动重新注册 NSD
                    nsdAdvertiser.stop { advertising ->
                        _sessionState.update { it.copy(isNsdAdvertising = advertising) }
                    }
                    signalingServerManager.start(
                        port = config.signalingPort,
                        deviceName = config.deviceName,
                        listener = signalingListener,
                    )
                } else if (previous.deviceName != config.deviceName) {
                    signalingServerManager.updateDeviceName(config.deviceName)
                    nsdAdvertiser.start(
                        deviceName = config.deviceName,
                        port = config.signalingPort,
                    ) { advertising ->
                        _sessionState.update { it.copy(isNsdAdvertising = advertising) }
                    }
                }
            }
        }
    }

    override fun switchCamera() {
        val capturer = synchronized(lock) { videoCapturer } ?: return
        capturer.switchCamera(
            object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                    val newFacing = if (isFrontCamera) CameraLensFacing.FRONT else CameraLensFacing.BACK
                    synchronized(lock) {
                        activeCameraId = findCameraDeviceName(newFacing)
                        attachedRenderer?.setMirror(isFrontCamera)
                    }
                    val torchSupported = !isFrontCamera && hasFlashUnit(activeCameraId)
                    _sessionState.update { current ->
                        current.copy(
                            lensFacing = newFacing,
                            isTorchEnabled = false,
                            isTorchAvailable = torchSupported,
                        )
                    }
                    pushDeviceStatusToViewer()
                    AppLogger.i(TAG, "已切换摄像头: lens=$newFacing")
                }

                override fun onCameraSwitchError(errorDescription: String?) {
                    AppLogger.w(TAG, "切换摄像头失败: $errorDescription")
                }
            },
        )
    }

    override fun toggleTorch(): Boolean {
        val state = _sessionState.value
        if (state.lensFacing != CameraLensFacing.BACK || !state.isTorchAvailable) {
            return false
        }
        val cameraId = synchronized(lock) { activeCameraId } ?: return false
        val targetEnabled = !state.isTorchEnabled

        val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return false

        return runCatching {
            cameraManager.setTorchMode(cameraId, targetEnabled)
            _sessionState.update { it.copy(isTorchEnabled = targetEnabled) }
            pushDeviceStatusToViewer()
            AppLogger.i(TAG, "补光灯状态已更新: enabled=$targetEnabled")
            true
        }.onFailure { throwable ->
            // 标准 Camera2 独占采集时，部分机型调用 CameraManager.setTorchMode 会返回 CAMERA_IN_USE
            AppLogger.w(TAG, "当前设备在 Camera2 采集期间不支持独立控制补光灯: ${throwable.message}")
        }.getOrDefault(false)
    }

    override fun toggleMicMute() {
        _sessionState.update { current ->
            val muted = !current.isMicMuted
            AppLogger.i(TAG, "麦克风静音状态切换: muted=$muted")
            current.copy(isMicMuted = muted)
        }
        pushDeviceStatusToViewer()
    }

    override fun refreshNetworkAddress() {
        val ip = lanAddressResolver.resolveLocalIpv4Address()
        _sessionState.update { current ->
            current.copy(localIpAddress = ip)
        }
    }

    override fun createPreviewView(context: Context): View {
        val renderer = SurfaceViewRenderer(context)
        synchronized(lock) {
            ensureEglBaseLocked()
            initRendererIfNeededLocked(renderer)
            renderer.setMirror(_sessionState.value.lensFacing == CameraLensFacing.FRONT)
        }
        return renderer
    }

    override fun attachPreviewView(view: View) {
        val renderer = view as? SurfaceViewRenderer ?: return
        synchronized(lock) {
            ensureEglBaseLocked()
            initRendererIfNeededLocked(renderer)
            if (attachedRenderer != null && attachedRenderer !== renderer) {
                localVideoTrack?.removeSink(attachedRenderer)
            }
            attachedRenderer = renderer
            renderer.setMirror(_sessionState.value.lensFacing == CameraLensFacing.FRONT)
            localVideoTrack?.addSink(renderer)
        }
    }

    override fun detachPreviewView(view: View, releaseRenderer: Boolean) {
        val renderer = view as? SurfaceViewRenderer ?: return
        synchronized(lock) {
            runCatching { localVideoTrack?.removeSink(renderer) }
            if (attachedRenderer === renderer) {
                attachedRenderer = null
            }
            if (releaseRenderer) {
                val id = System.identityHashCode(renderer)
                if (initializedRenderers.remove(id)) {
                    runCatching { renderer.release() }
                }
            }
        }
    }

    /** 局域网 WebSocket 信令服务端回调处理器 */
    private val signalingListener = object : LanSignalingListener {

        override fun onServerStarted(boundPort: Int) {
            val deviceName = synchronized(lock) { activeConfig.deviceName }
            val ip = lanAddressResolver.resolveLocalIpv4Address()
            _sessionState.update { current ->
                current.copy(
                    localIpAddress = ip,
                    signalingPort = boundPort,
                    errorMessage = null,
                )
            }
            // WebSocket 端口成功绑定后再开启局域网 mDNS 广播，避免广播无效端口
            nsdAdvertiser.start(
                deviceName = deviceName,
                port = boundPort,
            ) { advertising ->
                _sessionState.update { it.copy(isNsdAdvertising = advertising) }
            }
        }

        override fun onServerError(message: String) {
            nsdAdvertiser.stop()
            signalingServerManager.stop()
            _sessionState.update { current ->
                current.copy(
                    phase = MonitorServicePhase.ERROR,
                    isNsdAdvertising = false,
                    connectedViewers = 0,
                    connectedViewerName = null,
                    isIntercomActive = false,
                    startedAtEpochMs = null,
                    errorMessage = message,
                )
            }
        }

        override fun onViewerConnected(clientName: String) {
            _sessionState.update { current ->
                current.copy(
                    connectedViewers = 1,
                    connectedViewerName = clientName,
                )
            }
            pushDeviceStatusToViewer()
        }

        override fun onViewerDisconnected(reason: String) {
            _sessionState.update { current ->
                current.copy(
                    phase = if (current.isServiceActive) MonitorServicePhase.LISTENING else current.phase,
                    connectedViewers = 0,
                    connectedViewerName = null,
                    isIntercomActive = false,
                )
            }
        }

        override fun onAnswerReceived(sdp: String) {
            AppLogger.d(TAG, "收到查看端 SDP Answer（长度=${sdp.length}），阶段 3 接入 PeerConnection")
        }

        override fun onIceCandidateReceived(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
            AppLogger.d(TAG, "收到查看端 ICE Candidate（mid=$sdpMid, index=$sdpMLineIndex），阶段 3 接入 PeerConnection")
        }

        override fun onRemoteCommandReceived(action: String, payload: String?) {
            when (action) {
                SignalingMessage.ACTION_SWITCH_CAMERA -> switchCamera()
                SignalingMessage.ACTION_TOGGLE_TORCH -> toggleTorch()
                SignalingMessage.ACTION_TOGGLE_MIC -> toggleMicMute()
                else -> AppLogger.w(TAG, "收到未识别的远程控制指令: action=$action")
            }
        }
    }

    /** 将摄像端实时硬件与电量状态推送给当前在线的查看端 */
    private fun pushDeviceStatusToViewer() {
        val state = _sessionState.value
        if (state.connectedViewers <= 0) return

        val (batteryPercent, isCharging) = readCurrentBatterySnapshot()
        signalingServerManager.sendToActiveClient(
            SignalingMessage.DeviceStatus(
                batteryPercent = batteryPercent,
                isCharging = isCharging,
                lensFacing = state.lensFacing,
                torchEnabled = state.isTorchEnabled,
                micMuted = state.isMicMuted,
            ),
        )
    }

    private fun readCurrentBatterySnapshot(): Pair<Int, Boolean> {
        return runCatching {
            val sticky = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else 100
            val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            percent to charging
        }.getOrDefault(100 to false)
    }

    private fun ensureEglBaseLocked() {
        if (eglBase == null) {
            eglBase = EglBase.create()
        }
    }

    private fun ensureWebRtcInitializedLocked() {
        ensureEglBaseLocked()
        if (factoryInitialized.compareAndSet(false, true)) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions(),
            )
        }
        if (peerConnectionFactory == null) {
            val context = requireNotNull(eglBase).eglBaseContext
            peerConnectionFactory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(
                    DefaultVideoEncoderFactory(context, true, true),
                )
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(context))
                .createPeerConnectionFactory()
        }
    }

    private fun initRendererIfNeededLocked(renderer: SurfaceViewRenderer) {
        val id = System.identityHashCode(renderer)
        if (initializedRenderers.add(id)) {
            val eglContext = requireNotNull(eglBase).eglBaseContext
            renderer.init(eglContext, null)
            renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            renderer.setEnableHardwareScaler(true)
        }
    }

    private fun startCameraCaptureLocked(config: CameraStreamConfig): CameraLensFacing {
        val enumerator = Camera2Enumerator(appContext)
        val deviceNames = enumerator.deviceNames
        check(deviceNames.isNotEmpty()) { "No available camera devices found" }

        val preferredName = findCameraDeviceName(config.lensFacing, enumerator)
            ?: deviceNames.first()
        val actualFacing = if (enumerator.isFrontFacing(preferredName)) {
            CameraLensFacing.FRONT
        } else {
            CameraLensFacing.BACK
        }

        val capturer = enumerator.createCapturer(preferredName, cameraEventsHandler)
            ?: error("Unable to create Camera2 capturer for device=$preferredName")

        val factory = requireNotNull(peerConnectionFactory)
        val eglContext = requireNotNull(eglBase).eglBaseContext

        val textureHelper = SurfaceTextureHelper.create(CAPTURE_THREAD_NAME, eglContext)
        val source = factory.createVideoSource(capturer.isScreencast)
        capturer.initialize(textureHelper, appContext, source.capturerObserver)
        capturer.startCapture(
            config.resolution.width,
            config.resolution.height,
            config.fps.fps,
        )

        val track = factory.createVideoTrack(LOCAL_VIDEO_TRACK_ID, source).apply {
            setEnabled(true)
        }

        activeCameraId = preferredName
        surfaceTextureHelper = textureHelper
        videoCapturer = capturer
        videoSource = source
        localVideoTrack = track
        isCapturing = true
        return actualFacing
    }

    private fun applyCaptureFormatLocked(config: CameraStreamConfig) {
        val capturer = videoCapturer ?: return
        runCatching {
            capturer.changeCaptureFormat(
                config.resolution.width,
                config.resolution.height,
                config.fps.fps,
            )
            AppLogger.i(
                TAG,
                "已动态调整采集格式: ${config.resolution.width}x${config.resolution.height}@${config.fps.fps}fps",
            )
        }.onFailure { throwable ->
            AppLogger.w(TAG, "动态调整采集格式失败: ${throwable.message}")
        }
    }

    private fun releaseCameraPipelineLocked() {
        attachedRenderer?.let { renderer ->
            runCatching { localVideoTrack?.removeSink(renderer) }
        }
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        runCatching { localVideoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }

        videoCapturer = null
        localVideoTrack = null
        videoSource = null
        surfaceTextureHelper = null
        activeCameraId = null
        isCapturing = false
    }

    private fun findCameraDeviceName(
        desiredFacing: CameraLensFacing,
        enumerator: Camera2Enumerator = Camera2Enumerator(appContext),
    ): String? {
        return enumerator.deviceNames.firstOrNull { name ->
            when (desiredFacing) {
                CameraLensFacing.BACK -> enumerator.isBackFacing(name)
                CameraLensFacing.FRONT -> enumerator.isFrontFacing(name)
            }
        }
    }

    private fun hasFlashUnit(cameraId: String?): Boolean {
        if (cameraId == null) return false
        return runCatching {
            val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            manager?.getCameraCharacteristics(cameraId)
                ?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }.getOrDefault(false)
    }

    private val cameraEventsHandler = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(errorDescription: String?) {
            AppLogger.e(TAG, "Camera2 运行异常: $errorDescription")
            _sessionState.update { current ->
                current.copy(
                    phase = MonitorServicePhase.ERROR,
                    errorMessage = errorDescription,
                )
            }
        }

        override fun onCameraDisconnected() {
            AppLogger.w(TAG, "Camera2 设备连接已断开")
        }

        override fun onCameraFreezed(errorDescription: String?) {
            AppLogger.w(TAG, "Camera2 采集画面冻结: $errorDescription")
        }

        override fun onCameraOpening(cameraName: String?) {
            AppLogger.d(TAG, "正在打开摄像头: $cameraName")
        }

        override fun onFirstFrameAvailable() {
            AppLogger.d(TAG, "摄像头首帧采集完成")
        }

        override fun onCameraClosed() {
            AppLogger.d(TAG, "摄像头已关闭")
        }
    }

    private companion object {
        const val TAG = "WebRtcCameraMonitor"
        const val CAPTURE_THREAD_NAME = "LinkCamCaptureThread"
        const val LOCAL_VIDEO_TRACK_ID = "linkcam_local_video"
    }
}
