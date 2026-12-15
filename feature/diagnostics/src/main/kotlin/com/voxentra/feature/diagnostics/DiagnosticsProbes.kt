package com.voxentra.feature.diagnostics

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/** One line of the diagnostics report. Values are non-sensitive capability facts only. */
data class DiagItem(val section: String, val name: String, val value: String, val ok: Boolean?)

val PROBE_LOCALES = listOf("en-KE", "sw-KE", "sw", "en-US", "en-GB")

class DiagnosticsProbes(private val context: Context) {

    fun device(): List<DiagItem> = listOf(
        DiagItem("Device", "Manufacturer / model", "${Build.MANUFACTURER} ${Build.MODEL}", null),
        DiagItem("Device", "Android version", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", null),
        DiagItem("Device", "Default locale", Locale.getDefault().toLanguageTag(), null),
    )

    fun permissions(): List<DiagItem> {
        val mic = granted(Manifest.permission.RECORD_AUDIO)
        val items = mutableListOf(DiagItem("Permissions", "Microphone (RECORD_AUDIO)", if (mic) "granted" else "not granted", mic))
        if (Build.VERSION.SDK_INT >= 33) {
            val n = granted(Manifest.permission.POST_NOTIFICATIONS)
            items += DiagItem("Permissions", "Notifications", if (n) "granted" else "not granted", n)
        }
        val contacts = granted(Manifest.permission.READ_CONTACTS)
        items += DiagItem("Permissions", "Contacts (optional)", if (contacts) "granted" else "not granted", null)
        val pm = context.getSystemService(PowerManager::class.java)
        items += DiagItem(
            "Background", "Battery optimisation exempt",
            pm.isIgnoringBatteryOptimizations(context.packageName).toString(), null,
        )
        return items
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    suspend fun speech(): List<DiagItem> {
        val items = mutableListOf<DiagItem>()
        val available = SpeechRecognizer.isRecognitionAvailable(context)
        items += DiagItem("Speech", "Recognition service available", available.toString(), available)
        if (Build.VERSION.SDK_INT >= 31) {
            val od = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            items += DiagItem("Speech", "On-device recognition available", od.toString(), null)
        } else {
            items += DiagItem("Speech", "On-device recognition API", "requires Android 12+", null)
        }
        val details = languageDetails()
        items += DiagItem(
            "Speech", "Language details broadcast",
            details?.let { "${it.size} languages; sw: ${it.filter { l -> l.startsWith("sw") }}; en-KE: ${"en-KE" in it}" }
                ?: "no response (implementation-defined)",
            null,
        )
        if (Build.VERSION.SDK_INT >= 33 && available) {
            for (tag in PROBE_LOCALES) items += DiagItem("Speech", "Support $tag", checkSupport(tag), null)
        } else {
            items += DiagItem("Speech", "checkRecognitionSupport", "requires Android 13+", null)
        }
        return items
    }

    private suspend fun languageDetails(): List<String>? = withContext(Dispatchers.Main) {
        val intent = RecognizerIntent.getVoiceDetailsIntent(context) ?: return@withContext null
        withTimeoutOrNull(3000) {
            suspendCancellableCoroutine { cont ->
                context.sendOrderedBroadcast(
                    intent, null,
                    object : BroadcastReceiver() {
                        override fun onReceive(c: Context?, i: Intent?) {
                            val langs = getResultExtras(true).getStringArrayList(RecognizerIntent.EXTRA_SUPPORTED_LANGUAGES)
                            if (cont.isActive) cont.resume(langs?.toList())
                        }
                    },
                    null, Activity.RESULT_OK, null, null,
                )
            }
        }
    }

    private suspend fun checkSupport(tag: String): String = withContext(Dispatchers.Main) {
        if (Build.VERSION.SDK_INT < 33) return@withContext "n/a"
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            withTimeoutOrNull(4000) {
                suspendCancellableCoroutine { cont ->
                    recognizer.checkRecognitionSupport(
                        intent, ContextCompat.getMainExecutor(context),
                        object : RecognitionSupportCallback {
                            override fun onSupportResult(s: RecognitionSupport) {
                                val lang = Locale.forLanguageTag(tag).language
                                fun List<String>.has() = any { it.equals(tag, true) } ||
                                    (tag.length == 2 && any { Locale.forLanguageTag(it).language == lang })
                                val parts = buildList {
                                    if (s.installedOnDeviceLanguages.has()) add("on-device installed")
                                    if (s.pendingOnDeviceLanguages.has()) add("on-device pending")
                                    if (s.supportedOnDeviceLanguages.has()) add("on-device downloadable")
                                    if (s.onlineLanguages.has()) add("online")
                                }
                                if (cont.isActive) cont.resume(parts.ifEmpty { listOf("not listed") }.joinToString())
                            }

                            override fun onError(error: Int) {
                                if (cont.isActive) cont.resume("check error $error (${speechErrorName(error)})")
                            }
                        },
                    )
                }
            } ?: "timeout"
        } catch (t: Throwable) {
            "unavailable (${t.javaClass.simpleName})"
        } finally {
            recognizer.destroy()
        }
    }

    suspend fun tts(): List<DiagItem> = withContext(Dispatchers.Main) {
        var engine: TextToSpeech? = null
        val status = withTimeoutOrNull(5000) {
            suspendCancellableCoroutine { cont ->
                engine = TextToSpeech(context) { st -> if (cont.isActive) cont.resume(st) }
            }
        }
        val tts = engine
        val items = mutableListOf<DiagItem>()
        if (tts == null || status != TextToSpeech.SUCCESS) {
            items += DiagItem("Text-to-speech", "Engine init", "failed ($status)", false)
            tts?.shutdown()
            return@withContext items
        }
        items += DiagItem("Text-to-speech", "Engines", tts.engines.joinToString { it.name }, true)
        for (tag in listOf("en-KE", "sw-KE", "sw", "en-US")) {
            val r = tts.isLanguageAvailable(Locale.forLanguageTag(tag))
            val label = when (r) {
                TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE, TextToSpeech.LANG_COUNTRY_AVAILABLE -> "available (exact)"
                TextToSpeech.LANG_AVAILABLE -> "language available (other region)"
                TextToSpeech.LANG_MISSING_DATA -> "missing data (download needed)"
                else -> "not supported"
            }
            items += DiagItem("Text-to-speech", "Locale $tag", label, r >= TextToSpeech.LANG_AVAILABLE)
        }
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        val sw = voices.filter { it.locale.language == "sw" }
        items += DiagItem(
            "Text-to-speech", "Kiswahili voices",
            "${sw.size} (${sw.count { !it.isNetworkConnectionRequired }} offline)", sw.isNotEmpty(),
        )
        tts.shutdown()
        items
    }

    fun biometrics(): List<DiagItem> {
        val bm = BiometricManager.from(context)
        fun r(a: Int) = when (bm.canAuthenticate(a)) {
            BiometricManager.BIOMETRIC_SUCCESS -> "available"
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "none enrolled"
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "no hardware"
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "hardware unavailable"
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> "security update required"
            else -> "unsupported/unknown"
        }
        val km = context.getSystemService(KeyguardManager::class.java)
        val items = mutableListOf(
            DiagItem("Biometrics", "Class 3 (strong)", r(Authenticators.BIOMETRIC_STRONG), null),
            DiagItem("Biometrics", "Class 2 (weak)", r(Authenticators.BIOMETRIC_WEAK), null),
            DiagItem("Biometrics", "Device secure (screen lock set)", km.isDeviceSecure.toString(), km.isDeviceSecure),
        )
        if (Build.VERSION.SDK_INT >= 30) {
            items += DiagItem(
                "Biometrics", "Strong biometric or device credential",
                r(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL), null,
            )
        }
        return items
    }

    fun providers(): List<DiagItem> = PROVIDER_CANDIDATES.flatMap { c ->
        val pm = context.packageManager
        val info = runCatching { pm.getPackageInfo(c.packageName, 0) }.getOrNull()
        if (info == null) {
            listOf(DiagItem("Providers", c.label, "not installed / not visible", null))
        } else {
            val launch = pm.getLaunchIntentForPackage(c.packageName) != null
            listOf(
                DiagItem("Providers", c.label, "installed, version ${info.versionName}", true),
                DiagItem("Providers", "${c.label}: launcher intent", if (launch) "available" else "none", launch),
            )
        }
    }

    fun accessibility(connected: Boolean): List<DiagItem> {
        val enabled = isAccessibilityServiceEnabled()
        return listOf(
            DiagItem("Accessibility", "Voxentra service enabled", enabled.toString(), null),
            DiagItem("Accessibility", "Voxentra service connected", connected.toString(), null),
        )
    }

    fun isAccessibilityServiceEnabled(): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(context.packageName, "com.voxentra.core.interaction.VoxentraAccessibilityService")
        return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun launch(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}

fun speechErrorName(code: Int): String = when (code) {
    SpeechRecognizer.ERROR_AUDIO -> "audio"
    SpeechRecognizer.ERROR_CLIENT -> "client"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "insufficient permissions"
    SpeechRecognizer.ERROR_NETWORK -> "network"
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network timeout"
    SpeechRecognizer.ERROR_NO_MATCH -> "no match"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "busy"
    SpeechRecognizer.ERROR_SERVER -> "server"
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "speech timeout"
    12 -> "language not supported"
    13 -> "language unavailable"
    14 -> "cannot check support"
    else -> "code $code"
}
