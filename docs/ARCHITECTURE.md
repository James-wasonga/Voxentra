# Voxentra architecture

## Principles
1. **Prepare, don't pay.** Voxentra builds and reviews a draft. The provider does everything financial.
2. **Default deny.** A provider capability is unavailable until there is evidence for it (`ProviderCapabilities.allows`).
3. **Typed allowlist of actions.** The planner can emit only `PlannedAction` values. There is no submit or confirm type.
4. **Pure core, thin Android shell.** Parsing, planning and the session state machine are plain Kotlin and are unit-tested on the JVM.

## Module graph

```
app ─┬─ feature:assistant ─┬─ core:language ── core:model
     ├─ feature:review     ├─ core:security ── core:model
     ├─ feature:settings   ├─ core:interaction ─ core:model, core:security
     ├─ feature:diagnostics├─ core:voice ── core:language
     │                     ├─ core:storage ── core:model, core:language
     │                     ├─ provider:mock ── core:interaction
     │                     └─ provider:mpesa ── core:interaction
     └─ core:ui ── core:model
```

## Runtime flow (one turn)

```
Mic tap / wake phrase / typed text
   │  AndroidSpeechEngine (SpeechRecognizer, en-KE / sw-KE, n-best)
   ▼
AlternativeSelector ── picks the best n-best hypothesis with CommandParser
   ▼
CommandParser ── normalise → secret guard → intent → slots (amount, phone, till, paybill, account, name)
   ▼
ConversationPlanner ── merges slots into DialogState and the draft; asks clarifying questions;
   │                    resolves names via the opt-in ContactDirectory; emits Reply + PlannedActions
   ▼
TransactionSession ── versioned draft (TTL 5 min) and state machine
   ▼
AssistantCoordinator ── shows the conversation; speaks the reply (VoiceFeedback/TTS);
                        opens review when the draft is complete
```

## Review and handoff

```
ReviewScreen ──openReview()──► ReviewToken {draftId, version, fingerprint, nonce, expiry 2 min}
   │  optional BiometricPrompt ──► onDeviceAuthenticated(token)
   ▼  user taps "Continue" / "Open M-PESA"
beginHandoff(token) checks: debounce → in-progress → replay → state → token → version → expiry → auth → duplicate
   ▼ Allowed
Simulation: InteractionController.NavigateTo + PrepareFields → simulator (the user taps the rest)
Live:       LaunchProvider (validated package) + spoken guidance → mic paused → user reports outcome
   ▼
Outcome: PROVIDER_AUTHORITATIVE → VERIFIED_RESULT (no such source exists yet)
         anything else         → UNKNOWN_RESULT (labelled simulated or not verified)
```

## Session state machine

`IDLE → LISTENING → PARSING → CLARIFYING | DRAFT → REVIEW → USER_AUTHENTICATED → PREPARING → HANDOFF →
AWAITING_PROVIDER → UNKNOWN_RESULT | VERIFIED_RESULT`

`CANCELLED` and `ERROR` are reachable from every pre-handoff state. Any content change to the draft
bumps its version and invalidates the review. `InteractionController` refuses provider actions once
the state is past `PREPARING`.

## Provider adapters

| Adapter | Launch | Navigate | Prepare fields | Screen signal |
|---|---|---|---|---|
| `MockProviderAdapter` | ✔ (simulation) | ✔ | ✔ | Simulator state + `ForegroundTracker` |
| `MpesaAdapter` (APP / SIM_TOOLKIT) | ✔ if installed and validated | ✘ | ✘ | `ExternalScreenObserver` (coarse, gate-controlled) |

To add a provider, implement `ProviderAdapter`, declare its capabilities with `CapabilityEvidence`,
and register it in `ProviderRegistry`.

## Concurrency
- The coordinator runs on `Dispatchers.Main.immediate`, and turns are serialised with a `Mutex`.
- `TransactionSession` is synchronised. All decisions are atomic, so a double tap cannot start two handoffs.
- Voice input is a cold `callbackFlow`. Cancelling the job stops the recogniser.

## Persistence
- DataStore: `AppSettings`
- Room v1: `history` (masked), `templates` (AES-GCM via Keystore), `capability_records`; schema exported under `core/storage/schemas`
- Nothing else is persisted. Transcripts and drafts live in memory only.
