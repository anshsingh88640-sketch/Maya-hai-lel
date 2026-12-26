# BEST_REPOS_INTEGRATED.md — Maya AI Upgrade Notes

## 1. Built-in Termux (`termux` command in Maya terminal)
Maya keeps its own pure-Kotlin sandboxed shell (files, git, JS) and now drives the official
`com.termux` app through the secure `RUN_COMMAND` intent bridge:

- `termux` — shows install + permission status.
- `termux open` — opens official Termux.
- `termux setup` — one tap installs `python`, `nodejs-lts`, `git`, `gh`, `ffmpeg`, `openssh`, `termux-api`.
- `termux <cmd> [args]` — runs any Termux binary (e.g. `termux python3 script.py`).

Script copy for manual run: `scripts/termux/maya-termux-setup.sh`.
Android 15 blocks executing downloaded ELF files from app-private storage (W^X), so Maya does not
bundle a rootfs or repackage Termux. Heavy builds go to GitHub Actions.

## 2. Best repositories added / integrated
| Area | Repo | License | Status |
|---|---|---|---|
| Feelings / sentiment | [cjhutto/vaderSentiment](https://github.com/cjhutto/vaderSentiment) | MIT | IN APK: lexicon at `assets/emotion/vader_lexicon.txt`, Kotlin port `ai/VaderSentimentEngine.kt`, fused into `MoodEngine` |
| Human-like voice | [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | Apache-2.0 | Catalog + evaluated; APK uses Gemini Aoede + `audio/NaturalSpeechCadence.kt` natural pauses/rate/pitch in Android TTS fallback |
| YouTube automation team | [darkzOGx/youtube-automation-agent](https://github.com/darkzOGx/youtube-automation-agent) | MIT | Wired in `.github/workflows/youtube-automation.yml` (generate + verify + upload) |
| YouTube automation team | [metiutek/tube-assistant](https://github.com/metiutek/tube-assistant) | MIT | Catalog reference for cloud worker |
| Coding team | [SWE-agent/mini-swe-agent](https://github.com/SWE-agent/mini-swe-agent), [cline/cline](https://github.com/cline/cline), [OpenHands/OpenHands](https://github.com/OpenHands/OpenHands) | MIT / Apache-2.0 / MIT | Catalog + evaluated; Maya's native `PlanActObserveAgentLoop` + `AutonomousCodingOrchestrator` remain on-device; these are cloud-worker options |
| Coding team (existing) | FoundationAgents/MetaGPT, Moh4696/build-ai-agents-free | MIT | Already referenced/integrated |

The repo catalog lives in `RepositoryHubManager.initialCandidateRepos` and can be refreshed live
from GitHub in the app (`RepositoryHubManager.inspectGitHubRepository`).

## 3. Heavy automation on GitHub Actions
- `.github/workflows/build-apk.yml` — now runs unit tests before building the APK and publishes the APK release.
- `.github/workflows/maya-heavy-automation.yml` — nightly + manual: unit tests, APK build + SHA-256, test reports, and automated repo research across all four Maya teams.
- `.github/workflows/youtube-automation.yml` — fail-fast generation, ffprobe check, and real YouTube upload when `mode=publish`.

### Secrets to add (GitHub → Settings → Secrets and variables → Actions)
| Secret | Used by | Purpose |
|---|---|---|
| `GEMINI_API_KEY` (and optional `GEMINI_API_KEY_1..5`) | YouTube workflow | Script/voice generation |
| `OPENROUTER_API_KEY`, `OPENAI_API_KEY`, `ELEVENLABS_API_KEY`, `ELEVENLABS_VOICE_ID` | YouTube workflow | Optional model/voice providers |
| `YOUTUBE_CLIENT_ID`, `YOUTUBE_CLIENT_SECRET`, `YOUTUBE_REFRESH_TOKEN` | YouTube workflow publish step | Upload to the channel |
| `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD` (optional) | Release builds | Signed release APK |

In-app keys (GitHub PAT, Gemini, YouTube, Gmail etc.) are entered in Maya's API Manager and are stored encrypted via Android Keystore. Keys packaged in an APK are not secret; keep real keys in app settings or GitHub Secrets only.

## 4. Controls
- In-app: API Manager tab (add/test/toggle providers, YouTube setup wizard), Permission Center, Dev Terminal, Repo Hub, Master Brain.
- Cloud: GitHub Actions workflows above are manual-dispatch friendly, so Maya's GitHub engine can trigger them with the user's PAT.
