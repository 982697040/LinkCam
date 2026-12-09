package com.bgd.linkcam.core.media.signaling

import com.bgd.linkcam.core.model.SignalingMessage
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * [LanSignalingServer] 真实本机回环 WebSocket 协议端到端单元测试
 *
 * 验证握手、心跳、单路占用互斥（BUSY）、配对 PIN 校验、远程控制指令派发、
 * 畸形报文容错及断线释放重连全流程。
 */
class LanSignalingServerTest {

    private val codec = SignalingJsonCodec()
    private val serversToCleanup = mutableListOf<LanSignalingServer>()
    private val clientsToCleanup = mutableListOf<TestViewerClient>()

    @After
    fun tearDown() {
        clientsToCleanup.forEach { client -> runCatching { client.closeBlocking() } }
        clientsToCleanup.clear()
        serversToCleanup.forEach { server -> server.shutdownGracefully() }
        serversToCleanup.clear()
    }

    @Test
    fun `握手心跳控制指令容错与断线释放全流程应符合协议规范`() {
        val listener = RecordingSignalingListener()
        val port = startTestServer(deviceName = "客厅监控", requiredPin = "", listener = listener)

        // 1. 建立第一个查看端连接
        val viewer1 = connectClient(port)

        // 2. 握手前发送 ping 应立即收到对应时间戳的 pong
        viewer1.sendMessage(SignalingMessage.Ping(timestampMs = 123456L))
        val pong = viewer1.awaitMessage() as SignalingMessage.Pong
        assertEquals(123456L, pong.timestampMs)

        // 3. 发送 hello 完成握手，收到 welcome 并触发服务端连接回调
        viewer1.sendMessage(SignalingMessage.Hello(clientName = "Pixel 9"))
        val welcome = viewer1.awaitMessage() as SignalingMessage.Welcome
        assertEquals("客厅监控", welcome.deviceName)
        assertEquals(SignalingMessage.PROTOCOL_VERSION, welcome.protocolVersion)
        assertEquals("Pixel 9", listener.connectedClients.poll(3, TimeUnit.SECONDS))

        // 4. 第二个查看端在单路占用期间连入，应收到 BUSY 错误并被服务端拒绝
        val viewer2 = connectClient(port)
        val busyError = viewer2.awaitMessage() as SignalingMessage.Error
        assertEquals(SignalingMessage.ERROR_BUSY, busyError.code)
        assertTrue(viewer2.awaitClosed())

        // 5. 活跃查看端发送远程控制指令，服务端正确派发
        viewer1.sendMessage(SignalingMessage.RemoteCommand(action = SignalingMessage.ACTION_SWITCH_CAMERA))
        assertEquals(
            SignalingMessage.ACTION_SWITCH_CAMERA,
            listener.receivedCommands.poll(3, TimeUnit.SECONDS),
        )

        // 6. 发送畸形 JSON 不会导致服务端异常，后续心跳仍正常响应
        viewer1.send("{invalid-json")
        viewer1.sendMessage(SignalingMessage.Ping(timestampMs = 999999L))
        val pongAfterMalformed = viewer1.awaitMessage() as SignalingMessage.Pong
        assertEquals(999999L, pongAfterMalformed.timestampMs)

        // 7. 第一个查看端断开后槽位释放，新的查看端可以正常握手接入
        viewer1.closeBlocking()
        assertNotNull(listener.disconnectedReasons.poll(3, TimeUnit.SECONDS))

        val viewer3 = connectClient(port)
        viewer3.sendMessage(SignalingMessage.Hello(clientName = "备用平板"))
        val welcome3 = viewer3.awaitMessage() as SignalingMessage.Welcome
        assertEquals("客厅监控", welcome3.deviceName)
        assertEquals("备用平板", listener.connectedClients.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `开启配对 PIN 时应拒绝错误 PIN 并放行正确 PIN`() {
        val listener = RecordingSignalingListener()
        val port = startTestServer(deviceName = "书房监控", requiredPin = "2468", listener = listener)

        val wrongPinClient = connectClient(port)
        wrongPinClient.sendMessage(SignalingMessage.Hello(clientName = "陌生设备", pin = "0000"))
        val error = wrongPinClient.awaitMessage() as SignalingMessage.Error
        assertEquals(SignalingMessage.ERROR_INVALID_PIN, error.code)
        assertTrue(wrongPinClient.awaitClosed())

        val validPinClient = connectClient(port)
        validPinClient.sendMessage(SignalingMessage.Hello(clientName = "主力手机", pin = "2468"))
        val welcome = validPinClient.awaitMessage() as SignalingMessage.Welcome
        assertEquals("书房监控", welcome.deviceName)
        assertEquals("主力手机", listener.connectedClients.poll(3, TimeUnit.SECONDS))
    }

    private fun startTestServer(
        deviceName: String,
        requiredPin: String,
        listener: RecordingSignalingListener,
    ): Int {
        val server = LanSignalingServer(
            listenPort = 0, // 由操作系统分配空闲临时端口，避免测试端口冲突
            deviceName = deviceName,
            requiredPin = requiredPin,
            codec = codec,
            listener = listener,
        )
        serversToCleanup += server
        server.start()
        assertTrue("服务端应在超时内完成端口绑定", listener.startedLatch.await(5, TimeUnit.SECONDS))
        return listener.boundPort.get()
    }

    private fun connectClient(port: Int): TestViewerClient {
        val client = TestViewerClient(URI("ws://127.0.0.1:$port/"), codec)
        clientsToCleanup += client
        assertTrue("测试客户端应在超时内连通服务端", client.connectBlocking(3, TimeUnit.SECONDS))
        return client
    }

    private class RecordingSignalingListener : LanSignalingListener {
        val startedLatch = CountDownLatch(1)
        val boundPort = AtomicInteger(-1)
        val connectedClients = LinkedBlockingQueue<String>()
        val disconnectedReasons = LinkedBlockingQueue<String>()
        val receivedCommands = LinkedBlockingQueue<String>()

        override fun onServerStarted(boundPort: Int) {
            this.boundPort.set(boundPort)
            startedLatch.countDown()
        }

        override fun onServerError(message: String) = Unit

        override fun onViewerConnected(clientName: String) {
            connectedClients.offer(clientName)
        }

        override fun onViewerDisconnected(reason: String) {
            disconnectedReasons.offer(reason)
        }

        override fun onAnswerReceived(sdp: String) = Unit

        override fun onIceCandidateReceived(sdpMid: String, sdpMLineIndex: Int, candidate: String) = Unit

        override fun onRemoteCommandReceived(action: String, payload: String?) {
            receivedCommands.offer(action)
        }
    }

    private class TestViewerClient(
        serverUri: URI,
        private val codec: SignalingJsonCodec,
    ) : WebSocketClient(serverUri) {

        private val incoming = LinkedBlockingQueue<SignalingMessage>()
        private val closeLatch = CountDownLatch(1)

        override fun onOpen(handshakedata: ServerHandshake?) = Unit

        override fun onMessage(message: String) {
            codec.decode(message)?.let { incoming.offer(it) }
        }

        override fun onClose(code: Int, reason: String?, remote: Boolean) {
            closeLatch.countDown()
        }

        override fun onError(ex: Exception?) = Unit

        fun sendMessage(message: SignalingMessage) {
            send(codec.encode(message))
        }

        fun awaitMessage(): SignalingMessage {
            return incoming.poll(3, TimeUnit.SECONDS)
                ?: error("等待服务端响应信令超时")
        }

        fun awaitClosed(): Boolean = closeLatch.await(3, TimeUnit.SECONDS)
    }
}
