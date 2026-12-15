# Release instructions

> Do not publish until device testing (`docs/DEVICE_TESTING.md`) and the Play-policy items below are done.
> Nothing in this repository has been pushed or uploaded.

**Current key (this PC):** a release key was created on 2026-12-15 at `F:\AndroidDev\keys\voxentra-release.keystore`
(alias `voxentra`). Its passwords are only in the git-ignored `keystore.properties` in the project root.
**Back up both files somewhere safe** (password manager plus an offline copy). Every update you send to
friends must be signed with this same key, or Android refuses to install it over the old version.

## 1. Create an upload key (once, kept OFF the repository; already done on this PC, see above)
```powershell
keytool -genkeypair -v -keystore F:\keys\voxentra-upload.jks -alias voxentra -keyalg RSA -keysize 4096 -validity 10000
```
Store the keystore and its passwords in a password manager, and keep a backup. Losing the key means losing the ability to update the app (unless Play App Signing is used).

## 2. Point Gradle at it, without committing anything
Create `keystore.properties` in the project root. The file is already in `.gitignore`:
```properties
storeFile=F:/keys/voxentra-upload.jks
storePassword=********
keyAlias=voxentra
keyPassword=********
```
`app/build.gradle.kts` reads this file only if it exists. Without it, `assembleRelease` produces an **unsigned** APK.

## 3. Build
```powershell
.\gradlew.bat clean testDebugUnitTest test lintDebug
.\gradlew.bat bundleRelease     # app\build\outputs\bundle\release\app-release.aab (for Play)
.\gradlew.bat assembleRelease   # app\build\outputs\apk\release\app-release.apk
```
Release builds use R8 minification and resource shrinking. Smoke-test the release build on a device,
because R8 can strip classes that Hilt or Room need. Add keep rules to `app/proguard-rules.pro` if needed.

Before each release, bump `versionCode` and `versionName` in `app/build.gradle.kts`.

## 4. Google Play policy checklist (must be done by the owner)
- [ ] **Accessibility API declaration** in Play Console. Explain the narrow purpose: detecting the PIN screen in order to pause, plus user-initiated diagnostics. Voxentra is not an accessibility tool (`isAccessibilityTool=false`) and takes no autonomous actions.
- [ ] Prominent in-app disclosure is shown before enabling it (implemented: Settings → Accessibility disclosure).
- [ ] **Data safety form**: audio is processed by the device speech service; contacts are optional and on-device; no data is shared or collected by the developer.
- [ ] Privacy policy URL, based on `docs/PRIVACY.md` and reviewed by counsel.
- [ ] Financial-features declaration, if Play asks for one.
- [ ] Foreground service type `microphone` declaration and video (wake-word session).
- [ ] Target API meets Play's current requirement (36 at the time of writing).
- [ ] Remove or justify `QUERY_ALL_PACKAGES`; Voxentra uses targeted `<queries>` and does not declare it.
- [ ] Safaricom: get written confirmation, or legal advice, before marketing anything as working "with M-PESA". Trademark use needs permission.

## 5. Kiswahili review
Have a native speaker review all `values-sw/strings.xml` files and the `Phrases.kt` replies before release.
