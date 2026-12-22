# Jarvis (جارویس) v3.0.0 — Android AI Phone Agent

**Version:** `3.0.0` (`versionCode = 5`) · **Package:** `com.sajjad.skypilot` (kept unchanged for seamless GitHub Actions & repo drop-in)

## What's New in v3.0.0
1. **Jarvis (`جارویس`) Brand & Persona**
   - Full UI, launcher label, Dynamic Island, Spotlight, notifications, and system prompt renamed to **Jarvis (`جارویس`)**.
2. **Hands-Free Voice Wake Word & Dismiss Word**
   - Toggleable Android 14+ `WakeWordService` (`foregroundServiceType="microphone"`).
   - **Wake:** `"جارویس"` / `"هی جارویس"` / `"Jarvis"` / `"Hey Jarvis"` (supports inline commands like `"جارویس دوربین رو باز کن"`).
   - **Dismiss / Close:** `"جارویس ببند"` / `"خاموش شو"` / `"Jarvis close"` / `"Jarvis stop"` — stops task/TTS and hides overlays immediately.
   - Instant one-tap alternatives: edge-snapping **Floating Mic Orb** (tap = listen, **long-press** = floating command bar) + **Quick Settings Tile**.
3. **Unlimited Natural Conversation (No `1/10` Counter!)**
   - Completely removed `1/10` step badges from Dynamic Island, Home timeline, and Spotlight.
   - Sliding multi-turn `conversationHistory` keeps natural chat continuous with no 10-turn cutoff (only a silent internal anti-loop safety cap).
4. **Fast Brain, Multi-Action Batching & Bulletproof Free Models**
   - Multi-action `batch` & `scroll` support, pooled HTTP keep-alive `OkHttpClient`, hedged race across top 2 keys/models.
   - Strict non-chat exclusion in `discoverFreeModels` (`lyria`, `music`, `audio`, `tts`, `whisper`, `speech`, `embed`, `rerank`, `moderation`, `guard`, `imagen`, `dall-e`, `flux`, `sdxl`, `video`, `veo`, `sora`, requiring `"text"` in `output_modalities`).
   - Safe `optNonNullString` rejects `JSONObject.NULL`, literal `"null"`, and blank strings.
   - Ranks `gemma-4` > `gemma-3` > `gemini` > `qwen` > `llama` > `mistral` above `nemotron`.
5. **Skydive-Grade Living UI & 4 Real Parallel Agents**
   - Animated breathing `LivingVoiceOrb`, `StarterChipsRow`, `ExpandableStepCard`, `SelectableErrorCard`, `statusBarsPadding()` / `navigationBarsPadding()`.
   - Real concurrent `coroutineScope`/`async` orchestration of **Screen Pilot**, **Vision & UI Analyst**, **Memory & Context**, and **Chat & Notifications**.
   - Universal Pixel Vision (`android:canTakeScreenshot="true"`, API 30+), Clipboard+`ACTION_PASTE` typing fallback, `AppMatcher` fuzzy matching, Wake-on-LAN, Termux bridge, `DrawShapes` (`Paint.Cap.ROUND` only), `SfxEngine`.
6. **Diagnostics & Tests**
   - Per-key `Test Key` button with exact HTTP code/latency/error, accurate `READY`/`COOLDOWN`/`ERROR` badges, full untruncated selectable error card.
   - **28 pure-JVM unit tests** in `SkyPilotUnitTest.kt`.

## Build via GitHub Actions
Push the `skypilot-android/` folder contents to your repository. `.github/workflows/build-apk.yml` automatically runs:
```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```
and uploads the APK artifact (`SkyPilot-debug-apk`).
