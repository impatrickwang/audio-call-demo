# 文本电话 Demo

探索 LLM 流式响应场景下的**可观测性**和**并发控制**。后端使用模拟 agent 产生脚本化的异步事件（model token、tool 调用），前端通过 WebSocket 实时展示流式对话、trace 瀑布图和指标监控。

详细设计见 [plan_2026-04-03_text-call-demo-design.md](./plan_2026-04-03_text-call-demo-design.md)。

## 环境要求

- Java 21
- Maven
- Node.js 18+
- npm

## 启动

### 后端

```bash
cd backend
mvn spring-boot:run
```

启动后监听 `http://localhost:8080`。

### 前端

```bash
cd frontend
npm install
npm run dev
```

启动后访问 `http://localhost:3000`。

## 页面说明

### 交互页面 (`/`)

左侧为对话区域，右侧为检查器面板（可拖拽调节宽度）。

操作流程：

1. 在顶部选择 Agent（`simple-chat` 或 `tool-chat`），点击「开始会话」
2. 在输入框输入文本，回车发送，观察 AI 流式回复
3. 也可点击「开始说话」通过麦克风进行语音输入（需浏览器授权麦克风）

右侧检查器包含三个面板：

- **SessionStatePanel** — 当前 sessionId、agentId、activeTurnId、activeResponseId
- **FaultInjectionPanel** — 故障注入控件，调整后立即生效于下一次请求
- **TraceTreePanel** — 当前会话的 SpanWaterfall 瀑布图和 EventTimeline

### 可观测性页面 (`/observability`)

点击交互页面右上角链接进入。

- 顶部筛选栏选择 agentId，点击「应用」加载指标
- 点击指标卡片查看对应时序图
- 下方 trace 列表支持按 sessionId 搜索，点击查看 trace 详情

## 功能验证

### 1. 基本对话

1. 选择 `simple-chat`，开始会话
2. 输入任意文本发送
3. 预期：AI 逐字流式回复约 15 个中文 token，右侧 SpanWaterfall 显示 `turn → response → agent → model` 层级

### 2. 工具调用

1. 选择 `tool-chat`，开始会话
2. 发送消息
3. 预期：先出现一段问询文本，中间触发 `get_stock_price` 工具调用（约 800ms），再输出回答文本
4. SpanWaterfall 中可看到 `model → tool → model` 的串行编排

### 3. 并发打断（Cancel）

1. 开始会话后发送一条消息
2. 在 AI 还在流式回复时，立即发送第二条消息
3. 预期：
   - 旧回复立即停止，消息状态显示 `CANCELED`
   - 新回复开始流式输出
   - EventTimeline 中出现 `cancel_requested` 事件
   - 旧回复的后续 token 不会出现在新回复中

### 4. 故障注入

在右侧 FaultInjectionPanel 中调整参数，然后发送消息观察效果：

| 参数 | 验证方式 |
|------|---------|
| 首Token延迟 (`extraFirstTokenDelayMs`) 设为 2000ms | 发送消息后约 2s 才开始出现文本，SpanWaterfall 中 model span 起始段明显拉长 |
| Token速率 (`extraTokenIntervalMs`) 设为 500ms | 每个 token 间隔变大，输出明显变慢 |
| 工具延迟 (`extraToolDelayMs`) 设为 3000ms | 使用 `tool-chat` 场景，tool span 从默认 800ms 变为约 3800ms |
| 晚到事件 (`emitLateEventsAfterCancel`) 开启 | 打断旧回复后，EventTimeline 中出现红色 `late_event_dropped` 事件 |
| 强制超时 (`forceTimeout`) 开启 | 响应在超时后显示 `TIMEOUT` 状态 |

### 5. 可观测性指标

1. 进行若干次对话（建议 5 次以上），制造一些 cancel 和故障注入场景
2. 进入可观测性页面，选择 agentId 并点击「应用」
3. 验证指标卡片显示了 P50/P95 值
4. 点击 `model_first_token_ms` 卡片，查看时序图中 P50（蓝色实线）和 P95（紫色虚线）走势
5. 在 trace 列表中输入 sessionId 过滤，点击某条 trace 查看完整的 span 和 event 详情

### 6. 语音对话（可选）

1. 开始会话后点击「开始说话」，浏览器会请求麦克风权限
2. 对着麦克风说话，观察 ASR 部分转写实时显示
3. 点击「停止说话」，等待 ASR 最终结果，AI 开始回复并播放 TTS 音频
4. 在 AI 播放 TTS 时再次点击「开始说话」，验证 barge-in 打断：TTS 停止，旧回复被取消

## API 接口

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/api/sessions` | 创建会话，body: `{ "agentId": "simple-chat" }` |
| GET | `/api/fault-config` | 获取当前故障注入配置 |
| PUT | `/api/fault-config` | 更新故障注入配置 |
| GET | `/api/traces?sessionId=&agentId=` | 查询 trace 列表 |
| GET | `/api/traces/sessions/{sessionId}` | 查询单会话完整 trace |
| GET | `/api/metrics/overview?agentId=` | 获取指标概览（P50/P95） |
| GET | `/api/metrics/series?name=response_first_token_ms` | 获取指标时序数据 |
| GET | `/api/metrics/names` | 获取所有指标名称 |
| WS | `/ws/sessions/{sessionId}` | 对话 WebSocket |

## 项目结构

```
backend/                  Spring Boot 3 + Java 21
  src/main/java/com/demo/textcall/
    core/                 会话管理、响应编排、可见性裁决
    simulation/           场景引擎、事件调度、模拟 agent/model/tool
    observability/        trace 存储、指标聚合、查询服务
    controller/           REST + WebSocket 控制器
    config/               Spring 配置
    store/                运行时状态存储

frontend/                 Next.js 16 + React 19 + TypeScript + Tailwind v4
  app/                    页面路由（/ 和 /observability）
  components/             UI 组件
  hooks/                  WebSocket、音频采集、TTS 播放
  stores/                 Zustand 状态管理
  lib/                    API 客户端、类型定义
```

## 注意事项

- 全内存存储，进程重启后所有会话、trace、指标数据会丢失
- 后端没有真实的 AI 模型，所有回复由 simulation 模块的场景脚本生成
- WebSocket 断开等同于会话关闭
