# Provider Capabilities and Feasibility Findings

Status: **Phase 1 (feasibility). Desk research done; physical-device verification PENDING.**
Last updated: 2026-12-14

This document records what Voxentra is allowed and able to do with each payment interface, with
evidence for each point. Capabilities are **independent and denied by default**
(`core/model/.../Capabilities.kt`). A capability is granted only when this document holds
evidence for it. Being able to see a screen through accessibility is **not** evidence that
Voxentra may automate it.

Legend for evidence status:
- **VERIFIED-DOC**: confirmed from official documentation that was read (URL and access date given).
- **VERIFIED-DEVICE**: confirmed on a physical device (device, OS and app version given).
- **UNVERIFIED**: believed true but not confirmed. Never used to grant a capability.
- **BLOCKED**: could not be verified because a source was unreachable or needs the owner.

---

## 1. Development environment (inspected 2026-12-14)

| Item | Found on the machine | Action taken |
|---|---|---|
| OS | Windows 11 Pro 10.0.22631 | — |
| JDK | None usable. `C:\Program Files\Common Files\Oracle\Java\javapath` is a stale launcher stub whose target fails. | Installed Eclipse Temurin **21.0.13.1** (portable) at `F:\AndroidDev\jdk21` |
| Android SDK | None | Installed cmdline-tools (build 17093898) at `F:\AndroidDev\sdk`: platform-tools (adb **1.0.41 / 37.0.3**), `platforms;android-37.0`, `platforms;android-37.1`, `platforms;android-36`, `build-tools;37.0.0` |
| Gradle | None | Gradle **9.9.4** (current per services.gradle.org on 2026-12-14) at `F:\AndroidDev\gradle-9.9.4`; wrapper pinned to 9.9.4 |
| adb devices | No device attached | Owner action needed (see `docs/DEVICE_TESTING.md`) |
| Disk | C: 4.5 GB free, F: 29 GB free | All toolchain, SDK and Gradle caches placed on F: (`GRADLE_USER_HOME=F:\AndroidDev\gradle-home`) |
| Git | 2.43.0.windows.1, author identity configured by the owner | — |

Selected stable versions (from Google Maven and Maven Central metadata, 2026-12-14): AGP 9.5.3,
Kotlin 2.4.21 (2.5.0 had just been released; 2.4.x chosen for Hilt/KSP stability), KSP 2.3.15,
Hilt 2.61, Compose BOM 2026.12.00 (material3 1.5.0, ui 1.13.1), Room 2.8.5, DataStore 1.3.0,
Biometric 1.4.0. compileSdk 37.1 (Compose 1.13 requires it), build-tools 37.0.0, targetSdk 36, minSdk 26.

---

## 2. Platform findings (official documentation, accessed 2026-12-14)

### 2.1 Accessibility Service: Google Play policy — VERIFIED-DOC
Source: https://support.google.com/googleplay/android-developer/answer/10964491

- "Any use of the Accessibility API that enables an app to autonomously initiate, plan, and execute actions or decisions is strictly prohibited."
- The policy makes an exception: it "does not prohibit deterministic, rule-based automation, where behavior follows a static, human-defined script".
- Only apps whose core purpose is helping people with disabilities may declare `isAccessibilityTool`. The page lists "assistants" and "automation tools" as not eligible.
- Apps that are not accessibility tools need a **prominent in-app disclosure**. It must be inside the app, require affirmative consent, and be separate from other data disclosures. They also need a Play Console declaration and a video.

**Consequence for Voxentra:**
- `isAccessibilityTool="false"`.
- A separate in-app disclosure and consent screen is required. It is planned for phase 6.
- Every accessibility action must be deterministic and allowlisted, and the user must ask for it explicitly ("open Send Money", "fill amount"). There is no LLM or autonomous agent driving the UI.
- **Play Store eligibility is not claimed.** A Play declaration review would be needed.

### 2.2 Accessibility capabilities — VERIFIED-DOC
Source: https://developer.android.com/reference/android/accessibilityservice/AccessibilityServiceInfo

- `packageNames` limits the service to events from the listed packages. Voxentra lists only the candidate provider packages and itself.
- `canRetrieveWindowContent` is needed to read the node tree, and cannot be changed at runtime.
- If `isAccessibilityTool` is false, the system notifies the user about the privacy implications after some time. This is expected and transparent.

Source: https://developer.android.com/reference/android/view/View#setAccessibilityDataSensitive(int)

- Views that an app marks `accessibilityDataSensitive` are visible only to services with `isAccessibilityTool=true`. Voxentra is not such a service. A provider that protects its PIN or payment views this way is therefore **invisible to Voxentra by design**, and Voxentra does not try to get around that.

### 2.3 Restricted settings for sideloaded apps — VERIFIED-DOC (trigger UNVERIFIED)
Source: https://support.google.com/android/answer/12623953

- On Android 13 and later, some apps cannot have their accessibility service turned on until the user taps Settings → Apps → Voxentra → ⋮ (More) → **Allow restricted settings**.
- The help page does not say what triggers the restriction. It is widely observed for APKs installed outside an app store, which is how the debug APK will be installed, but that is **not confirmed**. It must be checked on the owner's phone.

### 2.4 Speech recognition — VERIFIED-DOC; locale availability is device-specific
Sources: https://developer.android.com/reference/android/speech/SpeechRecognizer and https://developer.android.com/reference/android/speech/RecognizerIntent

- `SpeechRecognizer` needs `RECORD_AUDIO`. Apps targeting API 30 or higher must also declare `<queries><intent><action android:name="android.speech.RecognitionService"/></intent></queries>`.
- `EXTRA_LANGUAGE` takes a BCP-47 tag (`en-KE`, `sw-KE`). Whether a tag is honoured depends on the recognizer installed on the device.
- On API 33 and later, `checkRecognitionSupport()` reports installed, pending, downloadable and online languages. `ACTION_GET_LANGUAGE_DETAILS` is defined by each implementation.
- The documentation says the API "is not intended to be used for continuous recognition". Wake-word listening therefore cannot be an endless `SpeechRecognizer` loop if battery use matters (see 2.5).
- `EXTRA_ENABLE_LANGUAGE_DETECTION` and `EXTRA_ENABLE_LANGUAGE_SWITCH` exist, but "may have no effect" depending on the recognizer. Code-switching support must be measured on the device.
- **Kiswahili (`sw-KE`) and Kenyan English (`en-KE`) recognition are UNVERIFIED** for the owner's phone. The diagnostics screen probes them.

### 2.5 Microphone foreground service and wake word — VERIFIED-DOC
Source: https://developer.android.com/develop/background-work/services/fgs/service-types (and `/restrictions-bg-start`)

- The service needs `foregroundServiceType="microphone"`, the `FOREGROUND_SERVICE_MICROPHONE` permission, and a granted `RECORD_AUDIO`.
- "you cannot create a microphone foreground service while your app is in the background". It must be started while an activity is visible, or through a narrow exemption such as a notification action.

**Consequence:**
- Wake word is an **opt-in listening session**. It starts from the visible app, shows a persistent notification with a Stop action, and has a session time limit.
- There is **no always-on or lock-screen promise**.
- Push-to-talk is the primary mode.
- No free, licence-compatible, on-device "Voxentra" wake-word model has been verified. The wake detector matches "Hello/Hi/Mambo Voxentra" in the platform recognizer's results during the visible session. Its battery cost and accuracy must be measured on the device.

### 2.6 Launching other apps and background starts — VERIFIED-DOC
Sources: https://developer.android.com/training/package-visibility, https://developer.android.com/guide/components/activities/background-starts

- Apps targeting API 30 or higher see only the packages they declare in `<queries>`. Voxentra declares each candidate package explicitly and does not use `QUERY_ALL_PACKAGES`.
- `PackageManager.getLaunchIntentForPackage()` combined with `startActivity()` is the documented way to open another app's launcher activity. This supports **SUPPORTED_LAUNCH** for any provider package that is installed and visible.
- Background activity launches are blocked unless the app has a visible window or meets another listed exemption. The documentation does not say whether a bound AccessibilityService exempts an app.
- **Consequence:** Voxentra launches a provider only while its own UI is visible and after an explicit user command. It never launches from the background.

### 2.7 Biometrics — VERIFIED-DOC
Source: https://developer.android.com/identity/sign-in/biometric-auth

- `BIOMETRIC_STRONG | DEVICE_CREDENTIAL` is supported on API 30 and later. On API 29 and lower, Voxentra uses `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`, or `KeyguardManager.isDeviceSecure()`.
- The prompt is dismissed when the app leaves the foreground.
- **Biometrics unlock a Voxentra session only. They never replace the M-PESA PIN.**

### 2.8 Play target API — VERIFIED-DOC
Source: https://developer.android.com/google/play/requirements/target-sdk

- From 31 Aug 2026 (with an extension to 1 Nov 2026), new apps and updates must target API 36. Voxentra targets 36 and compiles against 37.

---

## 3. Provider findings (Safaricom M-PESA)

| Question | Status | Evidence |
|---|---|---|
| Official M-PESA Android app package name | **UNVERIFIED** | The Play listing for `com.safaricom.mpesa.lifestyle` returned an empty body to automated fetch (2026-12-14). Must be confirmed on the device with `adb shell pm list packages safaricom`. |
| My Safaricom app package | **UNVERIFIED** | `com.safaricom.mysafaricom` returned HTTP 404 on Play. Probably not the right name. |
| SIM Toolkit package | **UNVERIFIED** (AOSP default is `com.android.stk`; OEMs vary) | Device check required |
| Documented consumer-app deep link, intent or SDK for starting payments | **None found** | https://developer.safaricom.co.ke/ (Daraja 3.0) describes business APIs only. No consumer-app intent or deep link is documented anywhere we could read. **Voxentra will not invent one.** |
| Daraja relevance | Out of scope (spec §5) | Daraja connects merchants and businesses to M-PESA. It does not operate a person's own wallet UI. |
| Safaricom M-PESA customer terms on third-party assistance or automation | **BLOCKED** | safaricom.co.ke returned HTTP 403 to automated fetches (`/personal/m-pesa`, `/terms-and-conditions`). The owner must review the current terms manually. |
| Provider permission for assisted navigation or field preparation | **Not granted by Safaricom.** SIM Toolkit assistance is enabled on the **owner's explicit instruction** (2026-12-15, see §4.2) | No written permission or official documentation from Safaricom exists |
| USSD `*334#` | **UNVERIFIED** from official pages (blocked). Voxentra does not dial USSD codes. | — |

---

## 4. Capability matrix (current grants)

| Provider / interface | UNSUPPORTED | GUIDED_HANDOFF | SUPPORTED_LAUNCH | PERMITTED_ASSISTED_NAVIGATION | PERMITTED_FIELD_PREPARATION |
|---|---|---|---|---|---|
| Voxentra Simulator (mock) | – | ✅ SIMULATION | ✅ SIMULATION | ✅ SIMULATION | ✅ SIMULATION |
| M-PESA app (package TBC) | – | ✅ (spoken and on-screen steps need no provider permission) | ⏳ Granted at runtime **only if** the package is installed and has a launcher intent (platform doc §2.6). Device verification pending. | ❌ **Blocked**: no provider permission | ❌ **Blocked**: no provider permission |
| SIM Toolkit (STK) | – | ✅ | ✅ `com.android.stk` (system app, launcher `StkMain`) verified on device | ✅ **OWNER_AUTHORIZATION**, only while the user has accepted the disclosure and enabled the service | ✅ same; non-secret fields only, stops at PIN |

**The M-PESA app** stays launch + guided handoff: its screens could not be inspected (the app hung on
the test phone) and no labels are verified. **The SIM Toolkit** is assisted: see §4.2.

Accessibility probing (capability booleans only, with the owner's consent) may show that
M-PESA screens are visible to accessibility. That is recorded as a technical observation. It
does **not** change the grants above.

---

### 4.1 How the matrix is enforced in code
| Provider | Adapter | Capability source |
|---|---|---|
| Simulator | `provider/mock/.../MockProviderAdapter.kt` | Static: all levels with `EvidenceSource.SIMULATION` |
| M-PESA app | `provider/mpesa/.../MpesaAdapter.kt` (`MpesaInterface.APP`) | Runtime: GUIDED_HANDOFF always. SUPPORTED_LAUNCH only if the package is installed and `getLaunchIntentForPackage` is non-null. Navigation and preparation are **never** granted. `navigate()` and `prepare()` return `NotPermitted` with guidance. |
| SIM Toolkit | same (`MpesaInterface.SIM_TOOLKIT`) + `StkAgent.kt` | Launch as above. Navigation and field preparation are granted only when `canAssist()`: STK installed and trusted, accessibility service connected, disclosure accepted. |

### 4.2 SIM Toolkit assistance (owner-authorised, 2026-12-15)

The owner asked for Voxentra to work "on top of" M-PESA as an agent, without a provider
integration. Safaricom has not granted or documented this. It is enabled for the SIM Toolkit
only, on the owner's own instruction, with these limits (all enforced in code and unit-tested
in `StkAgentTest`):

- It starts only after the user says "yes" (or taps **Send with M-PESA**) to a complete, read-back draft.
- Menu rows are clicked only if their label is on an allowlist (`StkLabels`): the SIM chooser entry
  starting with "Safaricom", "M-PESA", "Send Money", "Enter phone no.", "Buy Airtime", "My Phone" /
  "Other Phone", "Lipa na M-PESA", "Pay Bill", "Buy Goods and Services", "Enter business no.".
- Only phone, till, business, account and amount prompts are filled, each once, with draft values,
  and only after the value reads back exactly. OK is pressed only on a prompt Voxentra just filled.
- A password field, a prompt or text mentioning PIN, any dialog, any unknown prompt, a re-prompt, two
  Safaricom SIMs, another app in front, a changed draft or a 12 s timeout stops the agent. The user
  continues by hand with spoken steps.
- It never types into a PIN prompt and never presses the final confirmation. Reading stops (the
  observation gate closes) the moment a password field appears.
- Elements are found by label / view id from the live accessibility tree. If a list row does not accept
  a click action, the fallback taps that row's own reported bounds (`dispatchGesture`). There are no
  fixed coordinates, no root and no ADB input.

Risk the owner accepts: Safaricom's customer terms could not be read (HTTP 403), and Google Play
restricts non-accessibility-tool use of AccessibilityService (§2.1). A Play release needs the
prominent disclosure (implemented) and may still be rejected. Safaricom can change STK labels at any
time, in which case the agent stops safely and falls back to guidance.

`InteractionController` checks `ProviderCapabilities.allows()` before every step. `AccessibilityActuator` checks it again before any accessibility action. Unit tests prove that a launch-only adapter never reaches `navigate` or `prepare` (`InteractionControllerTest`, `MpesaAdapterTest`).

## 5. Physical-device verification checklist (pending owner)

Record each answer here with: device model, Android version, M-PESA app version and date.

1. `adb shell pm list packages | findstr /i "safaricom stk"`: actual package names.
2. Diagnostics → Providers: installed? launcher intent?
3. Diagnostics → Speech: `en-KE`, `sw-KE` and `sw` support status; push-to-talk accuracy on 5 English and 5 Kiswahili phrases.
4. Diagnostics → Text-to-speech: Kiswahili voice available?
5. Diagnostics → Biometric test: success, cancel and failure codes.
6. Accessibility: is "Allow restricted settings" needed? Can the service be enabled?
7. With consent, accessibility probe of the M-PESA **home screen only**: rootAccessible, exposesViewIds, sensitiveScreen. Do **not** open Send Money confirmation or PIN screens.
8. Launch test: does the M-PESA app open from Voxentra?

## 6. Device verification results

**JamboPhone JP1, Android 13 (API 33), dual SIM (Airtel slot 1, Safaricom slot 2), 2026-12-15**

| Item | Result |
|---|---|
| M-PESA app package | `com.safaricom.mpesa.lifestyle` 5.3.1, installer `com.android.vending`, launcher `com.huawei.digitalpayment.consumer.basic.ui.activity.SplashActivity`. **VERIFIED** |
| M-PESA app behaviour | Stayed on a white splash screen, also when opened from the home screen (owner: "Mpesa app is hanging in my phone"). Not caused by Voxentra. Voxentra now opens it with the same intent flags as the launcher. |
| SIM Toolkit package | `com.android.stk` (system), launcher `.StkMain` → `StkLauncherActivity` (SIM chooser: "Airtel 1", "Safaricom 2"). **VERIFIED** |
| STK menus (read with uiautomator, owner tapping) | M-PESA: Send Money, Withdraw Cash, Buy Airtime, Loans and Savings, Lipa na M-PESA, My Account. Send Money → Search SIM Contacts / Enter phone no. Lipa na M-PESA → Pay Bill, Buy Goods and Services, Pochi La Biashara. Pay Bill → Search SIM Contacts / Enter business no. Buy Airtime → My Phone / Other Phone. Input screens: `prompt` text, `in_text` EditText, `button_ok`, `button_cancel`. |
| STK list rows | Not reported as clickable to accessibility; handled by the row-click / row-bounds fallback. |
| **End-to-end live test (owner)** | Voice → read-back → "yes" → STK opened, SIM chosen, Send Money, number and amount filled, **stopped at the PIN prompt**. The owner pressed Cancel; no money moved. Result: **PASS** (owner-reported). |
| Not yet verified | Amount and PIN prompt wording (assumed "Enter Amount" / "Enter PIN"); Pay Bill, Buy Goods and Airtime end-to-end; Kiswahili STK labels; other phones and SIMs. |
