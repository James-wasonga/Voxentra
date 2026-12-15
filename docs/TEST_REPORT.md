# Voxentra test report

Date: 2026-12-15 · Build: `0.8.0` (debug) · Command:
`gradle clean` then `gradle assembleDebug assembleRelease testDebugUnitTest test lintDebug` → **BUILD SUCCESSFUL**

## 1. Evidence levels

| Level | Meaning | Status |
|---|---|---|
| **Simulated (JVM)** | Plain JUnit on the PC; fakes for Android and provider | ✅ 99 tests |
| **Robolectric** | Android framework emulated on the JVM (Compose semantics) | ✅ 3 tests |
| **Emulator** | Android emulator | ❌ not run (no system image installed; disk space) |
| **Physical device** | Owner's phone | ❌ **not run**, because no device has been connected yet |
| **Provider-verified** | Confirmed against real M-PESA behaviour | ❌ none; M-PESA UI automation is blocked by design |

Nothing below says that Voxentra works on a real phone, with real speech recognition, or with M-PESA.

## 2. Automated tests: 102 tests, 0 failures, 0 errors

| Module | Tests | What is covered |
|---|---|---|
| core:model | 3 | Capability default-deny, evidence |
| core:security | 20 | Session state machine, review tokens (replay, staleness, expiry), debounce, duplicates, auth gating, redaction |
| core:language | 30 | Number words (EN/SW), phone parsing, corpus and held-out evaluation, 19 multi-turn planner scenarios |
| core:interaction | 17 | Controller safety: capability gating, consent, sensitive screens, app switching, wrong package, stale drafts, no post-handoff actions; screen probe |
| core:storage | 3 | Masking, deterministic contact-name matching |
| core:voice | 3 | Wake-phrase matching and sensitivity |
| core:ui | 3 | **Robolectric**: mic button label, state description, ≥ 96 dp target, disabled state; mode banner |
| provider:mock | 14 | Simulator rules (user-only submit/authorize), adapter integration, **end-to-end simulated journey** (Kiswahili multi-turn → review → handoff → simulated authorization → UNKNOWN_RESULT; correction invalidates review; a PIN mention never creates a draft) |
| provider:mpesa | 6 | Launch-only capabilities; navigation and preparation always denied; package spoofing (installer, debuggable, pin mismatch); masked guidance |
| feature:review | 1 | The spoken summary never reads a full phone number |
| app | 2 | Every EN string has a SW translation with matching placeholders (all modules); no UI copy asks for a PIN |

Not covered by automated tests: `AssistantCoordinator` (Android-bound; covered indirectly by the journey test),
Compose screens beyond core components, `KeystoreCipher` (needs a real AndroidKeyStore), `AndroidSpeechEngine`, TTS, `WakeWordService`.

## 3. Language accuracy (typed text, JVM)

The corpora are synthetic sentences written by the developer, not transcripts of real users or real recogniser output.

| Set | Rows | Intent | All-slot | Fully correct | Rejection recall |
|---|---|---|---|---|---|
| Development corpus (in-sample, tuned against) | 136 | 100% | 100% | 100% | 14/14 |
| **Held-out, first run before any fix** | 45 | **95.6%** | **93.3%** | **88.9%** | **4/5 (80%)** |
| Held-out after fixing 4 general gaps (now in-sample) | 45 | 100% | 100% | 100% | 5/5 |

**The honest generalisation estimate is the first held-out run: about 89% fully correct on unseen typed phrasing.**
Kiswahili was the weakest category (80%, 12/15). The first-run failures are listed in
`docs/results/holdout-first-run-2026-12-15.md`. Labelled examples total 181 (136 + 45), split EN 86 / SW 65 / mixed 23 / other 7.

Caveats:
- Real speech recognition adds its own errors: number formatting, Swahili accuracy of en-KE/sw-KE models, and code-switching. These are **unmeasured**.
- A native Kiswahili speaker has not reviewed the phrasing or the UI translations.
- A new held-out set should be collected from real users, ideally spoken, before quoting accuracy.

## 4. Static analysis
Android Lint (`lintDebug`, all modules): **0 errors**, 7 warnings (version and deprecation advisories).
Lint found 2 real errors during this phase, and both were fixed:
- The `HIDE_OVERLAY_WINDOWS` permission was missing. Without it, the review screen would have thrown a `SecurityException` on Android 12+.
- A Flow operator was called inside composition.

## 5. Physical device results
Pending. Use the checklist in `docs/DEVICE_TESTING.md` §4–§5 (D1–D17) and record the results here:

| # | Result | Device / Android | Notes |
|---|---|---|---|
| Live STK send money to the PIN prompt | **PASS** (owner-reported, PIN cancelled) | JamboPhone JP1 / Android 13 | v0.9 build; see PROVIDER_CAPABILITIES §6 |
| White screen on "Open M-PESA" | Explained: the M-PESA app hangs on this phone even from the home screen | same | Launch flags now match the launcher |
| Wake phrase | Was off by default (v0.8); now on by default and active while the app is open | same | Recogniser accuracy for "Voxentra" not measured |
| Stuck after a live handoff | Reproduced in code: a new command after handoff was refused | — | Fixed: new requests close the previous handoff; Back / Start over added |
| D1–D17 | not run as a full checklist | — | — |

## 6. Artifacts
- `app/build/outputs/apk/debug/app-debug.apk` (23.5 MB, debug-signed, installable)
- `app/build/outputs/apk/release/app-release-unsigned.apk` (2.4 MB, R8-minified; **unsigned and not smoke-tested**, see `docs/RELEASE.md`)
