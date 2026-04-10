# 语音电话 Demo 设计文档

> 最后更新：2026-04-09（反映实际实现，含课题回答）

## 1. 目标概述

本 Demo 聚焦"语音电话"场景（前端真实麦克风采集 + 后端模拟 ASR/TTS），通过一个可交互、可观测、可打断的系统，回答两个课题：

- **可观测性**：如何设计日志和指标，快速定位一次响应慢在模型、工具还是取消/超时链路
- **并发控制**：用户再次输入时，如何安全打断旧回复，避免旧输出串入新一轮

Demo 采用两层架构：

- Web 前端：对话交互（文本 + 语音）、单会话 trace 展示、全局指标与 trace 查询
- 后端（单体 Spring Boot 应用）：
  - `core` 模块：会话管理、响应编排、可见性裁决
  - `simulation` 模块：模拟 agent/model/tool，两模块直接方法调用，不过网络
  - `observability` 模块：trace/metrics 聚合与查询

## 2. 总体架构

### 2.1 模块划分

#### Web 前端

包含两个页面：

- **交互页面**
  - 开启和关闭会话，选择 agentId（`simple-chat` / `tool-chat`）
  - 文本输入，展示 AI 流式文本输出
  - 语音输入：麦克风采集 → AudioWorklet 20ms PCM 帧 → WS 二进制流 → ASR 部分/最终转写
  - TTS 播放：WS 二进制帧 → AudioContext 无缝调度播放
  - 展示当前会话每个 turn 的 trace（SpanWaterfall 瀑布图 + EventTimeline）
  - FaultInjectionPanel：响应延迟 / 音频上传 / ASR 延迟 / TTS 延迟 / 超时 / 晚到事件
  - SessionStatePanel：展示 sessionId、agentId、activeTurnId、activeResponseId
- **可观测性页面**
  - 全局监控指标卡片（P50 + P95，共 11 张）
  - 指标时序双线图（P50 实线 + P95 虚线）
  - trace 列表（支持按 sessionId 实时过滤、按 agentId/modelName/toolName 过滤）
  - trace 详情（session 信息头 + SpanWaterfall + EventTimeline tabs）

#### 后端（单体应用，三内部模块）

`core` 模块职责：
- 创建和关闭 session（WS 断开即关闭）
- 管理 `turnId`、`responseId`、`activeResponseId`
- 接收前端用户消息（文本 + 语音 VAD/ASR），编排 cancel + 新 run
- 裁决哪些 agent 事件仍然可见（ResponseArbiter）
- 通过 ConversationGateway 推送 WS 消息（文本帧 + TTS 二进制帧）

`simulation` 模块职责：
- 根据 agentId 选择场景脚本（ScenarioEngine）
- 用 ScheduledExecutorService 异步调度 model/tool 事件
- 通过 `AgentEventListener` 回调接口把事件回传 core 模块
- 支持注入首Token延迟、Token速率、工具延迟、超时、晚到事件

`observability` 模块职责：
- TraceStore：内存 append-only span/event 存储
- MetricsStore：内存聚合，10s 时桶，P50/P95 全量排序
- ObservabilityService 门面：写入与查询，含 span ID 生成规则

### 2.2 核心原则

- core 模块是唯一正确性来源
- 当前哪个 response 对用户可见，只由 core 模块的 ResponseArbiter 判断
- simulation 模块只负责产生异步事件，不负责判断事件是否过期
- core 切换 `activeResponseId` 后，旧 response 立即不可见
- WS 断开 = session 关闭

## 3. 技术栈

- 前端：`Next.js 16 + React 19 + TypeScript + Tailwind v4 + Zustand + Recharts`
- 后端：`Java 21 + Spring Boot 3`（单体，三内部模块，直接方法调用）
- 前端与后端：
  - 控制与查询：HTTP REST
  - 对话交互：WebSocket（`ConcurrentWebSocketSessionDecorator` 保证线程安全）
    - 文本帧：JSON 消息
    - 二进制帧：音频 PCM 数据（上行麦克风 / 下行 TTS）
- 存储：全内存（运行时状态 + trace + metrics）

后续演进方向：
- trace 可映射到 OpenTelemetry Span/Event
- metrics 可映射到 Prometheus Counter/Gauge/Histogram

## 4. 前端设计

### 4.1 交互页面

组件：
- `SessionControlPanel`：创建/关闭会话，选择 agentId（`simple-chat` / `tool-chat`），状态指示灯
- `FaultInjectionPanel`：四组延迟控件（详见 §4.3）
- `ChatArea`（`MessageList` + `MessageInput`）：流式对话 + 语音控制栏
- `SessionStatePanel`：当前 session 状态（只读）
- `TraceTreePanel`：当前 session 的 turn 选择器 + SpanWaterfall / EventTimeline tabs
- `ResizableSidebar`：可拖拽调节的右侧检查器面板（默认 320px，200–900px）

语音控制栏（内嵌于 MessageInput）：
- "开始说话" / "停止说话" 按钮
- ASR 部分转写实时显示（"[识别中] ..."）
- TTS 播放状态指示

### 4.2 可观测性页面

组件：
- `MetricFilterBar`：agentId（必选）/ modelName / toolName 筛选，点"应用"刷新
- `MetricCards`：11 张指标卡，点击切换时序图，页面加载时自动显示首个指标
- `MetricChart`：双线时序图（P50 蓝色实线 + P95 紫色虚线），非时延指标显示单条均值线
- `TraceSearchPanel`：trace 列表，顶部 sessionId 文本过滤框（回车生效），全局 agentId/modelName/toolName 联动
- `TraceDetailPanel`：trace 详情头（traceId、sessionId、agentId、started）+ SpanWaterfall / EventTimeline tabs

### 4.3 FaultInjectionPanel

**响应故障注入**

| 控件 | 字段 | 范围 | 说明 |
|------|------|------|------|
| 滑块 首Token延迟 | `extraFirstTokenDelayMs` | 0–5000ms | 延迟 model 首个 token，影响 TTFT |
| 滑块 Token速率 | `extraTokenIntervalMs` | 0–2000ms | 增大 token 间隔，影响输出速率 |
| 滑块 工具延迟 | `extraToolDelayMs` | 0–5000ms | 延迟工具返回 |
| 开关 | `emitLateEventsAfterCancel` | boolean | cancel 后继续发 3 个 token + 1 个 tool.completed |
| 开关 | `forceTimeout` | boolean | 到时强制触发 agent.timeout |

**音频上传模拟**

| 控件 | 字段 | 范围 | 说明 |
|------|------|------|------|
| 滑块 帧间隔 | `audioChunkIntervalMs` | 10–200ms | 基础帧发送间隔（默认 20ms） |
| 滑块 卡顿频率 | `audioChunkStallEvery` | 0–20 | 每 N 帧注入一次卡顿（0=禁用） |
| 滑块 卡顿时长 | `audioChunkStallDurationMs` | 50–2000ms | 卡顿持续时长 |

**ASR 延迟**

| 控件 | 字段 | 范围 | 说明 |
|------|------|------|------|
| 滑块 流式延迟 | `asrStreamingLagMs` | 0–2000ms | 首个 partial 到达延迟 |
| 滑块 最终延迟 | `asrLatencyMs` | 50–3000ms | VAD 结束到 ASR final 延迟 |

**TTS 延迟**

| 控件 | 字段 | 范围 | 说明 |
|------|------|------|------|
| 开关 | `ttsEnabled` | boolean | 启用/禁用 TTS |
| 滑块 首帧延迟 | `ttsFirstAudioLatencyMs` | 0–3000ms | 首个 text.delta 到首个音频帧 |
| 滑块 帧间隔 | `ttsChunkIntervalMs` | 50–1000ms | 音频帧返回间隔 |
| 滑块 帧大小 | `ttsFramesPerChunk` | 1–20 | 每个音频 chunk 包含的帧数（每帧 20ms） |
| 滑块 抖动 | `ttsChunkIntervalJitterMs` | 0–500ms | 帧间隔随机 ± 偏移 |

修改后通过 `PUT /api/fault-config` 发给后端，SessionManager 在启动新 run 时读取全局快照传给 EventScheduler。

### 4.4 SpanWaterfall 与 EventTimeline

**SpanWaterfall**（替代原 SpanTree 的瀑布图可视化）：
- 左列：span 名称（带深度缩进）
- 右列：水平时间轴上的彩色条（按 span 类型着色：turn/response/agent/model/tool/tts/request）
- 事件标记叠加在时间条上（`agent.first_token`、`model.first_token`、`cancel_requested` 等）
- 运行中 span 右边缘脉动动画
- Hover 浮动 tooltip 显示详细指标
- Response span 的有效结束时间会延伸到覆盖 TTS 子 span

**EventTimeline**：
- 以 turn span 的 `startTs` 为基准
- 每个事件显示 `+Xms from turn start` 和所属父 span 名称
- 按事件类型着色：`agent.first_token`（绿色）、`model.first_token`（强调色）、`cancel_requested`（橙色）、`late_event_dropped`（红色）

## 5. 后端 core 模块设计

### 5.1 核心内部组件

#### SessionManager

**文本消息路径** `handleUserMessage(sessionId, text)` 流程：
1. 获取 session lock
2. 校验 session OPENED
3. 创建 TurnState + ResponseState
4. 若旧 activeResponseId 存在且状态为 CREATED/STREAMING：旧 response → CANCELING，调 `runManager.cancelRun()`，调度 5s cancel 超时兜底
5. 切换 `activeResponseId`
6. 读取当前全局 FaultConfig 快照
7. 释放 lock
8. 记录 cancel observability（cancel span + event）
9. 调 `runManager.startRun(...)` 传入 `AgentEventListener` 回调
10. 推送 `response.started`

**语音消息路径**（3 阶段）：
1. `handleAudioStreamStart` → 创建 `AsrProcessor` + `AudioDeliveryTracker`
2. `handleVadStart`（用户开始说话）→ cancel 当前 active response（barge-in）→ 停止 TTS → 创建新 turn（文本为空）→ 创建 RequestState → 记录 request/vad span
3. `handleAsrFinal`（ASR 完成）→ 更新 request COMPLETED → cancel 旧 response → 创建新 responseId → 创建 TTS processor → startRun → 刷新音频投递指标

**Lock 使用原则**：
- Lock 仅保护状态修改，释放后才调 `runManager.startRun()`（避免死锁）
- 5s cancel 超时兜底：`CANCELING` 5s 未收到 `agent.canceled` 自动转 `CANCELED`

#### ResponseArbiter

`arbitrate(sessionId, event)` → `VISIBLE | DROPPED_*`：
1. 持 session lock
2. 检查 `event.responseId == session.activeResponseId`
3. 检查 response status 为 CREATED 或 STREAMING
4. 不满足则记录 `late_event_dropped`

#### ConversationGateway

- `ConcurrentWebSocketSessionDecorator`（5s 超时，64KB 缓冲）保证多线程写安全
- `pushMessage(sessionId, payload)` → JSON 文本帧
- `pushBinary(sessionId, data)` → 二进制帧（TTS 音频）
- WS 断开时自动触发 session 关闭

### 5.2 关键状态结构

```java
class SessionState {
    String sessionId;
    String agentId;
    volatile SessionStatus status;          // OPENED | CLOSED
    volatile String activeTurnId;
    volatile String activeResponseId;
    ReentrantLock lock;
    Map<String, TurnState> turns;
    Map<String, ResponseState> responses;
    Map<String, RequestState> requests;     // VAD 路径
    volatile AsrProcessor asrProcessor;
    volatile AudioDeliveryTracker audioDeliveryTracker;
    volatile TtsProcessor ttsProcessor;
    // vadAudioBuffer: 环形缓冲，最大 1500 帧（30s）
    // vadDumpBuffer: 每轮 VAD 音频，vad_start 时清空
}
```

```java
class ResponseState {
    String responseId;
    volatile ResponseStatus status;         // CREATED | STREAMING | CANCELING | CANCELED | COMPLETED | TIMEOUT
    StringBuilder visibleText;
    volatile Long firstVisibleTokenAt;
    volatile Long completedAt;
    volatile Long canceledAt;
    volatile int visibleTokenCount;
    volatile String runId;
}
```

```java
class TurnState {
    String turnId;
    String sessionId;
    volatile String userText;     // 文本路径直接设置；语音路径 vad_start 设空，asr.final 更新
    String responseId;
}
```

```java
class RequestState {
    String requestId, sessionId, turnId, traceId;
    volatile RequestStatus status;  // RUNNING → COMPLETED
    volatile Long vadStartTs, firstPartialTs, vadEndTs, asrFinalTs;
    volatile int partialCount;
    volatile String transcript;
}
```

### 5.3 可见性裁决规则

所有 agent 事件在进入用户可见区前，必须满足：
- `event.responseId == session.activeResponseId`
- `response.status == CREATED || response.status == STREAMING`

一旦旧 response 进入 `CANCELING`，即使 cancel ack 还未返回，也不再允许其输出进入可见区。

### 5.4 FaultConfig 数据流

```
FaultInjectionPanel  --PUT /api/fault-config-->  FaultConfigController
    --> AtomicReference<FaultConfig>（全局单例）

用户发消息 --> SessionManager.handleUserMessage()
    --> faultConfigHolder.get() 读快照
    --> RunManager.startRun(..., faultConfigSnapshot)
    --> EventScheduler.execute(steps, faultConfig, listener)
```

### 5.5 FaultConfig 完整字段

```java
record FaultConfig(
    // 响应延迟
    long extraFirstTokenDelayMs,        // 默认 0
    long extraTokenIntervalMs,          // 默认 0
    long extraToolDelayMs,              // 默认 0
    boolean emitLateEventsAfterCancel,  // 默认 false
    boolean forceTimeout,               // 默认 false
    // 音频上传
    int audioChunkIntervalMs,           // 默认 20
    int audioChunkStallEvery,           // 默认 0
    int audioChunkStallDurationMs,      // 默认 100
    // ASR
    long asrStreamingLagMs,             // 默认 300
    long asrLatencyMs,                  // 默认 200
    // TTS
    boolean ttsEnabled,                 // 默认 true
    long ttsFirstAudioLatencyMs,        // 默认 300
    long ttsChunkIntervalMs,            // 默认 200
    long ttsChunkDelayThresholdMs,      // 默认 50
    int ttsFramesPerChunk,              // 默认 10
    long ttsChunkIntervalJitterMs       // 默认 0
)
```

## 6. 后端 simulation 模块设计

### 6.1 核心内部组件

#### ScenarioEngine

根据 `agentId` 返回 Step 列表：

| agentId | 场景 |
|---------|------|
| `simple-chat`（默认） | 单次 ModelStep（`mock-gpt`，~15 个中文 token，firstTokenDelay=200ms，tokenInterval=100ms） |
| `tool-chat` | ModelStep（6 token 问询）→ ToolStep（`get_stock_price`，800ms 延迟）→ ModelStep（9 token 回答） |

#### EventScheduler

`execute(steps, faultConfig, listener)` 调度规则：

```
cursor = 0ms
for each step:
  ModelStep:
    tokenDelay = firstTokenDelayMs + extraFirstTokenDelayMs
    tokenAt(i) = cursor + tokenDelay + i × (tokenIntervalMs + extraTokenIntervalMs)
    modelEndAt = cursor + tokenDelay + tokens.size() × interval
    (仅最后一个 ModelStep 的 token 对用户可见)
    cursor = modelEndAt + 50ms

  ToolStep:
    tool.started at cursor
    tool.completed at cursor + delayMs + extraToolDelayMs
    cursor += delayMs + 50ms

agent.completed at cursor
```

`requestCancel(emitLateEvents)`：
- `emitLateEvents=true`：cancel 后继续发 3 个 `model.token`（200ms + i×100ms）+ 然后发 `agent.canceled`（600ms）
- `emitLateEvents=false`：200ms 后直接发 `agent.canceled`
- 完成后取消所有未完成的 ScheduledFuture

`forceTimeout=true`：调度 `responseTimeoutMs` 定时器，到时发 `agent.timeout` 并取消所有未完成的 ScheduledFuture。

`isStopped()` 在 CANCELED / TIMEOUT / CANCEL_REQUESTED 时返回 true，防止已停止的任务继续回调。

#### AgentEventListener

回调接口（替代 SSE），core 模块实现此接口传给 simulation：

```java
@FunctionalInterface
interface AgentEventListener {
    void onEvent(AgentEvent event);
}
```

### 6.2 AgentEvent 结构

```java
class AgentEvent {
    String type;           // 必填：agent.started / model.token / tool.completed / ...
    String sessionId;      // 必填
    String turnId;         // 必填
    String responseId;     // 必填
    String agentId;        // 必填
    String runId;          // 必填
    String modelCallId;    // 可选（model 事件）
    String modelName;      // 可选
    String toolCallId;     // 可选（tool 事件）
    String toolName;       // 可选
    String textDelta;      // 可选（model.token）
    Integer tokenCount;    // 可选（默认 1）
    Integer outputTokenCount; // 可选（model.completed）
    String toolResult;     // 可选（tool.completed）
    long ts;               // 时间戳（默认 = now）
}
```

事件类型完整列表：
- `agent.started` / `agent.first_token` / `agent.completed` / `agent.canceled` / `agent.timeout`
- `model.started` / `model.first_token` / `model.token` / `model.completed`
- `tool.started` / `tool.completed`

## 7. HTTP 接口

### 7.1 会话与消息

- `POST /api/sessions` Body: `{ "agentId": "tool-chat" }` → 返回 `{ sessionId, agentId, status, createdAt }`
- WS `/ws/sessions/{sessionId}` → 对话 WebSocket

### 7.2 故障注入

- `GET /api/fault-config` → 读取当前配置（完整 16 字段）
- `PUT /api/fault-config` → 更新配置（原子替换，下一次 startRun 时读取快照）

### 7.3 Trace 查询

- `GET /api/traces` → trace 列表，支持 `sessionId`、`agentId`、`modelName`、`toolName` 过滤
- `GET /api/traces/sessions/{sessionId}` → 返回 `{ session, spans, events }`

### 7.4 指标查询

- `GET /api/metrics/overview` → 返回所有指标卡片当前值（含 P50/P95），支持 `from`/`to`/`agentId`/`modelName`/`toolName` 过滤
- `GET /api/metrics/series?name={metric}` → 返回时序数据，支持 `from`/`to`/`interval` 参数
- `GET /api/metrics/names` → 返回所有已记录指标名称

## 8. Trace 设计

### 8.1 Span 树

```text
session
└─ turn
   ├─ request              (仅语音路径)
   │  ├─ vad               (语音活动检测)
   │  └─ asr               (语音识别)
   └─ response
      ├─ agent
      │  ├─ model           (attributes: modelCallId, modelName)
      │  ├─ tool            (attributes: toolCallId, toolName)
      │  ├─ model
      │  └─ ...
      ├─ tts                (仅 ttsEnabled，attributes: chunksSent)
      └─ response.cancel    (仅在 cancel 流程中出现)
```

### 8.2 Span ID 命名规则

| Span | ID 格式 |
|------|---------|
| turn | `sp-turn-{turnId}` |
| response | `sp-resp-{responseId}` |
| agent | `sp-agent-{responseId}` |
| model | `sp-model-{modelCallId}` |
| tool | `sp-tool-{toolCallId}` |
| cancel | `sp-cancel-{responseId}` |
| tts | `sp-tts-{responseId}` |
| request | `sp-req-{turnId}` |
| vad | `sp-vad-{turnId}` |
| asr | `sp-asr-{turnId}` |

TraceId 格式：`trace-{turnId}`（同一 turn 内的 request + response 共享 traceId）

### 8.3 关键 Trace Event

| 事件名 | 绑定 spanId | 说明 |
|--------|------------|------|
| `agent.first_token` | `sp-agent-{responseId}` | agent 首次产出可见 token |
| `model.first_token` | `sp-model-{modelCallId}` | 某次 model 调用首次产出原始 token |
| `cancel_requested` | `sp-cancel-{responseId}` | 中控发出 cancel 请求 |
| `cancel_previous` | — | 新 turn 触发旧 response 被 cancel |
| `late_event_dropped` | — | 不可见事件被丢弃 |
| `asr_latency` | `sp-asr-{turnId}` | ASR 处理完成，记录延迟 |
| `tts_first_audio` | `sp-tts-{responseId}` | TTS 首帧音频产出 |

事件与 span 通过 `event.attributes.modelCallId` / `event.attributes.responseId` 匹配，
SpanWaterfall 据此计算首token延迟并内联显示。

### 8.4 时间基准统一规则

所有时延展示（span duration、event `+Xms`）统一以 **turn span 的 `startTs`** 为 0 点，保证 SpanWaterfall 和 EventTimeline 可对照。

## 9. 指标设计

### 9.1 端到端时延指标（P50/P95）

- `e2e_first_audio_ms`：从用户开始说话到首个 TTS 音频帧到达
- `response_first_token_ms`：response 创建到首个可见 token

### 9.2 模型指标

- `model_first_token_ms`：model span 开始到 `model.first_token` 事件（P50/P95）
- `model_token_rate`：单次 model 调用内原始 token 速率（t/s）

### 9.3 工具指标

- `tool_latency_ms`：`tool.started` 到 `tool.completed`（P50/P95）

### 9.4 ASR 指标

- `asr_latency_ms`：VAD 结束到 ASR final 完成（P50/P95）
- `asr_streaming_lag_ms`：首个 partial 到达延迟

### 9.5 TTS 指标

- `tts_first_audio_latency_ms`：首个 text.delta 到首帧音频（P50/P95）
- `tts_duration_ms`：TTS 总时长
- `tts_chunk_delay_ms`：帧间隔超过阈值的延迟
- `tts_in_time_ratio`：音频帧在播放指针前到达的比率（准时率）

### 9.6 音频上传指标

- `audio_upload_realtime_ratio`：上传实时率
- `audio_chunk_delay_ms`：帧间延迟

### 9.7 并发与异常指标（计数）

- `response_canceled_count`
- `response_timeout_count`
- `late_event_dropped_count`
- `barge_in_count`

### 9.8 存储实现

MetricsStore 使用 10s 时桶，P50/P95 对桶内所有样本做全量排序。
`getSeries` 返回每个桶的 `{ ts, value(avg), p50, p95 }`。
计数指标使用 `Map<key → AtomicLong>`，按维度组合键聚合。

## 10. WebSocket 协议

### 10.1 通用消息包（文本帧）

```json
{
  "type": "string",
  "requestId": "string | null",
  "sessionId": "string",
  "ts": 1775140910000,
  "payload": {}
}
```

### 10.2 二进制帧格式

**上行（麦克风 → 后端）**：24kHz 16-bit PCM mono，每帧 20ms（480 sample = 960 bytes）
```
[4B seqNum big-endian][4B clientTs big-endian][960B PCM data]
```

**下行（后端 → TTS 播放）**：24kHz 16-bit PCM mono，每帧 200ms（4800 sample = 9600 bytes）
```
[4B seqNum big-endian][4B serverTs big-endian][9600B PCM data]
```

### 10.3 前端 → 后端（文本帧）

| 类型 | payload | 说明 |
|------|---------|------|
| `user.message` | `{ "text": "..." }` | 文本消息 |
| `audio.stream.start` | `{}` | 开始音频流 |
| `audio.vad_start` | `{}` | 用户开始说话（VAD） |
| `audio.vad_end` | `{}` | 用户停止说话 |
| `session.close` | `{}` | 关闭会话 |

### 10.4 后端 → 前端（文本帧）

| 类型 | payload 关键字段 | 说明 |
|------|----------------|------|
| `session.opened` | `agentId`, `status` | 会话已开启 |
| `session.closed` | `status` | 会话已关闭 |
| `response.started` | `turnId`, `responseId` | 响应开始 |
| `response.text.delta` | `turnId`, `responseId`, `textDelta`, `visibleTokenCount` | 流式文本增量 |
| `response.completed` | `turnId`, `responseId`, `status` | 响应完成 |
| `response.canceled` | `turnId`, `responseId`, `reason` | 响应被取消（reason: `barge_in` 等） |
| `response.timeout` | `turnId`, `responseId`, `status` | 响应超时 |
| `request.started` | `turnId` | 请求开始（VAD） |
| `request.asr_partial` | `turnId`, `text`, `seq` | ASR 部分转写 |
| `request.completed` | `turnId`, `transcript` | ASR 最终转写 |
| `tts.started` | `responseId`, `turnId` | TTS 合成开始 |
| `tts.ended` | `responseId`, `turnId`, `chunksSent` | TTS 合成结束 |
| `tts.interrupted` | `responseId`, `turnId`, `chunksSent` | TTS 被打断 |
| `trace.span.upsert` | span 对象 | 实时推送 span |
| `trace.event` | event 对象 | 实时推送 event |
| `error` | `code`, `message` | 错误 |

## 11. 状态机定义

### 11.1 Response 状态机

| 当前状态 | 事件 | 下一状态 | 动作 |
|---------|------|---------|------|
| `CREATED` | 首个可见 token | `STREAMING` | 写 `response_first_token_ms`，推 `response.text.delta` |
| `CREATED` / `STREAMING` | cancel_requested | `CANCELING` | 记录 `response.cancel` span 开始；后续事件立即不可见；调度 5s 兜底 |
| `CREATED` / `STREAMING` | agent.completed（仍为 active） | `COMPLETED` | 推 `response.completed` |
| `CREATED` / `STREAMING` | agent.timeout | `TIMEOUT` | 推 `response.timeout` |
| `CANCELING` | agent.canceled | `CANCELED` | 结束 cancel span，推 `response.canceled` |
| `CANCELING` | agent.completed | `CANCELED` | 视为"晚到完成"，仅落 trace，不推送 |
| `CANCELING` | 5s 超时兜底 | `CANCELED` | 自动转 CANCELED，推 `response.canceled`，cancel span 以 ERROR 状态结束 |
| `COMPLETED` / `CANCELED` / `TIMEOUT` | 任意增量 | 原状态 | 丢弃，记录 `late_event_dropped` |

### 11.2 Run 状态机（simulation 模块）

| 当前状态 | 事件 | 下一状态 | 动作 |
|---------|------|---------|------|
| `CREATED` | startRun 调用 | `RUNNING` | 调度 steps，回调 `agent.started` |
| `RUNNING` | cancelRun 调用 | `CANCEL_REQUESTED` | 调度 cancel ack；按 FaultConfig 决定是否发晚到事件 |
| `CANCEL_REQUESTED` | cancel ack 触发 | `CANCELED` | 回调 `agent.canceled` |
| `RUNNING` | 脚本正常结束 | `COMPLETED` | 回调 `agent.completed` |
| `RUNNING` / `CANCEL_REQUESTED` | forceTimeout 定时器触发 | `TIMEOUT` | 回调 `agent.timeout`，取消所有 ScheduledFuture |

### 11.3 Request 状态机（语音路径）

| 当前状态 | 事件 | 下一状态 |
|---------|------|---------|
| `RUNNING` | ASR final 到达 | `COMPLETED` |

### 11.4 Span 状态

`RUNNING` → `COMPLETED` / `CANCELED` / `TIMEOUT` / `ERROR`

## 12. 当前版本约束

- 一个 responseId 对应一次 agent run
- 旧 response 进入 `CANCELING` 后立即不可见
- 晚到事件允许存在，但必须被 ResponseArbiter 识别并丢弃
- WS 断开 = session 关闭，历史 trace/metrics 仍可查询
- 全内存存储，进程重启丢失历史数据
- 不考虑 retry，不考虑重复回调
- 前端通过 AudioWorklet 进行真实麦克风 PCM 采集（24kHz 16-bit mono）；后端 ASR/TTS 为模拟实现（simulation 模块内部生成），无真实语音模型

---

## 附录 A：课题回答

### 课题 1：可观测性 — 如何定位一次响应慢在模型、工具还是取消/超时

#### A1.1 关联 ID 串联体系

系统通过以下 ID 链将一次用户交互的全链路串联起来：

```
sessionId → turnId → responseId → runId → modelCallId / toolCallId
                                        → agentId
```

- **sessionId**：一次 WebSocket 连接的生命周期，是最外层分组维度
- **turnId**：一次用户输入（文本或语音），一个 session 内多个 turn
- **responseId**：一次 AI 响应，cancel 后新 responseId 取代旧的
- **runId**：simulation 模块中一次 agent 运行，与 responseId 1:1
- **modelCallId**：一次 model 调用（一个 run 可包含多次 model 调用）
- **toolCallId**：一次 tool 调用
- **agentId**：场景标识（`simple-chat` / `tool-chat`），贯穿整个 session

所有 span 和 event 都携带 `traceId`（`trace-{turnId}`），同一 turn 内的 request（语音路径）和 response 共享 traceId，实现端到端关联。

#### A1.2 关键耗时指标与定位方法

**第一步：看 response_first_token_ms（P50/P95）判断整体是否异常**

这是用户体感延迟的核心指标：从 response 创建到首个可见 token 到达前端。在可观测性页面的指标卡片中直接可见。

**第二步：逐层下钻定位瓶颈**

| 怀疑瓶颈 | 查看指标 | 查看 Span | 判断条件 |
|---------|---------|----------|---------|
| **模型慢** | `model_first_token_ms` P95 | `sp-model-{callId}` duration + `model.first_token` event | model span duration 占 response 大部分时间 |
| **工具慢** | `tool_latency_ms` P95 | `sp-tool-{callId}` duration | tool span duration 异常长（对比基线 800ms） |
| **TTS 慢** | `tts_first_audio_latency_ms` | `sp-tts-{responseId}` + `tts_first_audio` event | 文本 token 已到但音频帧迟迟不出 |
| **ASR 慢** | `asr_latency_ms` | `sp-asr-{turnId}` duration | VAD 结束到 response 开始之间的间隔过长 |
| **取消开销** | cancel span duration | `sp-cancel-{responseId}` duration | cancel span 持续时间 > 200ms（正常应 ≤200ms） |
| **端到端慢** | `e2e_first_audio_ms` | turn span startTs → tts_first_audio event ts | 包含 ASR + model + TTS 全链路 |

**第三步：在 SpanWaterfall 中直观对比**

SpanWaterfall 的水平时间轴让各阶段耗时一目了然：
- model span 在 agent span 内的占比 → 模型是否是瓶颈
- tool span 的绝对长度 → 工具是否是瓶颈
- response span 到 tts span 之间的间隙 → TTS 启动延迟
- 事件标记（`model.first_token`）在时间轴上的位置 → 首 token 延迟

#### A1.3 取消、超时、晚到回调的定位

**取消链路**：
- 触发：`cancel_requested` event 记录在 `sp-cancel-{responseId}` span 上
- 确认：`agent.canceled` event 到达后 cancel span 结束，状态 = COMPLETED
- 异常：cancel span 以 ERROR 状态结束 = 5s 兜底超时触发（说明 simulation 未及时 ack）
- 指标：`response_canceled_count` 计数，`barge_in_count` 区分 barge-in 触发的 cancel

**超时链路**：
- 触发：`agent.timeout` event，response 状态 → TIMEOUT
- 指标：`response_timeout_count` 计数
- Span：agent span 以 TIMEOUT 状态结束，在 SpanWaterfall 中红色显示

**晚到回调**：
- 识别：`late_event_dropped` event，attributes 中包含被丢弃事件的 type 和 responseId
- 指标：`late_event_dropped_count` 计数
- 定位：在 EventTimeline 中以红色标记，可追溯到来源 responseId 与当前 activeResponseId 的不匹配

#### A1.4 排障查询维度

| 维度 | 用途 | 对应接口参数 |
|-----|------|-------------|
| `sessionId` | 追踪特定用户会话 | `GET /api/traces?sessionId=` |
| `agentId` | 对比不同场景的表现 | `GET /api/traces?agentId=` / `GET /api/metrics/overview?agentId=` |
| `modelName` | 定位特定模型调用异常 | `GET /api/traces?modelName=` |
| `toolName` | 定位特定工具耗时 | `GET /api/traces?toolName=` |
| 时间范围 | 圈定异常时段 | `GET /api/metrics/overview?from=&to=` |
| 指标名 + 时间范围 | 时序趋势 | `GET /api/metrics/series?name=&from=&to=` |

**典型排障流程**：
1. 在可观测性页面看指标卡片，发现 `model_first_token_ms` P95 飙升
2. 点击该指标卡片查看时序图，定位异常时段
3. 用 agentId 过滤 trace 列表，找到异常时段内的 trace
4. 点击 trace 进入详情，在 SpanWaterfall 中看到 model span 异常长
5. 在 EventTimeline 中确认 `model.first_token` event 延迟到达
6. 结论：模型首 token 延迟是瓶颈，对应 FaultConfig 中 `extraFirstTokenDelayMs` 的注入效果

---

### 课题 2：并发控制 — 如何安全打断旧回复，避免旧输出串入新一轮

#### A2.1 并发控制总体方案

系统采用 **"activeResponseId 切换 + ResponseArbiter 裁决"** 的两层防护：

```
层 1（状态切换）：SessionManager 持锁切换 activeResponseId
    → 旧 response 立即标记 CANCELING
    → 新 response 成为唯一活跃

层 2（事件过滤）：ResponseArbiter 对每个到达事件做裁决
    → 只有 activeResponseId + CREATED/STREAMING 状态的事件才 VISIBLE
    → 其余全部 DROPPED，记录 late_event_dropped
```

两层配合实现了"即使 cancel ack 还未到达，旧事件也不会串入新响应"的核心保证。

#### A2.2 Cancel 流程详解

**文本路径**（`handleUserMessage`）：

```
用户发新消息
    │
    ▼
SessionManager.handleUserMessage()
    │ 持 session lock
    ├─ 1. 创建新 turnId + responseId
    ├─ 2. 检查旧 activeResponseId
    │     └─ 若 status == CREATED/STREAMING:
    │         ├─ 旧 response.status → CANCELING
    │         ├─ 调度 5s cancel 超时兜底
    │         └─ 记录 cancelPreviousResponseId
    ├─ 3. 切换 activeResponseId → 新 responseId
    ├─ 4. 快照 FaultConfig
    │ 释放 lock
    │
    ├─ 5. runManager.cancelRun(旧 runId)
    │     └─ EventScheduler.requestCancel()
    │         ├─ emitLateEvents=false: 200ms 后发 agent.canceled
    │         └─ emitLateEvents=true: 先发 3 个 late token + 再发 agent.canceled
    │
    ├─ 6. observability 记录 cancel span + cancel_requested event
    ├─ 7. runManager.startRun(新 responseId, listener)
    └─ 8. 推送 response.started
```

**语音路径**（barge-in）：

```
用户开始说话 (VAD start)
    │
    ▼
SessionManager.handleVadStart()
    │ 持 session lock
    ├─ 1. 检查旧 activeResponseId
    │     └─ 若 status == CREATED/STREAMING:
    │         ├─ 旧 response.status → CANCELING
    │         └─ 停止 TTS processor（中断播放）
    ├─ 2. 创建新 turnId（文本暂空）
    │ 释放 lock
    │
    ... ASR 处理中 ...
    │
    ▼
SessionManager.handleAsrFinal(transcript)
    │ 持 session lock
    ├─ 1. 再次检查并 cancel 旧 response（防止 ASR 期间有新 response）
    ├─ 2. 创建新 responseId
    ├─ 3. 切换 activeResponseId
    │ 释放 lock
    │
    ├─ 4. 创建 TTS processor
    ├─ 5. startRun
    └─ 6. 推送 response.started
```

#### A2.3 ResponseArbiter 裁决规则（核心数据结构）

```java
class ResponseArbiter {
    Result arbitrate(SessionState session, AgentEvent event) {
        // 必须在 session.lock 下调用
        if (!event.responseId.equals(session.activeResponseId)) {
            return DROPPED_NOT_ACTIVE;   // 旧 response 的事件
        }
        ResponseState resp = session.responses.get(event.responseId);
        if (resp == null) {
            return DROPPED_NOT_FOUND;
        }
        if (resp.status != CREATED && resp.status != STREAMING) {
            return DROPPED_TERMINAL;     // 已结束的 response
        }
        return VISIBLE;
    }
}
```

判定结果：
- `VISIBLE`：事件进入用户可见区（推送 WS + 更新 visibleText）
- `DROPPED_NOT_ACTIVE`：responseId 不匹配当前活跃 response
- `DROPPED_NOT_FOUND`：response 不存在
- `DROPPED_TERMINAL`：response 已处于终态（COMPLETED/CANCELED/TIMEOUT）

所有 DROPPED 事件都会触发 `observability.onLateEventDropped()` 记录，可在 EventTimeline 中以红色标记查看。

#### A2.4 回调晚到处理

**场景**：旧 response 被 cancel 后，simulation 模块的 ScheduledExecutorService 中已排入队列的事件仍会触发回调。

**处理机制**：

1. **EventScheduler.isStopped() 前置检查**：每个已调度任务执行前检查 `isStopped()`，如果 run 已进入 CANCEL_REQUESTED / CANCELED / TIMEOUT，直接跳过不回调
2. **ResponseArbiter 兜底**：即使事件穿过了 isStopped 检查，ResponseArbiter 仍会在 session lock 下做最终裁决
3. **cancel 超时兜底**：5s 内未收到 `agent.canceled`，自动将 response 从 CANCELING 转为 CANCELED

**emitLateEventsAfterCancel 模拟真实场景**：
- 开启后，cancel 被请求后 simulation 仍会发出 3 个 `model.token` 和 1 个 `tool.completed`
- 这些事件全部会被 ResponseArbiter 丢弃（因为旧 response 已是 CANCELING）
- 在 EventTimeline 中显示为红色 `late_event_dropped`
- 用于验证系统在"不完美取消"场景下的正确性

#### A2.5 超时处理

```
forceTimeout=true 时：
    EventScheduler 调度 responseTimeoutMs 定时器
        │
        ▼ 到时
    回调 agent.timeout
        │
        ▼
    SessionManager.handleAgentEvent("agent.timeout")
        │ 持 session lock
        ├─ response.status → TIMEOUT
        ├─ 结束 response/agent span（TIMEOUT 状态）
        └─ 推送 response.timeout
        │
        ▼
    EventScheduler 取消所有未完成的 ScheduledFuture
```

#### A2.6 重复完成处理

**场景**：`agent.completed` 到达时 response 已处于 CANCELING 状态。

**处理**：
- `CANCELING` + `agent.completed` → 转为 `CANCELED`（非 COMPLETED）
- 仅落 trace（span 以 CANCELED 状态结束），不推送 `response.completed` 给前端
- 保证前端看到的终态是 `response.canceled`，而非 `response.completed`

#### A2.7 关键数据结构与状态机总结

**核心状态**：
```
SessionState.activeResponseId  ← 唯一决定"当前谁对用户可见"
ResponseState.status           ← 决定事件是否还能进入可见区
```

**并发安全保证**：
- `SessionState.lock`（ReentrantLock）：保护 activeResponseId 切换和 response 状态变更
- `ConcurrentWebSocketSessionDecorator`：保证多线程 WS 写入安全
- `AtomicReference<FaultConfig>`：无锁读取配置快照
- `AtomicBoolean cancelRequested`（EventScheduler 内部）：CAS 保证 cancel 只执行一次
- `volatile` 字段（SessionState/ResponseState）：保证跨线程可见性

**不变量**：
1. 任意时刻，一个 session 最多有一个 `activeResponseId`
2. `activeResponseId` 切换在 lock 内完成，切换后旧 response 的事件立即不可见
3. ResponseArbiter 是所有事件进入可见区的唯一守门人
4. 即使 simulation 模块行为异常（晚到/重复），core 模块的裁决保证前端数据一致性
