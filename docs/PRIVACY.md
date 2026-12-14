# Voxentra privacy notes

Voxentra has **no backend**. It sends nothing to any Voxentra server, and it includes no analytics, ads or crash-reporting SDKs.

> This document describes how the app behaves technically. It is not legal advice and does not claim
> compliance with the Kenya Data Protection Act, 2019, or any other law. A deployer must do their own
> assessment (for example, a data protection impact assessment) before public release.

## What is processed, where, and for how long

| Data | Purpose | Location | Retention | User control |
|---|---|---|---|---|
| Microphone audio | Understand the spoken request | Sent by Android to the device's speech-recognition service. Voxentra receives only text | Not stored by Voxentra | Push-to-talk; wake word is off by default and time-limited |
| Transcript text | Build the draft and show the conversation | App memory | Until cleared, app closed or data erased | "Clear conversation", erase all |
| Draft payment | Review and handoff | App memory | ≤ 5 minutes; cleared on cancel or screen-off | Cancel |
| Contacts | Resolve a spoken name to a number | Queried on device only when a name is spoken | Not stored | Off by default; requires opt-in and the READ_CONTACTS permission |
| History | Let the user see past requests | Local Room DB, masked | 90 days | Off by default; clear or erase |
| Saved payees | Faster repeat requests | Local Room DB, Keystore-encrypted | Until deleted | Delete or erase |
| Accessibility signals | Detect PIN screens; diagnostics | Memory: booleans and counts only | Not stored | Optional; requires a prominent disclosure and consent; can be withdrawn |

## Principles applied

- **Data minimisation:** masked numbers in UI, speech and history; no screen text is collected.
- **Purpose limitation:** contacts and accessibility are used only for the purposes stated above.
- **Consent and choice:** every optional data use is off by default and can be reversed.
- **Security:** see `SECURITY.md`.
- **Erasure:** Settings › Erase all Voxentra data deletes the DB, settings and the Keystore key.

## Third parties

- The **speech recognition service** and the **text-to-speech engine** are provided by the device (for example, Google)
  and are governed by their own privacy terms. Voxentra does not choose or control them.
- **M-PESA / Safaricom:** Voxentra only opens the app. Anything the user does there is between the user and the provider.

## Kenyan context (non-exhaustive considerations for a deployer)

- Personal data here includes phone numbers, names from contacts and transaction intent. Financial behaviour
  can be sensitive.
- If Voxentra is distributed publicly, the deployer may need to register as a data controller with the ODPC,
  publish a privacy policy, and handle data-subject requests. Local-only processing reduces scope but does not remove it.
- Kiswahili copy should be reviewed by a native speaker before release.
