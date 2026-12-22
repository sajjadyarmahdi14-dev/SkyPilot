# SkyPilot v2.1.0 — Universal Pixel Vision & Free-Model Auto-Discovery

Brand-new, zero-legacy Android Kotlin + Jetpack Compose autonomous agent (`com.sajjad.skypilot`, `versionCode = 3`, `versionName = "2.1.0"`).

## What's New in v2.1.0
- **Universal Pixel Vision (`ScreenAgentService.kt`):** On Android 11+ (API 30+), automatically captures a compressed `720px` / `65%` JPEG screenshot via `AccessibilityService.takeScreenshot(...)` when the Accessibility tree has sparse/unlabeled nodes (`< 6` labeled nodes, e.g., video editors, games, canvases) or when the user asks a visual question (`"what do you see"`, `"this"`, `"این چیه"`). Attached natively as `image_url` data URL (OpenAI-compatible) or `inline_data` (Google Gemini).
- **Dynamic Free-Model Auto-Discovery & Auto-Switch (`ApiKeyPool.kt` + `AgentClient.kt`):**
  - **OpenRouter:** `GET /api/v1/models` filtering `:free` / zero-pricing models, ranking vision-capable + fast models first.
  - **Google AI:** `GET /v1beta/models?key=...` filtering `generateContent`-capable `gemini-*` flash/pro models.
  - **Groq / Custom:** `GET /models`.
  - **Setup UI:** `Search Free Models` and `Auto-Pick Best Free` buttons right inside the **Multi-Key API Pool** card, plus automatic rotation across both saved keys AND discovered free models on HTTP `429`/`5xx`/timeouts.
- **Real Multi-Agent Coordination (`AgentLoop.kt`):** Parallel `coroutineScope`/`async` gathering across **Screen Pilot**, **Memory**, and **Chat** (notifications/emails) before each LLM decision, driving live status updates across all 4 Agent cards.

## Build via GitHub Actions
Push the contents of `skypilot-android/` to GitHub and open **Actions** → **Build SkyPilot APK**. The workflow runs `./gradlew :app:testDebugUnitTest :app:assembleDebug` and uploads **`SkyPilot-debug-apk`**.
