# Voxentra

A voice-controlled assistant that helps people use **existing mobile-money interfaces** (M-PESA, Kenya)
in English, Kiswahili or a mix of both. Voxentra understands a spoken request, builds a draft, reads it back,
and asks for an explicit review. It then hands off to the provider. **You always enter your PIN and confirm
the payment inside M-PESA yourself.**

Voxentra is **not** a wallet, a payment processor, a Daraja integration or a chatbot. It has no backend.

> **Status (2026-12-15): development prototype.** All automated tests are JVM/Robolectric tests on a PC.
> Nothing has been verified on a physical phone or with a real M-PESA app yet. See `docs/TEST_REPORT.md`.
> Not affiliated with Safaricom.

## What it does today

| Mode | What happens |
|---|---|
| **Simulation** (default) | The full voice journey runs against a built-in simulator. Voxentra navigates and fills the simulated form. You tap Continue, Proceed and Approve. No real money moves. Results are labelled SIMULATED. |
| **Live handoff** | Voxentra opens the M-PESA app or SIM Toolkit if installed, and speaks step-by-step guidance with masked numbers. It does **not** navigate or type inside M-PESA: no official mechanism permits that (see `docs/PROVIDER_CAPABILITIES.md`). You report what M-PESA showed, and the result is shown as *not verified*. |

Features:
- Push-to-talk (plus an optional timed wake-word session) and a text fallback
- Bilingual parser (number words such as "elfu moja mia tano" and "1.5k") with clarification questions
- A review screen with a one-time token and an optional phone-unlock step (explicitly *not* your M-PESA PIN)
- Duplicate detection; the mic pauses during authorization
- TalkBack labels, large touch targets, light and dark themes, EN/SW UI
- Opt-in local history and contact lookup, and erase-all

## Build on Windows

Requirements: **JDK 21** (Temurin), the **Android SDK** with platform `android-37.1` and build-tools
`37.0.0`, and roughly 6 GB of free disk space. Android Studio is optional.

### Option A: Android Studio
1. Open the `Voxentra` folder. Let Studio install any missing SDK components.
2. Choose **Run ▶ app** with a phone or emulator attached.

### Option B: command line (PowerShell)
```powershell
# 1. Point Gradle at your SDK (one time). Use forward slashes or escaped backslashes.
Set-Content -Encoding ascii local.properties "sdk.dir=C\:/Users/<you>/AppData/Local/Android/Sdk"

# 2. Build the debug APK and run the unit tests
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21"   # adjust to your JDK
.\gradlew.bat assembleDebug testDebugUnitTest test

# 3. The APK is written to:
#    app\build\outputs\apk\debug\app-debug.apk
```

> On the original development machine, the toolchain is portable under `F:\AndroidDev`
> (`jdk21`, `sdk`, `gradle-9.9.4`). Running `source /f/AndroidDev/env.sh` from Git Bash, then `gradle ...`,
> is equivalent to the commands above.

### Install on a phone
1. On the phone, enable **Developer options → USB debugging** (details in `docs/DEVICE_TESTING.md`).
2. Connect it by USB and accept the prompt, then run:
```powershell
adb devices -l
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Try the simulator demo
1. Open Voxentra and go through the introduction. Allow the microphone.
2. The amber banner says **SIMULATION MODE**. Tap the mic and say, for example:
   - "Send 500 shillings to 0712 345 678"
   - "Lipa mia mbili kwa till 123456"
   - "Nataka kutuma pesa", then answer the questions
3. Tap **Review details** to check the summary, then tap **Unlock with your phone lock**, then **Continue in simulator**.
4. In the simulator, tap **Continue**, then **Proceed to authorization**, then **Approve**. Return to Voxentra to see the simulated result.

Live mode is under **Settings → Payments**, behind an explicit confirmation.

## Project layout

```
app/                  Navigation shell, Hilt application
core/model            Pure Kotlin domain (money, phone, drafts, capabilities, actions)
core/language         Bilingual parser, number words, conversation planner, test corpus
core/security         Transaction session state machine, review tokens, redaction
core/interaction      Provider adapter contract, interaction controller, accessibility probe
core/voice            SpeechRecognizer/TTS wrappers, wake-word service, mic gate
core/storage          DataStore settings, Room history and templates, Keystore cipher, contacts
core/ui               Theme and accessible components
feature/assistant     Coordinator and voice-first home and conversation screens
feature/review        Review, device unlock and secure window
feature/settings      Settings, onboarding, accessibility disclosure, history
feature/diagnostics   Device feasibility diagnostics
provider/mock         Simulator and its adapter
provider/mpesa        M-PESA app and SIM Toolkit adapter (launch and guidance only)
```

## Documentation
- `docs/ARCHITECTURE.md`: modules, data flow, state machine
- `docs/PROVIDER_CAPABILITIES.md`: what M-PESA integration is and isn't possible, with evidence
- `docs/SECURITY.md`: threat model and controls
- `docs/PRIVACY.md`: data handling
- `docs/DEVICE_TESTING.md`: phone set-up and the manual test checklist
- `docs/TEST_REPORT.md`: automated results and accuracy figures, with caveats
- `docs/RELEASE.md`: release signing and Play considerations
- `BUILD_STATUS.md`: phase log, decisions and blockers
