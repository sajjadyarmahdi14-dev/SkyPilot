# SkyPilot (Android)

Brand-new, zero-legacy Android Kotlin + Jetpack Compose screen-first autonomous agent (`com.sajjad.skypilot`).

## Architecture
- **Gradle 8.7 + AGP 8.4.2 + Kotlin 1.9.24 + Compose BOM 2024.06.00** (`minSdk 26`, `compileSdk 34`, `targetSdk 34`)
- **Pure OkHttp LLM client** (`AgentClient.kt`) supporting native Google Gemini (`generateContent`) and OpenAI-compatible endpoints (OpenRouter, Groq, Custom)
- **Multi-Key Smart Router** (`ApiKeyPool.kt`) with rolling latency tracking, automatic cooldowns on `429`/`5xx`/timeouts, and failover across all saved keys
- **Single Autonomous Pipeline** (`AgentLoop.kt`) — zero `LocalCommandRouter`, zero regex hijacking, up to 10 steps with loop prevention and Silent Skydive Mode
- **Live Screen Reader & Gesture Engine** (`ScreenAgentService.kt`) with `SafetyGuard.kt` Regex + Luhn redaction and destructive-action confirmation checks
- **Floating HUD** (`FloatingHud.kt`) — pure-Canvas Dynamic Island Pill and animated Ghost Cursor (`Paint.Cap.ROUND` only)
- **Live Voice Engine** (`LiveVoiceEngine.kt`) — word-by-word partial transcript streaming, 3000 ms silence tolerance, instant EN/FA barge-in (`jarvis`, `stop`, `بایست`, `صبر کن`, `جارویس`)

## Build in GitHub Actions
1. Create a new GitHub repository and push this entire folder.
2. Open the **Actions** tab and run **Build SkyPilot APK** (or push to `main`).
3. Workflow runs `./gradlew :app:testDebugUnitTest :app:assembleDebug` and uploads `SkyPilot-debug-apk`.

## Local Setup
1. Install the APK on Android 8.0+.
2. Open **Setup** tab:
   - Enable **Accessibility Service** (`SkyPilot Screen Pilot`)
   - Enable **Overlay** permission
   - Grant **Microphone** and **Notifications**
   - Add one or more API keys (Google AI, OpenRouter, Groq, or Custom)
3. Return to **Home**, tap the Orb or type a goal (English or Persian).
