# Third-Party Repository Evaluation & Notices (Maya AI)

This document records the exact GitHub repositories evaluated during the **Three Repository Technical Integration**, their commit SHAs, licenses, which concepts/patterns were adapted, and which components were intentionally rejected to preserve Android 15 (`targetSdk 35`) compatibility, Google Play policy compliance, free-only operation, and license hygiene.

---

## 1. `termux/termux-app`
- **Source:** `https://github.com/termux/termux-app.git`
- **Evaluated Commit:** `e61a5bec9cb0a4b69476c35d08381a3ab94c6c4d`
- **License:** **GPLv3 only** (root repository). Exceptions:
  - `terminal-emulator` & `terminal-view`: reuse `jackpal/Android-Terminal-Emulator` (**Apache 2.0**).
  - `termux-shared`: **MIT** (with GPLv3 exception on `com/termux/shared/termux/*`, GPLv2+CE on `file/filesystem/*`, Apache 2.0 on `StreamGobbler.java`).
- **Used / Adapted (Clean-Room Kotlin, zero GPLv3 code copied):**
  - Official `2026.02.12-r1+apt.android-7` bootstrap release URL structure and SHA-256 digests (`aarch64`, `arm`, `i686`, `x86_64`) referenced as immutable verification metadata in `TermuxBootstrapCatalog.kt`.
  - Clean-room VT100/ANSI escape-sequence parser and scrollback screen buffer implemented in `AnsiTerminalBuffer.kt`.
- **Rejected:**
  - All GPLv3-only `termux-app` and `com/termux/shared/termux/*` source files (avoiding GPLv3 copyleft obligations on Maya).
  - Native `libtermux.so` PTY build (`terminal-emulator/src/main/jni/termux.c` via `ndkBuild` NDK `29.0.14206865`) — build container has no NDK/CMake.
  - Lowering `targetSdkVersion` to `28` (Termux uses API 28 to bypass Android 10+ W^X restrictions on `execve()` in writable app data; Maya keeps `targetSdk 35`).

---

## 2. `Moh4696/build-ai-agents-free`
- **Source:** `https://github.com/Moh4696/build-ai-agents-free.git`
- **Evaluated Commit:** `1a4f3009a8f7bed11317c5c097b0f5da9e263dbb`
- **License:** **MIT License** (`Copyright (c) 2026 m0h (@exploraX_)`)
- **Used / Adapted (Kotlin):**
  - Tool-calling agent pattern (`src/02_agent_with_tools.py`), thread-scoped memory checkpointer (`src/03_agent_with_memory.py`), free provider fallback with live selection (`src/04_agent_with_fallback.py`), and combined Plan → Act → Observe loop (`src/agent.py`) adapted into `com.example.brain.PlanActObserveAgentLoop.kt`.
  - Wired onto Maya's existing `ApiRouterManager` (preserving Gemini + configured free providers), `MayaMemoryRepository` (upgraded from RAM-only `InMemorySaver` to persistent Room DB), and `MayaAutonomousControlEngine` (all 21 tools).
- **Rejected:**
  - Python runtime dependencies (`langchain`, `langchain-groq`, `langchain-google-genai`, `langchain-community`, `duckduckgo-search`, `python-dotenv`).
  - Automatic addition of any paid LLM providers or external API keys.

---

## 3. `nodejs-mobile/nodejs-mobile-react-native`
- **Source:** `https://github.com/nodejs-mobile/nodejs-mobile-react-native.git`
- **Evaluated Commit:** `4eb92533b8517b5b99224b1d81c9c5ab3e5ef220`
- **License:** **MIT License** (`Copyright (c) 2017 Janea Systems, Inc. and Contributors`)
- **Used / Adapted (Kotlin):**
  - Background worker execution thread, persistent writable `nodejs-project` directory, and named bi-directional message channel architecture (`RNNodeJsMobileModule.java` / `rn-bridge`) adapted into `com.example.dev.NodeMobileBridge.kt`.
  - Backed today by Maya's embedded pure-JVM Rhino engine (`EmbeddedJsRuntimeEngine`, ES6-partial, sandboxed `ClassShutter`, instruction/time guards), with automatic native `libnode.so` probe and honest `package.json`/native-addon compatibility guard routing native builds to GitHub Actions cloud workers.
- **Rejected:**
  - React Native plugin (`RNNodeJsMobilePackage.java`, `ReactContextBaseJavaModule`, JS bridge module).
  - Native C++ JNI compilation (`android/CMakeLists.txt`, `native-lib.cpp`, `rn-bridge.cpp`): verified that `android/libnode/` in the cloned repo contains **headers only** (`include/node/*.h`), with **no `libnode/bin/` directory and no prebuilt `libnode.so` binaries**, and this build container has no Android NDK or CMake (`ndkVersion 24.0.8215888`).

---

## 4. `cjhutto/vaderSentiment`
- **Source:** `https://github.com/cjhutto/vaderSentiment`
- **License:** **MIT License**
- **Used / Adapted:** Official `vader_lexicon.txt` bundled read-only at `app/src/main/assets/emotion/vader_lexicon.txt`; rule-based scoring logic ported to Kotlin in `com.example.ai.VaderSentimentEngine` (negation, boosters, ALLCAPS, punctuation emphasis, `but` contrast, special idioms) and fused into `MoodEngine` as a sentiment cue. A small Hinglish add-on lexicon was added by Maya AI.
- **Citation:** Hutto, C.J. & Gilbert, E.E. (2014). VADER: A Parsimonious Rule-based Model for Sentiment Analysis of Social Media Text. ICWSM-14.

## 5. Evaluated YouTube / Coding / Voice Repositories (not bundled in APK)
- `darkzOGx/youtube-automation-agent` (MIT, ~5.8k stars) — run on GitHub Actions by `.github/workflows/youtube-automation.yml`.
- `metiutek/tube-assistant` (MIT) — catalog reference for the cloud YouTube pipeline.
- `SWE-agent/mini-swe-agent` (MIT), `cline/cline` (Apache-2.0), `OpenHands/OpenHands` (MIT) — cloud/backend coding agents, catalog only.
- `k2-fsa/sherpa-onnx` (Apache-2.0) — optional future on-device neural TTS; model weight licenses are separate.

## Additional Bundled Runtime Libraries (Existing)
- **Eclipse JGit** (`org.eclipse.jgit:org.eclipse.jgit:6.10.0.202406032230-r`) — EDL 1.0 (BSD-style)
- **Mozilla Rhino** (`org.mozilla:rhino:1.7.15`) — MPL 2.0
- **SLF4J NOP** (`org.slf4j:slf4j-nop:2.0.16`) — MIT
