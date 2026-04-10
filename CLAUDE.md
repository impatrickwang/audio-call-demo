# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

"语音电话 Demo" — a single-purpose demo exploring **observability** and **concurrency control / cancel semantics** for an LLM-style voice call system. The frontend captures real microphone audio via AudioWorklet (24kHz PCM); the backend simulates ASR, agent/model/tool execution, and TTS — no real ML models, but the full async pipeline (audio upload → ASR → LLM streaming → TTS playback) is exercised end-to-end.

The authoritative design doc is `plan_2026-04-03_text-call-demo-design.md`. **Read it before making non-trivial changes** — it defines the state machines, visibility/arbitration rules, span/event model, and metric definitions that the code is built to satisfy.

## Repository layout

Two independent projects, no monorepo tooling:

- `backend/` — Spring Boot 3 / Java 21 monolith (Maven). Package root `com.demo.textcall`, organized into internal modules: `core` (sessions, response orchestration, arbitration), `simulation` (scenario engine + scheduled fake agent/model/tool events), `observability` (in-memory trace + metrics store), plus `controller`, `config`, `store`. Modules talk via direct method calls — no internal network hops.
- `frontend/` — Next.js 16 + React 19 + TypeScript + Tailwind v4 + Zustand + Recharts. App Router under `app/`, with two pages: `/` (interaction) and `/observability`. State lives in `stores/` (sessionStore, traceStore, metricsStore); WS + API helpers in `hooks/` and `lib/`.

## Commands

Backend (run from `backend/`):
```bash
mvn spring-boot:run            # dev server
mvn test                       # all tests
mvn test -Dtest=ClassName#method   # single test
mvn package
```

Frontend (run from `frontend/`):
```bash
npm run dev          # next dev
npm run build
npm run start
```
There is no lint script and no frontend test runner configured.

## Architecture — what you must understand before editing

### The "single source of truth" rule
`core` is the only place that decides what is visible to the user. `simulation` only emits async events; it never decides whether they are still relevant. The bridge is `AgentEventListener` (a callback interface — not SSE, not a queue) that `core` implements and passes to `simulation` on each `startRun`.

### ResponseArbiter (core)
Every event from simulation passes through `ResponseArbiter.arbitrate(...)` under the session's `ReentrantLock`. An event is `VISIBLE` only if:
1. `event.responseId == session.activeResponseId`, AND
2. response status is `CREATED` or `STREAMING`.

Otherwise it is dropped and recorded as `late_event_dropped`. **Do not bypass this** — late-arriving tokens from a canceled run leaking into a new turn is exactly the bug this demo exists to prevent.

### Cancel + new-run flow (`SessionManager`)
**Text path** (`handleUserMessage`): Holding the session lock: validate → create new turn/response → if an old response is `CREATED`/`STREAMING`, mark it `CANCELING` and call `runManager.cancelRun()` (with a 5s fallback timer that force-transitions to `CANCELED`) → switch `activeResponseId` → snapshot current `FaultConfig` → release lock → `runManager.startRun(...)` → push `response.started`. The lock is held only across the bookkeeping, not across `startRun`.

**Voice path** (barge-in): `handleVadStart` → cancel active response + stop TTS → create new turn → record request/vad spans. Then `handleAsrFinal` → cancel old response again (guard) → create new responseId + TTS processor → `startRun`. The cancel-on-VAD-start provides immediate barge-in: TTS stops and old response becomes invisible before ASR even completes.

### State machines
Response and Run state machines are tabulated in §11 of the design doc — keep code and doc in sync. Key invariants: once a response enters `CANCELING` it is immediately invisible (even before the cancel ack); `agent.completed` arriving on a `CANCELING` response becomes `CANCELED` and is never pushed.

### FaultConfig flow
Global `AtomicReference<FaultConfig>` updated via `PUT /api/fault-config`. SessionManager **snapshots it at startRun time** and passes the snapshot to `EventScheduler`. Do not read the live config from inside the scheduler — the snapshot is what makes a run's behavior reproducible.

### Trace / metrics model
- Span tree: `session → turn → response → agent → (model | tool)*` plus optional `response.cancel`, `tts`, and voice-path `request → (vad, asr)` spans.
- All UI time displays (span durations, event `+Xms`) are anchored to the **turn span's `startTs`**, so SpanTree and EventTimeline are directly comparable. Preserve this when adding visualizations.
- `model.first_token` / `agent.first_token` events are matched back to their spans via `event.attributes.modelCallId` / `responseId` to compute the inline `⚡Nms` first-token latency.
- `MetricsStore` uses 10s buckets and computes P50/P95 by full sort over the bucket — fine for demo scale, do not "optimize" into approximations without a reason.

### Frontend ↔ backend transport
- Control + queries: HTTP REST under `/api/...`
- Conversation: WebSocket at `/ws/sessions/{sessionId}`, wrapped server-side in `ConcurrentWebSocketSessionDecorator` for thread-safe writes. **WS disconnect = session close**; trace/metrics remain queryable but the session itself is gone.

## Frontend gotcha (from `frontend/AGENTS.md`)

> This Next.js version (16.2.2) has breaking changes vs. older training data — APIs, conventions, and file structure may differ. Consult `frontend/node_modules/next/dist/docs/` before writing Next-specific code, and heed deprecation notices.

## Constraints of the current demo
Voice-first (real mic capture via AudioWorklet, simulated ASR/TTS on backend); text input as fallback. No retries; no duplicate-callback handling; one `responseId` = one agent run; all state in memory (lost on restart).
