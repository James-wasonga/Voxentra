# Voxentra security model

Voxentra is a voice layer that **prepares** a mobile-money request and **hands it to the provider**.
It is not a wallet. It does not process payments, and it never holds credentials. This document
describes the threat model and the controls that are implemented. The "Where" column points at the code.

> Status: these controls are implemented and unit-tested on the JVM. None has been verified on a
> physical device yet (see `BUILD_STATUS.md`). This is not a certification or a compliance claim.

## 1. Assets

| Asset | Where it lives | Protection |
|---|---|---|
| M-PESA PIN / OTP / passwords | **Never in Voxentra** | Not requested, heard, stored, inferred, pasted or typed (see §3) |
| Draft payment (type, amount, target) | Memory only (`TransactionSession`) | 5-minute TTL; discarded on cancel, mode switch or screen-off |
| Spoken transcript | Memory only (conversation view, last 60 lines) | Never logged or persisted. Utterances that mention secrets are replaced with `•••` |
| History (opt-in) | Room DB | Masked targets only (`07•• ••• 678`, `Till ••456`); 90-day retention; erasable |
| Saved payees | Room DB | AES-256-GCM via Android Keystore (`KeystoreCipher`); key destroyed on erase |
| Settings | DataStore | Contains no personal financial data |

## 2. Threats and controls

| # | Threat | Control | Where |
|---|---|---|---|
| T1 | Voxentra captures the PIN by voice | Mic paused and STT stopped when the provider shows authorization; secret keywords make the utterance discarded and the user is warned | `AssistantCoordinator.enterSensitive`, `MicrophoneGate`, `Redactor`, `CommandParser` SECRET guard |
| T2 | Voxentra captures the PIN via accessibility | The accessibility service is limited to the M-PESA/STK/Voxentra packages. `ObservationGate` is closed by default and in the product flow; the probe stops at a password field and records only booleans and counts | `VoxentraAccessibilityService`, `ScreenProbe`, `ObservationGate` |
| T3 | Payment auto-submitted / auto-confirmed | No submit action exists in `PlannedAction`. The simulator exposes submit/authorize only to user taps. The M-PESA adapter is never granted navigation or field preparation | `Interaction.kt`, `MockProviderEngine.user*`, `MpesaAdapter` |
| T4 | Misrecognised amount or recipient | Explicit review screen; masked read-back; ambiguity → clarification; contact names flagged as "not verified by M-PESA" | `ConversationPlanner`, `ReviewScreen` |
| T5 | Review bypass / replay / stale data | One-time `ReviewToken` bound to draft id, version and fingerprint; 2-minute expiry; consumed on use; any change invalidates it | `TransactionSession.beginHandoff` (17 unit tests) |
| T6 | Double tap / duplicate payment | 1.5 s debounce, in-progress mutex, 10-minute duplicate detection requiring explicit acknowledgement | `TransactionSession`, `ReviewViewModel` |
| T7 | Someone else uses an unlocked phone | Optional (default on) BiometricPrompt `BIOMETRIC_STRONG\|DEVICE_CREDENTIAL` (API 30+) bound to the review token; pre-handoff draft discarded on screen-off | `DeviceAuthenticator`, `AssistantCoordinator.registerScreenOffReceiver` |
| T8 | Device auth mistaken for M-PESA PIN | All copy says "This is not your M-PESA PIN" (prompt subtitle, review note, settings) | strings `rv_unlock_*`, `st_device_auth_note` |
| T9 | Fake "M-PESA" app (spoofing) | Launch only if the installer is a trusted store, a system component (STK), or the signing-cert SHA-256 matches an owner pin. Debuggable packages rejected. Wrong foreground package stops interaction | `PackageValidator`, `AndroidPackageOps`, `InteractionController.checkSafe` |
| T10 | Tapjacking / overlays on the handoff button | `setHideOverlayWindows(true)` (API 31+), `filterTouchesWhenObscured`, `FLAG_SECURE` on review | `SecureWindow` |
| T11 | Screenshots / recents leak review details | `FLAG_SECURE` while the review screen is shown | `SecureWindow` |
| T12 | False "payment successful" | Only `PROVIDER_AUTHORITATIVE` yields `VERIFIED_RESULT`. No such source exists today, so live outcomes are always `UNKNOWN_RESULT`/user-reported. Simulator results are labelled SIMULATED everywhere | `TransactionSession.onOutcome`, `ResultKind` |
| T13 | Background activity / mic abuse | Launches only while the app is visible. Wake word runs only in a user-started, time-limited foreground service with a persistent notification and a Stop action | `ForegroundTracker`, `WakeWordService` |
| T14 | Data leakage via backup | `allowBackup=false`; data-extraction rules exclude everything | `AndroidManifest.xml`, `data_extraction_rules.xml` |
| T15 | Logs leak data | Logs contain no transcripts, numbers or names (diagnostics logs counts and latency only) | audited with `grep Log.` |
| T16 | Mixing simulation with live | Mode switch cancels any draft. Separate adapters; amber banner for simulation; live mode needs explicit confirmation | `AssistantCoordinator.init`, `SettingsScreen` |

## 3. Hard rules (enforced by code structure, not just policy)

1. There is no code path that reads, stores or enters a PIN, OTP or password.
2. There is no `submit`/`confirm` action type. Final confirmation is always a user tap inside the provider.
3. Navigation and field preparation of the real M-PESA **app** are not granted. In the **SIM Toolkit** they
   are granted on the owner's instruction (`PROVIDER_CAPABILITIES.md` §4.2): allowlisted menu labels and
   non-secret fields only, stopping at the PIN, never confirming. Safaricom has not authorised this.
4. Cancel after handoff never claims the provider transaction was cancelled.
5. No root, hidden APIs, hard-coded coordinates, ADB input injection or security bypasses.

## 4. Known limitations / residual risk

- **Speech recognition is performed by the device's recognition service** (often Google). Voxentra cannot
  guarantee on-device processing. Users are told this in Settings.
- Keyword-based secret detection can miss obfuscated phrasing. The main control is still pausing the mic
  during authorization.
- Installer-based trust can be wrong on devices with unusual stores. Owner pinning (TOFU) is available but has no UI yet.
- Screen-off cancellation depends on the `ACTION_SCREEN_OFF` broadcast while the process is alive.
- The STK agent depends on STK labels that Safaricom can change; unknown screens stop it safely, but a
  relabelled menu could in theory lead to a different allowlisted item. Every fill is still followed by
  the provider's own PIN prompt and confirmation, which only the user can complete.
- Saying "yes" by voice now starts the handoff; a misheard amount is caught by the read-back and by
  M-PESA's own confirmation. The optional phone-lock check (Settings) adds a step for people who want it.
- Device testing so far: one phone (JamboPhone JP1, Android 13), send money to the PIN prompt only.

## 5. Reporting

This is a private prototype. Report issues to the repository owner directly. Do not file public issues
that contain real phone numbers or transaction details.
