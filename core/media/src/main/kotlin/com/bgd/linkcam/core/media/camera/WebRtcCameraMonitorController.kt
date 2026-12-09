package com.bgd.linkcam.core.media.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.view.View
import com.bgd.linkcam.core.common.logger.AppLogger
import com.bgd.linkcam.core.media.network.LanAddressResolver
import com.bgd.linkcam.core.model.CameraLensFacing
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.MonitorServicePhase
import com.bgd.linkcam.core.model.MonitorSessionState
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
 * 基于 WebRTC 的摄像端采集与本地预览核心实现（阶段 1 奠基引擎）
 *
 * 设计要点：
 * 1. 全应用复用同一 [EglBase] 与 [PeerConnectionFactory]，后续阶段接入 `PeerConnection` 推流
 *    与 `CameraMonitorService` 前台保活时可直接复用现有的 [VideoTrack]，无需重启相机。
 * 2. 将本地预览视图（[SurfaceViewRenderer]）与采集管线彻底解耦：进入伪黑屏省电模式或退后台时
 *    仅执行 `removeSink` 停止屏幕绘制，后台采集管线保持畅通。
 * 3. 所有底层硬件调用均做防御性异常捕获与状态同步，杜绝无摄像头模拟器或硬件占用导致的崩溃。
 */
@Singleton
class WebRtcCameraMonitorController @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val lanAddressResolver: LanAddressResolver,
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
                // 停止监控服务，回退到仅本地预览状态
                _sessionState.update { state ->
                    state.copy(
                        phase = if (isCapturing) MonitorServicePhase.PREVIEW_ONLY else MonitorServicePhase.IDLE,
                        connectedViewers = 0,
                        isIntercomActive = false,
                        startedAtEpochMs = null,
                        errorMessage = null,
                    )
                }
                AppLogger.i(TAG, "局域网监控服务已停止")
            } else {
                // 启动监控服务（确保相机已就绪，阶段 2 将在此挂载 WebSocket 信令与 NSD 广播）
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
                        startedAtEpochMs = System.currentTimeMillis(),
                        errorMessage = null,
                    )
                }
                AppLogger.i(TAG, "局域网监控服务已进入监听就绪状态: ws://${ip ?: "offline"}:${config.signalingPort}")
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
