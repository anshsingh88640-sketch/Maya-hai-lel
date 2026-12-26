# Maya AI — Key Slots, Voice Lock, Repo Absorb & YouTube Automation Guide

## 1. API Keys kahan daalna hai (sab app ke andar, encrypted)

**Settings → "API Key Slots (Config Only)" card** (Android Keystore se encrypted):

| Provider | Slots | Maya me kaam |
|---|---|---|
| Google AI Studio / Gemini | 5 | Live voice (Aoede) + normal chat — primary |
| Groq | 2 | Fast text fallback jab Gemini busy / 429 ho |
| OpenRouter | 2 | Coding, reasoning aur structured tasks — primary |
| Hugging Face | 1 | Last fallback |

Routing order (automatic, key fail/429 hone par agli key):
- Chat / voice text: **Gemini → Groq → OpenRouter → Hugging Face**
- Coding / reasoning: **OpenRouter → Gemini → Groq → Hugging Face**
- Live voice audio hamesha Gemini par hi rehti hai.

**Settings → "GitHub API Token & Cloud Repo" card:**
- GitHub Personal Access Token (PAT)
- Optional default repo (`owner/repo`) + workflow file
- "Test Connection" aur "Auto-Detect & Pick Repo"

**Hub → API tab → "YouTube Setup" wizard:**
- OAuth Client ID, OAuth Client Secret, OAuth Access Token, optional YouTube Data API key.
- Ye Google Cloud Console wale credentials hain. App inhe encrypted rakhta hai.

Note: Termux ki koi API key nahi hoti. Termux:API ek free helper app hai (F-Droid se), jo `termux-battery-status` jaise commands chalata hai. Maya ka `termux` command bina key ke kaam karta hai.

## 2. Termux (Maya khud chalati hai)

1. Phone me official Termux (F-Droid) install hona chahiye. Agar nahi hai to Maya terminal me `termux` likho → status + guide milegi.
2. Termux me: Settings → allow external apps (`allow-external-apps=true` in `~/.termux/termux.properties`) + Maya ko RUN_COMMAND permission.
3. Maya terminal me:
   - `termux` — install + permission status
   - `termux open` — Termux app kholo
   - `termux setup` — ek command me python, nodejs-lts, git, gh, ffmpeg, openssh, termux-api install
   - `termux python3 script.py` — koi bhi Termux command Maya se chalao

Bina Termux ke bhi Maya ke paas built-in workspace shell, embedded Git (JGit), JavaScript (Rhino) aur GitHub Actions cloud worker hai.

## 3. Voice Lock (sirf Boss ki aawaz)

- Setup: Settings → "Voice Guard" ON + onboarding me 3 voice samples record karo.
- `VoiceLockManager` ab MFCC (timbre fingerprint) + pitch + ZCR + band energy se match karta hai. Similarity formula open-source speaker-verification approaches (MFCC + cosine, jaise SpeechBrain / 3D-Speaker me use hota hai) par based hai; bhaari neural model APK me bundle nahi hai.
- Away / Guard Mode ON hone par:
  - Boss match → strike reset, sab commands allowed.
  - Stranger strike 1 → warning, actions block.
  - Stranger strike 2 → screen lock.
- PIN fallback: Settings me 4–8 digit PIN set karo, taaki noise me lockout na ho.
- Peak accuracy ke liye: 3 samples shaant kamre me, normal volume me, "Hey Maya, main Ansh bol raha hoon" bolo.

## 4. GitHub repo paste karke pura code + features lena

**Hub → Repos tab → "Absorb Full GitHub Repo (Code + Features)":**
1. Repo link paste karo → "Absorb Full Code & Features".
2. Maya repo ko `Maya/GitHub/Repositories/<owner>_<repo>` me clone karti hai (embedded JGit).
3. Har text file scan hoti hai: languages, line count, feature areas (YouTube upload, TTS, agents, automation, etc.), aur unsafe script / secret flags.
4. Report `Maya/GitHub/Repositories/<repo>_ABSORPTION.md` me save hoti hai.
5. Repo ek installed Skill ban jata hai — Maya ke prompts, coding agent aur cloud workers isko use kar sakte hain.

Honest limit: Android app khud ka APK runtime me patch nahi kar sakti. Absorbed code workspace me rehta hai (padhna, reuse, feature-branch upgrade ke liye). Kabhi bhi auto-execute nahi hota.

## 5. YouTube video: kaun banayega, kaun upload karega

- Video **GitHub Actions cloud par banti hai** (`youtube-automation.yml` → `darkzOGx/youtube-automation-agent` + FFmpeg).
- **Aapko sirf 1 baar GitHub repo Secrets daalne hain:**
  `GEMINI_API_KEY`, `OPENROUTER_API_KEY` (optional), `OPENAI_API_KEY` (optional), `ELEVENLABS_API_KEY` + `ELEVENLABS_VOICE_ID` (optional), `YOUTUBE_CLIENT_ID`, `YOUTUBE_CLIENT_SECRET`, `YOUTUBE_REFRESH_TOKEN`.
- Uske baad Maya se bolo: "Maya, YouTube par [topic] ki short video banao aur upload karo".
  Maya `youtube_automation_workflow` tool chalati hai (`mode=publish`, `privacyStatus`, `language`, `confirmPublic`), status poll karti hai, aur complete hone par batati hai.
- Public upload ke liye `confirmPublic=YES` zaroori hai (safety gate). Default private rehta hai.
- Aapko manually video banane ki zaroorat nahi — bas Secrets ek baar set karne hain.

## 6. Naye agents / skills / commands future me

- Skills: `AgentSkillsRegistry.builtInSkills` me naya `AgentSkillSpec` add karo, ya Hub → Skills tab se GitHub link paste karke koi bhi SKILL.md wala repo add karo.
- Commands: `MayaToolRouter.kt` me naya tool name + handler add karo, phir system prompt/tool list me register karo.
- Agents: `MasterBrainSupervisor` + `AgentTeamDirectory` me existing 20 roles/18 teams hain; naya role wahan add hota hai.
