# Cloak Agent — build checklist (all six phases)

`[DONE]` means built and checked in this environment (build, unit tests or plain
SQLite). `[NEEDS DEVICE]` means the code exists and compiles but only a real
phone or emulator can prove it. Nothing in this file is marked DONE without a
check behind it.

## Phase 1 — foundation

- [DONE] Gradle/Compose project, SDK 37.1, minSdk 29, package `com.cloak.agent`
- [DONE] Room database, entities, DAOs, explicit migrations (no destructive fallback)
- [DONE] Manual `AppContainer` with lazy singletons
- [DONE] Task, step and tool-log records with a recorder interface
- [DONE] Engine abstraction (fake + llama.cpp) and engine settings
- [DONE] Application shell and navigation
- [NEEDS DEVICE] The app starts and looks right on a phone
- [DONE] Unit tests for schema validation and the repository

## Phase 2 — agent loop

- [DONE] Plan / execute / judge path for risky steps
- [DONE] Tool-call loop: one JSON call per step, final answer, error feedback
- [DONE] JSON schema validation against the real tool schema
- [DONE] Approval gate, high-risk policy, `perform_gesture` always asks
- [DONE] Step and task timeouts, stop button, cancel path
- [DONE] Retry and backoff with bounded attempts, duplicate-call detection
- [DONE] Tool result and screen summary shortening before Room
- [NEEDS DEVICE] Approval dialogs and stop button in the real UI
- [DONE] Orchestrator and parser unit tests

## Phase 3 — phone tools

- [DONE] 4 device tools (battery, storage, network, time)
- [DONE] 8 file tools over SAF (list, search, read, write, create, move, delete, share)
- [DONE] DOCX text extraction and page-count-only PDF handling
- [DONE] File indexer with persistence, cancel and progress
- [DONE] 6 screen tools on the accessibility service (inspect, click, scroll, type, gesture, back)
- [DONE] Screen model caps (600 nodes, depth 25), foreground app detection, block list
- [DONE] `ScreenActionGuard`: interval, per-task cap, repeated clicks, verify
- [DONE] Screenshot capture with a bounded cache of 10 files
- [DONE] 4 app tools (list, open, info, share)
- [NEEDS DEVICE] Accessibility capture on a real phone, including WebView and Compose apps
- [NEEDS DEVICE] Gesture typing on the system keyboard
- [NEEDS DEVICE] `capture_screen` on Android 11+
- [NEEDS DEVICE] Share sheet through the FileProvider
- [DONE] Unit tests for file helpers, indexer, screen parsing, guard and policy

## Phase 4 — memory

- [DONE] Memory entity, FTS4 table, triggers, 1→5 migrations
- [DONE] Keyword extractor and pure ranker (no embeddings)
- [DONE] Explicit save, pending suggestions, approve/reject, pin, delete
- [DONE] Prompt memory block within a 300-token budget
- [DONE] Injection into new tasks; the engine may save through a memory tool
- [DONE] Eviction at 2,000, least used non-pinned first
- [DONE] Memory log line contains ids only, never content
- [NEEDS DEVICE] Memory screen interaction
- [DONE] Memory unit tests, including FTS sync on plain SQLite

## Phase 5 — conversations and model

- [DONE] Conversations with messages, rename, delete, continue
- [DONE] Per-conversation engine and settings snapshot
- [DONE] History trimming inside the context budget
- [DONE] GGUF chooser, copy into `files/models/`, 4 GB hard cap, 3 GB warning
- [DONE] llama.cpp JNI layer, CMake, pinned tag `b7525`, arm64 only
- [DONE] Engine failure reporting (`NATIVE_UNAVAILABLE`, `MODEL_LOAD_FAILED`)
- [NEEDS DEVICE] Real GGUF inference and token speed
- [NEEDS DEVICE] Conversation UI
- [DONE] Engine and prompt tests with a fake bridge

## Phase 6 — test and optimize

- [DONE] Full `:agent:testDebugUnitTest` pass: 230 tests, 0 failures
- [DONE] Full `:agent:assembleDebug` pass, APK 70,013,738 bytes
- [DONE] Integration test: two tools then a final answer
- [DONE] Integration test: cancelled task leaves no running step
- [DONE] Integration test: approval that never arrives times out cleanly
- [DONE] Integration test: throwing tool becomes a failed step, task continues
- [DONE] Integration test: retry then give up (3 attempts, failed step)
- [DONE] Integration test: duplicate-click guard across two steps
- [DONE] Integration test: memory save → search → inject
- [DONE] Integration test: conversation trimming inside the context
- [DONE] Room 5→6 index migration checked against schema `6.json`
- [DONE] Token streaming batched (8 pieces or newline), live text capped at 4,000 chars
- [DONE] Task timeout and cancellation rewrite running steps, so none stay RUNNING
- [DONE] Screenshot cache cleared when a task ends
- [DONE] Background stop: cancel indexer/task, unload model, clear screenshots
- [DONE] Startup work off the main thread (`Dispatchers.IO`, lazy container)
- [DONE] Permissions trimmed: only network state + Wi-Fi state remain
- [DONE] Unused WorkManager dependency removed (it added WAKE_LOCK, BOOT_COMPLETED, FOREGROUND_SERVICE)
- [DONE] `allowBackup="false"`, non-launcher components `exported="false"`
- [DONE] No info-level logging of file or memory content
- [DONE] README rewritten as a complete guide with a troubleshooting table
- [NEEDS DEVICE] Real cold-start time (APK and DEX numbers are measured, startup time is not)
- [NEEDS DEVICE] Battery drain, RAM peak and heat with a local model
- [NEEDS DEVICE] Native llama.cpp build and inference
- [NEEDS DEVICE] Every UI screen and every tool against real Android
