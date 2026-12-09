# LinkCam 局域网监控与双向对讲通信协议（v1）

本文档定义 **LinkCam 摄像端（服务端）** 与 **独立 Android 查看端（客户端）** 在局域网内完成设备发现、信令交换、WebRTC 音视频建连与远程控制的通信契约。两项目各自独立开发，只需严格遵守本协议即可互通。

---

## 1. 局域网设备自动发现（NSD / mDNS）

摄像端开启监控服务时，通过 Android `NsdManager` 注册局域网服务，查看端可自动扫描并列出设备，同时支持手动输入 `IP:Port` 直连。

| 字段 | 约定值 | 说明 |
| --- | --- | --- |
| Service Type | `_linkcam._tcp.` | 固定服务类型 |
| Service Name | 设备名称（如 `客厅旧手机`） | 冲突时系统会自动追加后缀 |
| Port | 默认 `8080` | 可在摄像端设置抽屉中修改 |
| TXT: `ver` | `1` | 协议主版本号 |
| TXT: `name` | UTF-8 设备展示名 | 展示在查看端设备列表中 |
| TXT: `pin` | `0` 或 `1` | `1` 表示需要配对 PIN 码，`0` 表示免密直连 |

---

## 2. 信令传输通道（WebSocket）

- **连接地址**：`ws://<摄像端局域网IP>:<端口>/`（示例：`ws://192.168.1.105:8080/`）
- **编码格式**：UTF-8 JSON 文本帧，所有消息统一以 `type` 字段区分类型（与 `:core:model` 中的 `SignalingMessage` 对应）。
- **单路占用约定（MVP）**：第一版同一时刻仅允许 1 台查看端占用 WebRTC 推流；若已有活跃连接，新连入的查看端会收到 `error`（`code = "BUSY"`）或按配置抢占旧连接。

> **查看端 Android 适配提醒**：Android 9+ 默认禁止明文流量，查看端作为 WebSocket 客户端连接 `ws://192.168.x.x` 时，需在查看端 `res/xml/network_security_config.xml` 中为局域网或全局启用 `cleartextTrafficPermitted="true"`。

---

## 3. 完整建连与对讲时序

```mermaid
sequenceDiagram
    participant Viewer as 查看端 App (Client)
    participant Cam as LinkCam 摄像端 (Server)

    Note over Cam: 启动前景服务 + WebSocket Server + NSD 广播
    Viewer->>Cam: WebSocket 连接 ws://ip:port/
    Viewer->>Cam: {"type":"hello","clientName":"Pixel","pin":""}
    Cam-->>Viewer: {"type":"welcome","deviceName":"客厅旧手机","protocolVersion":1}

    Note over Cam: 创建 PeerConnection<br/>挂载 VideoTrack(SendOnly) + AudioTrack(SendRecv)
    Cam-->>Viewer: {"type":"offer","sdp":"v=0..."}
    Note over Viewer: setRemoteDescription(offer)<br/>挂载本地麦克风 AudioTrack(SendRecv)
    Viewer->>Cam: {"type":"answer","sdp":"v=0..."}

    par Trickle ICE（纯局域网 Host 候选，无需 STUN/TURN）
        Cam-->>Viewer: {"type":"ice","sdpMid":"0","sdpMLineIndex":0,"candidate":"..."}
        Viewer->>Cam: {"type":"ice","sdpMid":"0","sdpMLineIndex":0,"candidate":"..."}
    end

    Note over Viewer,Cam: WebRTC P2P 直连成功：实时画面 + 双向语音对讲
    Cam-->>Viewer: {"type":"status","battery":86,"charging":true,"facing":"back","torchOn":false,"micMuted":false}
    Viewer->>Cam: {"type":"cmd","action":"toggle_torch"}
```

---

## 4. 消息体 JSON 规范

### 4.1 握手消息

**查看端 -> 摄像端 (`hello`)**
```json
{
  "type": "hello",
  "clientName": "我的主力机",
  "pin": ""
}
```

**摄像端 -> 查看端 (`welcome`)**
```json
{
  "type": "welcome",
  "deviceName": "客厅监控",
  "protocolVersion": 1
}
```

### 4.2 WebRTC SDP 与 ICE 消息

**Offer (`offer`，摄像端 -> 查看端)**
```json
{
  "type": "offer",
  "sdp": "v=0\r\n..."
}
```

**Answer (`answer`，查看端 -> 摄像端)**
```json
{
  "type": "answer",
  "sdp": "v=0\r\n..."
}
```

**ICE Candidate (`ice`，双向)**
```json
{
  "type": "ice",
  "sdpMid": "0",
  "sdpMLineIndex": 0,
  "candidate": "candidate:..."
}
```

### 4.3 远程控制指令与状态同步

**控制指令 (`cmd`，查看端 -> 摄像端)**
```json
{
  "type": "cmd",
  "action": "switch_camera",
  "payload": null
}
```
支持的标准 `action`：
- `switch_camera`：切换前后摄像头
- `toggle_torch`：开关后摄补光灯
- `toggle_mic`：开关摄像端麦克风静音

**设备状态上报 (`status`，摄像端 -> 查看端)**
```json
{
  "type": "status",
  "batteryPercent": 86,
  "isCharging": true,
  "lensFacing": "BACK",
  "torchEnabled": false,
  "micMuted": false
}
```

### 4.4 心跳与错误

**心跳 (`ping` / `pong`，双向，建议每 10 秒一次)**
```json
{ "type": "ping", "timestampMs": 1733710000000 }
{ "type": "pong", "timestampMs": 1733710000000 }
```

**错误通知 (`error`，摄像端 -> 查看端)**
```json
{
  "type": "error",
  "code": "INVALID_PIN",
  "message": "配对码错误"
}
```
标准错误码：`INVALID_PIN`、`BUSY`、`UNSUPPORTED_VERSION`、`CAMERA_UNAVAILABLE`、`INTERNAL_ERROR`。

---

## 5. WebRTC 媒体参数推荐（两端保持一致）

- **ICE 配置**：纯局域网直连，双方均使用 `PeerConnection.RTCConfiguration(emptyList())`，`sdpSemantics = SdpSemantics.UNIFIED_PLAN`。
- **视频编码**：优先使用硬件 H.264 / VP8（`DefaultVideoEncoderFactory` + `DefaultVideoDecoderFactory`），默认 `1280×720 @ 25fps`。
- **音频对讲防啸叫**：
  - 摄像端与查看端均开启 `JavaAudioDeviceModule` 的硬件回声消除（`setUseHardwareAcousticEchoCanceler(true)`）与硬件降噪（`setUseHardwareNoiseSuppressor(true)`）。
  - 音频模式均设为 `AudioManager.MODE_IN_COMMUNICATION`，摄像端默认开启扬声器外放。
