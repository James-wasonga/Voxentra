# Voxentra — Build Status

> Resume guide: read this file first, then `docs/PROVIDER_CAPABILITIES.md`. Toolchain lives outside
> the repo at `F:\AndroidDev` (see "Environment"). Commit as the owner's git identity only: no AI
> co-author or attribution lines (owner's instruction).

## Current state
- **Phase:** all 8 phases merged into `main`, plus **phase 9 (`feat/09-voice-first-stk`, v0.9.0)**: voice-first
  flow ("yes" opens M-PESA), owner-authorised SIM Toolkit agent, launch fix, wake phrase on by default,
  no-stuck navigation. Live STK send-money to the PIN prompt passed on the owner's phone (2026-12-15).
- **Branch:** `main`
- **Latest commit:** see `git log -1`
- **Exact next action:** see the bottom of this file

## Environment (machine-specific, not committed)
| Tool | Location / version |
|---|---|
| JDK | `F:\AndroidDev\jdk21`: Temurin 21.0.13.1 |
| Android SDK | `F:\AndroidDev\sdk`: platforms 36, 37.0 and 37.1, build-tools 37.0.0, platform-tools (adb 1.0.41 / 37.0.3) |
| Gradle | wrapper 9.9.4. A local copy at `F:\AndroidDev\gradle-9.9.4` is used to avoid a slow re-download |
| Gradle cache | `GRADLE_USER_HOME=F:\AndroidDev\gradle-home` (C: has too little free space) |
| local.properties | `sdk.dir=F\:/AndroidDev/sdk` (gitignored) |

Shell setup (Git Bash): `source /f/AndroidDev/env.sh`. This sets JAVA_HOME, ANDROID_HOME and GRADLE_USER_HOME and adds them to PATH.

PowerShell equivalent:
```powershell
$env:JAVA_HOME="F:\AndroidDev\jdk21"; $env:ANDROID_HOME="F:\AndroidDev\sdk"; $env:GRADLE_USER_HOME="F:\AndroidDev\gradle-home"
.\gradlew.bat assembleDebug
```

## Phases
| # | Branch | Status |
|---|---|---|
| 1 | feat/01-feasibility | ✅ merged |
| 2 | feat/02-foundation | ✅ merged |
| 3 | feat/03-voice-intelligence | ✅ merged |
| 4 | feat/04-interaction-engine | ✅ merged |
| 5 | feat/05-mpesa-adapter | ✅ merged |
| 6 | feat/06-security-accessibility | ✅ merged |
| 7 | feat/07-product-experience | ✅ merged |
| 8 | feat/08-testing-release | ✅ merged |
| 9 | feat/09-voice-first-stk | ✅ merged (owner feedback from the first device test) |

## Completed functionality
- Environment inspection. The toolchain was missing and has been installed on F:.
- Desk research on official Android and Play docs. Findings are in `docs/PROVIDER_CAPABILITIES.md`.
- Gradle multi-module project:
  - `:app`
  - `:core:model` (capability model, default deny)
  - `:core:interaction` (package-scoped accessibility service that probes capability booleans only)
  - `:feature:diagnostics` (device probes, plus speech, TTS, biometric and launch tests)
  - `:provider:mock` (simulator state machine and UI, labelled SIMULATOR, no PIN field)

- Phase 2 foundation:
  - `core:model` domain types: Money in minor units, PhoneNumber in E.164 with masking, intents, slots, drafts, session states and settings.
  - `core:security` `TransactionSession` state machine covering draft versioning, expiry, one-time review tokens, replay, debounce, mutex, duplicate window, optional device-auth binding, and the rule that only an authoritative outcome counts as verified. Also `Redactor`.
  - `core:storage`:
    - DataStore settings
    - Room tables `history` (masked, opt-in, 90-day retention), `templates` (Keystore AES-GCM encrypted) and `capability_records`
    - `LocalDataEraser`
  - `core:ui`: theme, `MicButton`, and `ModeBanner` (amber is reserved for simulation).
  - Hilt in `:app` (`VoxentraApp`, `AppModule`).

- Phase 3 voice intelligence:
  - `core:language`:
    - Deterministic EN/SW/mixed parser, number grammar (mia/elfu/laki/bob/2k), and Kenyan phone normalisation (never guesses digits).
    - Till, paybill and account extraction, secret-mention guard, and `ConversationPlanner` (dialogue: sequential and single-utterance journeys, clarification, contact disambiguation, corrections, cancel). It emits only allowlisted `PlannedAction`s.
    - Bilingual `Phrases`.
  - Corpus: 136 labelled rows (`corpus.psv`), gated at ≥90%, plus a 45-row held-out set (`holdout.psv`). The first-run held-out snapshot is in `docs/results/`.
  - `core:voice`:
    - `AndroidSpeechEngine` (SpeechRecognizer: alternatives, confidence, partials, en-KE/sw-KE, language switching on API 34+).
    - `VoiceFeedback` (TTS that suspends until done, for echo suppression).
    - `WakePhraseMatcher`, `AlternativeSelector` and `MicrophoneGate`.
    - `WakeWordService`: microphone FGS that is opt-in, time-limited, has a Stop action, and pauses during sensitive authorization.

- Phase 4 interaction engine (`core:interaction`):
  - The `ProviderAdapter` contract has no submit operation.
  - Screen context comes from `ProviderScreen`, `ScreenContext` and `ExternalScreenObserver`.
  - `InteractionController` checks state, draft version, capability, consent, foreground package, expected screen and timeout, rechecks after each step, and safe-stops.
  - `DeviceInteraction` launches only through the launcher intent and only while Voxentra is visible. `ForegroundTracker` tracks the visible activity.
  - `AccessibilityActuator` uses view-id selectors only. It refuses unless the capability is granted, the package is allowed and the gate is open, and never writes to password fields.
  - The accessibility service closes observation on PIN screens and observes nothing while the gate is closed.

- Phase 5 adapters:
  - `provider:mock` `MockProviderAdapter`: all capabilities with SIMULATION evidence. It drives the in-process simulator, the authorization screen maps to SENSITIVE, and it never submits.
  - `provider:mpesa` `MpesaAdapter` (APP and SIM_TOOLKIT variants): guided handoff, plus launch when installed. Navigation and preparation are hard-denied. Bilingual masked guidance steps. `AndroidPackageOps`.

- Phase 6 security, accessibility and runtime (see `docs/SECURITY.md`, `docs/PRIVACY.md`):
  - `PackageValidator`: provider-app anti-spoofing (trusted installer, system STK, or owner-pinned signing SHA-256; debuggable apps rejected).
  - `DeviceAuthenticator`: BiometricPrompt bound to the review token, always labelled "not your M-PESA PIN".
  - `SecureWindow`: FLAG_SECURE, hidden overlays and touch filtering on review.
  - `feature:review`: masked review, read-aloud without full numbers, token countdown, duplicate acknowledgement, a single handoff button.
  - `AssistantCoordinator`: voice/text → parser → planner → session → controller → TTS. Mic pause and observation-gate close during authorization. Screen-off discards the draft. A mode switch cancels the draft.
  - `feature:settings`: settings, onboarding (mic and notification permissions), prominent accessibility disclosure with consent and withdrawal, history, erase-all.
  - Opt-in on-device `AndroidContactDirectory` with deterministic name matching. The app shell uses Navigation Compose. `ForegroundTracker` is installed.
  - Deviation: product screens (home, conversation, settings, history) were built in phase 6 because the review/handoff security flow depends on the coordinator. Phase 7 covers polish and the end-to-end simulator flow.

- Phase 7 product verification:
  - End-to-end simulated journey test (Kiswahili multi-turn → review token → handoff → simulator → user authorization → UNKNOWN_RESULT; correction invalidates the token; PIN mention never drafts).
  - EN/SW localization parity and "no copy asks for a PIN" tests.
  - Robolectric Compose TalkBack-semantics tests.
  - `ksp.incremental=false`, a workaround for an intermittent KSP snapshot failure.

- Phase 8 release:
  - README (Windows build, install, demo), ARCHITECTURE, TEST_REPORT, RELEASE and the device product checklist (D1–D17).
  - Optional release signing from an untracked `keystore.properties`.
  - Lint fixes: the `HIDE_OVERLAY_WINDOWS` permission, which would have crashed review on Android 12+, and a Flow created inside composition.

## Pending functionality
- Not built (documented as future work): a saved-payee (templates) UI, since the repository exists but no screen does; an owner signing-cert pin UI; on-device large-font and TalkBack audit.
- Phase 8: README, ARCHITECTURE, TEST_REPORT, release instructions, final APK.

## Architectural decisions
1. Toolchain on F: (C: is low on space). Versions are pinned in `gradle/libs.versions.toml`.
2. Kotlin 2.4.21 rather than 2.5.0, for compatibility with Hilt and KSP metadata. AGP 9 built-in Kotlin is used, so the `kotlin-android` plugin is not applied.
3. Live M-PESA and STK UI automation is **BLOCKED**: there is no provider permission or documentation. Voxentra uses launch plus guided handoff. The simulator demonstrates assisted navigation and field preparation.
4. The accessibility service is `isAccessibilityTool=false`, package-scoped, deterministic and user-initiated only (Play policy). It gets its own prominent disclosure.
5. Wake word runs as an opt-in, visible, time-limited session that matches phrases from the platform recognizer. It is not always-on.
7. `ObservationGate` stays closed throughout the product flow. Only the user-initiated diagnostics probe opens it, so live M-PESA screens are never observed during payments.
8. Live results are never verified: the user reports what M-PESA showed, recorded as `UNKNOWN_RESULT` and labelled 'not verified'.
6. The simulator runs as a separate task (`taskAffinity`). Final submit and authorize exist only as user button handlers and are never exposed to the adapter.

## Commands executed (key)
- Toolchain install: `F:\AndroidDev\fetch.sh`, then `sdkmanager --package_file=pkgs.txt`. The `.bat` launcher splits `;` arguments, so packages are passed through a package file.
- Build: `gradle assembleDebug testDebugUnitTest :core:model:test`
- Build fixes:
  - AGP 9.5.3 defaults to build-tools 36.0.0, so every Android module pins `buildToolsVersion = "37.0.0"`.
  - Compose 1.13.1 requires compileSdk 37.1. The DSL is `compileSdk { version = release(37) { minorApiLevel = 1 } }`, and `platforms;android-37.1` was installed.

## Test results
Phase 1 (2026-12-14, JVM unit tests run by Gradle on the PC. No device or emulator was used.)
- `gradle assembleDebug testDebugUnitTest :core:model:test`: **BUILD SUCCESSFUL**
- 13 tests, 0 failures: core:model 3, core:interaction 3, provider:mock 7
- `app/build/outputs/apk/debug/app-debug.apk` built (21 MB, unminified debug)
- Physical device tests: **NOT RUN**, because no device is connected.

Phase 2 (2026-12-15, JVM unit tests):
- `gradle assembleDebug testDebugUnitTest :core:model:test :core:security:test`: **BUILD SUCCESSFUL**
- 34 tests, 0 failures. New: core:security 20 (state machine and redaction), core:storage 1 (masking).

Phase 3 (2026-12-15, JVM unit tests): **BUILD SUCCESSFUL**, 67 tests, 0 failures.
- Corpus (in-sample, 136 rows): 100% intent, 100% all-slot, 14/14 rejections caught.
- **Held-out, first run before any fixes (45 rows): intent 95.6%, all-slot 93.3%, fully correct 88.9%, rejection recall 80% (4/5).** After fixing 4 generalisable gaps it is 45/45, but that later figure is in-sample.
- Phase 4: core:interaction 16 tests (13 controller safety scenarios), 0 failures.
- Phase 5: provider:mock 11 tests (4 integration through controller → adapter → simulator), provider:mpesa 5 tests, 0 failures.
- Phase 6 (2026-12-15): `gradle assembleDebug testDebugUnitTest test` **BUILD SUCCESSFUL**. **94 tests, 0 failures** (interaction 17, language 30 test methods incl. corpus, model 3, security 20, storage 3, voice 3, review 1, mock 11, mpesa 6). APK 23.6 MB.
- Phase 8 (2026-12-15, clean build): `assembleDebug assembleRelease testDebugUnitTest test lintDebug` **BUILD SUCCESSFUL**. **102 tests, 0 failures** (99 JVM + 3 Robolectric). Lint: 0 errors, 7 warnings. Debug APK 23.5 MB; release APK 2.4 MB (R8, unsigned).
- These are typed-text results. Accuracy on real speech-recogniser output is **not yet measured** and needs the device.

## Physical device testing requirements
Done so far on JamboPhone JP1 / Android 13: package checks, STK menu capture, live STK send money to the
PIN prompt (owner, PIN cancelled). Still to do: Pay Bill / Buy Goods / Airtime end-to-end to the PIN prompt,
wake-phrase hit rate, TalkBack, a second phone. Steps are in `docs/DEVICE_TESTING.md`.

## Known issues and blockers
- **Owner decision (2026-12-15):** assist inside the SIM Toolkit without a Safaricom integration. Safaricom has not
  authorised this and its terms could not be read (403); Play may reject the accessibility use. See PROVIDER_CAPABILITIES §4.2.
- The M-PESA app hangs on the owner's phone (white splash, also from the home screen); app assistance is not built.
- **VERIFIED on device:** M-PESA package `com.safaricom.mpesa.lifestyle` 5.3.1; STK `com.android.stk`.

## Provider capability limitations
See `docs/PROVIDER_CAPABILITIES.md` §4.

## Exact next action
1. **Owner:** on the phone, run Pay Bill, Buy Goods and Airtime by voice up to the STK PIN prompt and press Cancel there.
   Record what the amount/account prompts say (the agent assumes "Enter Amount" / "Enter Account no.").
2. Back up `F:\AndroidDev\keys\voxentra-release.keystore` and `keystore.properties`; share `app-release.apk` (README "Share it with friends").
3. Have a native speaker review the Kiswahili strings and `Phrases.kt`.
4. Before any release, work through the Play checklist in `docs/RELEASE.md`. Pushing to GitHub needs the owner's explicit go-ahead.
