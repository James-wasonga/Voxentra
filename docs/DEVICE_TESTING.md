# Physical Device Testing

These steps are for the owner's own Android phone. **Never run a real payment as part of a test.**
Stop before any M-PESA confirmation or PIN screen.

## 1. Prepare the phone (one time)

1. Open **Settings → About phone** and tap **Build number** 7 times until you see "You are now a developer".
   On some phones it is under **Software information**.
2. Open **Settings → System → Developer options** (Samsung: **Settings → Developer options**) and turn on **USB debugging**.
3. Connect the phone to the PC with a USB **data** cable. When the phone asks "Allow USB debugging?", tick **Always allow from this computer** and tap **Allow**.

## 2. Check the connection (PC, PowerShell)

```powershell
F:\AndroidDev\sdk\platform-tools\adb.exe devices -l
```

You should see one line ending in `device`. If it says `unauthorized`, unlock the phone and accept the prompt.

## 3. Install the debug APK

```powershell
cd F:\Voxentra
F:\AndroidDev\sdk\platform-tools\adb.exe install -r app\build\outputs\apk\debug\app-debug.apk
```

## 4. Phase 1 feasibility checks

Run these and send back the output, or let Claude run them while the phone is connected:

```powershell
# Provider package names (names only, no data)
F:\AndroidDev\sdk\platform-tools\adb.exe shell pm list packages | findstr /i "safaricom stk"
# Device facts
F:\AndroidDev\sdk\platform-tools\adb.exe shell getprop ro.product.model
F:\AndroidDev\sdk\platform-tools\adb.exe shell getprop ro.build.version.release
# M-PESA app version (replace the package name with the one found above)
F:\AndroidDev\sdk\platform-tools\adb.exe shell dumpsys package com.safaricom.mpesa.lifestyle | findstr versionName
```

On the phone:

1. Open **Voxentra → Settings (gear) → Diagnostics**. Allow the microphone when asked.
2. **Speech test**: choose `en-KE` and say "Send five hundred shillings to Brian". Then choose `sw-KE` and say "Tuma mia tano kwa Brian". Note what is transcribed.
3. Tap **Speak sample** for `en-KE` and `sw-KE`. Is the Kiswahili voice understandable?
4. Tap **Test device authentication** three times: once succeed, once cancel, once use a wrong finger or wrong attempt.
5. Next to the M-PESA launcher intent, tap **Launch**. Does M-PESA open? Come back to Voxentra.
6. (Optional, with your consent) accessibility probe:
   - Tap **Open accessibility settings** → **Voxentra provider assistant** → turn it on.
     If it is greyed out, go to Settings → Apps → Voxentra → ⋮ → **Allow restricted settings**, then try again.
   - Back in diagnostics, turn on **Probe provider screens**.
   - Open M-PESA and stay on the **home screen only**. Then return to Voxentra.
   - Turn the probe switch off, and turn the accessibility service off again if you wish.
7. Tap **Share report** and send the text, or collect the log:

```powershell
F:\AndroidDev\sdk\platform-tools\adb.exe logcat -d -s VoxentraDiag:I > F:\Voxentra\device-reports\diag.txt
```

The log contains only capability facts, not what you said and not screen text.


## 5. Product checklist (record PASS/FAIL and notes in `docs/TEST_REPORT.md` §5)

Run everything in **Simulation mode** first. For live mode, **stop at the M-PESA PIN screen and press Back**:
never complete a real payment as a test.

| # | Step | Expected |
|---|---|---|
| D1 | First launch | Introduction (4 pages); mic and notification permission prompts; ends on the home screen with an amber SIMULATION banner |
| D2 | Mic: "Send 500 shillings to 0712 345 678" | Transcript bubble; draft card "KES 500 · 07•• ••• 678"; spoken read-back |
| D3 | Kiswahili: "Lipa mia mbili kwa till 123456" | Buy Goods draft, KES 200, Till 123456; reply in Kiswahili |
| D4 | Multi-turn: "Nataka kutuma pesa", then the number, then "elfu moja" | Questions asked one at a time; mic re-opens after each question |
| D5 | Say "my PIN is 1234" | Bubble shows •••; warning reply; no draft |
| D6 | Review → unlock → Continue in simulator | Fingerprint/lock prompt says "not your M-PESA PIN"; simulator opens with fields filled |
| D7 | In simulator: Continue → Proceed → Approve; return | Mic shows "Paused during payment authorization" while on the authorization step; result card says *Simulated… No real money moved* |
| D8 | Repeat the same payment within 10 min | "Possible duplicate" dialog |
| D9 | Review screen: try a screenshot | Blocked (FLAG_SECURE) |
| D10 | Turn the screen off with a draft present, then on | Draft discarded |
| D11 | TalkBack on: navigate home → review | Every control announced; mic state announced; amount is a heading |
| D12 | Settings → Display size and font size at maximum | No clipped buttons on home, review or settings |
| D13 | Dark theme | Readable; amber banner still distinct |
| D14 | Settings → Live mode (confirm) → request → Review → Open M-PESA | M-PESA (or SIM Toolkit) opens; spoken masked steps; Voxentra stops listening. **Press Back at the PIN screen.** Report "I didn't complete it" |
| D15 | Live mode without M-PESA installed (if possible) | Guidance only, no crash |
| D16 | Wake word: enable, wait for the notification, say "Hello Voxentra, send 100 to 0712345678" | Draft created; notification has a Stop action; session ends after the set minutes |
| D17 | Settings → Erase all data | History empty; settings reset; introduction shown at the next app start |
