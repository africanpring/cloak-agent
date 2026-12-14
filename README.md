# Cloak Agent — on-device AI agent for Android

Cloak Agent is a phone agent, not a chat app. You give it an instruction. It plans,
calls tools on the phone, checks each result and asks you before a sensitive action.
The model, the files, the memories and the task history stay on the device.

All six phases of the build are complete. The Kotlin build and unit tests pass here.
The native llama.cpp library and every UI flow still need a real phone. See
[CHECKLIST.md](CHECKLIST.md) for a line-by-line DONE / NEEDS DEVICE list.

## What is verified, and what is not

| Area | State |
|---|---|
| `:agent:testDebugUnitTest` | **Passed**, 230 tests, 0 failures |
| `:agent:assembleDebug` | **Passed**, APK 66.8 MiB, no native code |
| Room schema | Version **6**, exported to `agent/schemas/`; every migration checked on plain SQLite |
| Database on a phone | Not run (no device or emulator) |
| native llama.cpp build | **Not built**: this sandbox has no NDK or CMake; see the exact error below |
| Model inference | Not run |
| Accessibility, screens, share sheet, SAF UI | Not run |
| Battery and RAM on a phone | Not measured |

## Requirements

* Android Studio (latest stable) or JDK 21 plus Android SDK.
* SDK Platform **37.1** (`compileSdk 37`, `compileSdkMinor 1`) and build-tools 37.
  Compose 1.13.1 refuses platform 37.0.
* A phone with Android 10 (API 29) or newer. Android 11+ is needed for
  `capture_screen`.
* About 4 GB free on the phone for a model plus the app.
* Optional for the real model: NDK **28.2.13676358** and CMake **3.22**.

## Build it

```bash
# plain app, fake engine, no NDK needed
./gradlew --no-daemon :agent:assembleDebug

# tests
./gradlew --no-daemon :agent:testDebugUnitTest

# install on a connected phone
./gradlew :agent:installDebug
```

The APK is at `agent/build/outputs/apk/debug/agent-debug.apk`.

On a 4 GB build machine, run assemble and tests as two separate commands. Two
Kotlin compilations in one Gradle call can kill the daemon.

### Build with the real llama.cpp engine

Pinned version: **llama.cpp tag `b7525`**. The JNI layer uses that tag's API
(`llama_model_get_vocab`, `llama_batch_get_one`, sampler chain).

1. In Android Studio: SDK Manager → SDK Tools → install **NDK 28.2.13676358**
   and **CMake 3.22.1**.
2. Fetch the sources once:
   ```bash
   ./gradlew :agent:fetchLlamaCpp -PwithLlama=true
   ```
   This clones tag `b7525` into `agent/src/main/cpp/llama.cpp/` (gitignored). A
   manual clone of the same tag there works too.
3. Build with native code:
   ```bash
   ./gradlew --no-daemon :agent:assembleDebug -PwithLlama=true
   ```
   Only `arm64-v8a` is built. The first build compiles llama.cpp and takes
   several minutes.

Without `-PwithLlama=true` the app has no `libcloak_llama.so`. It says so in
Settings ("Native llama.cpp: Not in this build"), reports `NATIVE_UNAVAILABLE`
if a task tries to use a model, and stays on the fake engine. Nothing is faked.

**Native build result here:** `-PwithLlama=true` stops at configuration with
`NDK not configured. Download it with SDK manager. Preferred NDK version is
'28.2.13676358'.` The JNI source has **not** been compiled. The first real build
may need small API fixes.

## Get a GGUF model

**Download in the app.** Settings → **Download a model** has two Qwen2.5 instruct
models (1.5B and 3B, Q4_K_M). The app downloads the file from Hugging Face into
`files/models/`, checks its size and SHA-256, and makes it the active model. A
stopped download continues from the same place next time.

**Import a file.** You can still bring your own file:

1. On a computer, download one `.gguf` file from a GGUF publisher (for example
   Hugging Face). Recommended for an 8 GB phone: **1B–3B parameters, Q4_K_M,
   instruct-tuned** (Llama 3.2 1B/3B Instruct, Qwen2.5 1.5B/3B Instruct, Gemma 2
   2B, Phi-3.5-mini).
2. Copy the file to the phone (USB, download folder, anything).
3. In the app: Settings → **Import a .gguf model**, pick the file, then **Use**.
   The app copies it to `files/models/`.

Size rules: files over **4 GB** are refused, files over **3 GB** warn. Memory
use is roughly file size × 1.3 plus 200–400 MB. A 3B Q4_K_M is about 2 GB, so a
task needs about 2.6–2.8 GB of RAM.

## First run

1. Install the APK and open the app.
2. **Access** tab, screen control: switch on Cloak Agent in Android's
   accessibility settings. If Android says the setting is restricted, allow
   restricted settings for this app first (Android 13+).
3. Same tab: **Add folder**, pick a folder with documents, wait for indexing.
4. **Settings**: keep the fake engine, or import a model and press **llama.cpp**.
   Set temperature/top-p/context/max output if you want. Defaults are fine.
5. **Settings**: decide about automatic memory, and the model limits.
6. **Agent** tab: type an instruction, for example "check my battery and storage".
   Approve any action that asks. Use **Stop task** at any time.

## How it works

* **Agent loop.** The engine picks one JSON tool call per step. The orchestrator
  validates it against the tool's real JSON schema, checks context, permissions
  and approval, runs it with a timeout, logs it, and feeds the result back. The
  loop stops at a final answer, a failure, the step limit or the task timeout.
* **25 tools.** 4 device, 8 file (SAF), 6 screen (accessibility), 4 app,
  3 memory. There is no shell and no way to name anything but a registered tool.
* **Approval.** High-risk tools always ask. `perform_gesture` always asks.
  `type_text` asks when the target app is not this app. Pausing phone control
  stops screen tools immediately.
* **Memory.** Keyword-based, not semantic. FTS4 finds candidates; one pure
  ranker orders them by keyword overlap, title hit, pinned, recency and use
  count. Cap: 2,000 memories; the least used non-pinned one is evicted. Low
  confidence suggestions wait for you on the Memory screen.
* **Conversations.** Each conversation keeps its messages, the engine name and a
  snapshot of the generation settings. Continuing one sends recent turns to the
  model within the context budget.

## Permissions (final list)

Declared in `AndroidManifest.xml`:

| Permission | Why |
|---|---|
| `INTERNET` | model download from the list in Settings |
| `ACCESS_NETWORK_STATE` | `get_network_status` tool |
| `ACCESS_WIFI_STATE` | Wi-Fi transport details for the network tool (SSID is never read) |
| `com.cloak.agent.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | added by AndroidX for its own internal receivers; normal and harmless |

That is the whole list. No storage, no foreground service, no notification, no
overlay, no wake lock. The network is used only to download a model from the
short list in Settings. Files come only from SAF folder grants.
Accessibility is a user-enabled service, not a runtime permission. The debug APK
is marked debuggable by the debug build type; a release build is not. `allowBackup`
is `false`. Every component that is not the launcher is `exported="false"`.

## Troubleshooting

| Message / code | Meaning | What to do |
|---|---|---|
| `SERVICE_DISABLED` | Accessibility service is off | Access tab → enable screen control |
| `PHONE_CONTROL_PAUSED` | Pause switch is on | Turn pause off |
| `APP_BLOCKED` | The app in front is on the block list | Remove it from Blocked apps |
| `TARGET_NOT_FOUND` | No element with that id or text | Run `inspect_screen` again and use a fresh node id |
| `AMBIGUOUS_TARGET` | Several elements share the text | Use the node id instead |
| `APP_NOT_FOUND` | Package is not installed | Check the package id |
| `PERMISSION_DENIED` | A tool permission is missing | Grant it on the Access tab |
| `PRECONDITION_FAILED` | Wrong context (for example no file engine) | Use the tool from a task, or import a model first |
| `OUTSIDE_GRANTED_TREE` | URI is not under a granted folder | Add that folder first |
| `FILE_NOT_FOUND` / `FILE_EXISTS` | File state changed | Re-search and retry |
| `UNSUPPORTED_TYPE` | PDF text or another unsupported format | PDF text is not supported (see limits) |
| `TOO_LARGE` | File over the read limit (20 MB) | Use a smaller file |
| `TIMEOUT` | Tool took longer than the step limit | Retry, or raise the limit |
| `DUPLICATE_ACTION` | Same call with the same arguments | Change the call; the agent skips repeats |
| `EXECUTION_FAILED` | The tool threw or the OS refused | Read the message; often a missing grant |
| `NATIVE_UNAVAILABLE` | This build has no native llama.cpp | Rebuild with `-PwithLlama=true` |
| `MODEL_LOAD_FAILED` | No model, bad file, or not enough RAM | Import a smaller Q4_K_M model |
| `CONTEXT_TOO_SMALL` | Rules + schemas + output do not fit | Raise context in Settings |
| `BAD_TOOL_CALL` | Model reply was still wrong after one repair | Try again, lower temperature, use a better instruct model |
| Screen control says "restricted" | Android 13+ sideload restriction | App info → Allow restricted settings |

## Known limits

* **PDF text is not supported.** Android's `PdfRenderer` has no text API. The app
  reads the page count and returns `UNSUPPORTED_TYPE` for text. OCR is not built.
* **Accessibility restriction.** On Android 13+ a sideloaded app needs "Allow
  restricted settings" before accessibility can be enabled. Google Play has
  strict policy for accessibility use; this app is not submitted or approved.
* **Battery and heat.** A local 1–3B model uses CPU for every token. Expect short
  battery life and a warm phone during long answers. The app stops work, cancels
  a running task and frees the model when it leaves the foreground. No wake locks.
* **Keyword memory only.** A memory phrased with different words may be missed.
  No embeddings, no semantic search claim.
* **ChatML prompt.** Models with a different chat template answer worse. There
  is no per-model template setting yet.
* **No constrained decoding.** The app validates and repairs JSON instead of
  forcing a grammar in llama.cpp.
* **No instrumented tests.** There is no device in the build environment.

## Performance and hygiene (phase 6 changes)

* **Room version 6** adds four indexes used by real queries: tasks by
  `createdAt`, file index by `(sourceFolderId, displayName)`, memories by
  `keywords`, and memories by `(status, pinned)`. No table or row changes.
* **Token streaming is batched**: one state update per 8 pieces or per newline,
  and the live text is capped at 4,000 characters. This cuts recompositions per
  token. It is a reasoned fix, not a measured benchmark.
* **Screenshots are deleted after every task**, and the cache was already capped
  at 10 files during use. Share copies stay in `cache/share` for the share sheet.
* **Background behaviour**: when the app goes to the background, indexing stops,
  an active task is cancelled and the llama.cpp model is unloaded. No wake locks,
  no services, no alarms.
* **Tool results are shortened before Room** (2,000 characters; screen summaries
  1,200) and the memory log line no longer includes memory text.
* **Startup**: the container and database are lazy. The only work in
  `Application.onCreate` is two coroutines on `Dispatchers.IO` (folder grants and
  the pause switch). The database opens on Room's own executor. Heavy singletons
  (model store, llama engine) are created on first use.
* **APK and DEX measurement**: 70,013,738 bytes (66.8 MiB) debug APK; 18 dex
  files, about 30k classes and about 164k method references in total. Most of it
  is Compose and the Material icon pack, not app code.

## Database and migrations

Room version **6**, schema exported, destructive migration **off**. Explicit
migrations: 1→2 folders and file index, 2→3 blocked apps, 3→4 generation
settings, 4→5 memories + FTS4 + conversation engine snapshot, 5→6 indexes only.
Each migration was checked against the exported schema on plain SQLite.

## Tests

230 JVM tests, 0 failures. They cover schema validation, the tool registry, the
orchestrator (both the plan path and the tool-call loop), file/SAF helpers, DOCX,
screen models, guard and policy, prompts and parsing, the llama engine with a
fake bridge, memory, and phase 6 integration flows (two tools then final answer,
cancellation, approval timeout, throwing tool, retries, duplicate clicks, memory
injection, conversation trimming).

The integration tests use in-memory fakes (`InMemoryRecorder`, fake DAOs, fake
llama bridge). Room and Android UI cannot run on this JVM, so those parts are
verified on plain SQLite and by reading the code, not by an instrumented test.

## Project layout

```
agent/src/main/java/com/cloak/agent
├─ accessibility/   the only service that can see other apps
├─ agent/           orchestrator, engine interfaces, recorder, approval
├─ ai/              prompt assembly, parsing, tool catalog, llama engine
├─ data/            Room database, DAOs, entities, repository
├─ di/              manual dependency container
├─ files/           SAF, indexer, search, readers, trash
├─ memory/          keywords, ranker, extractor, block, repository
├─ phone/           screen model, guard, app/share/screenshot services
├─ tools/           25 tools in device/file/screen/app/memory packages
├─ ui/              Compose screens, view model, navigation
└─ AgentApplication.kt
agent/src/main/cpp   optional llama.cpp JNI and CMake
agent/src/test/java  JVM tests
agent/schemas/       exported Room schemas 1..6
```
