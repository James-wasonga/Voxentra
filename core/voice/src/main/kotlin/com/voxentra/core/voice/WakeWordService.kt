package com.voxentra.core.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.voxentra.core.model.LanguagePreference
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Opt-in wake-word session (spec §7): a microphone foreground service with a persistent
 * notification and Stop action. It must be started while Voxentra is visible (Android FGS rules),
 * keeps listening while Voxentra is on screen and stops itself the configured number of minutes
 * after Voxentra leaves the screen, yields the microphone to the assistant,
 * and pauses entirely during sensitive provider authorization.
 *
 * Detection uses the platform recogniser's partial results matched against
 * [WakePhraseMatcher]. This is battery-intensive and may play recogniser start tones on some
 * devices; it is therefore time-limited and never promised as always-on or lock-screen operation.
 */
@AndroidEntryPoint
class WakeWordService : LifecycleService() {

    @Inject lateinit var engine: SpeechEngine

    private var loop: Job? = null
    private var timer: Job? = null
    private var sensitivity = 1
    private var language = LanguagePreference.AUTO

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSession()
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        sensitivity = intent?.getIntExtra(EXTRA_SENSITIVITY, 1) ?: 1
        language = intent?.getStringExtra(EXTRA_LANGUAGE)?.let { runCatching { LanguagePreference.valueOf(it) }.getOrNull() } ?: LanguagePreference.AUTO
        val minutes = (intent?.getIntExtra(EXTRA_MINUTES, 5) ?: 5).coerceIn(1, 30)

        createChannel()
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(paused = false),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (e: Exception) {
            // e.g. ForegroundServiceStartNotAllowedException when not started from the visible app
            stopSelf()
            return START_NOT_STICKY
        }
        WakeEvents.setRunning(true)
        loop?.cancel()
        loop = lifecycleScope.launch { listenLoop() }
        timer?.cancel()
        timer = lifecycleScope.launch {
            // Listen for as long as Voxentra is on screen, then for [minutes] more after it leaves.
            var lastForeground = System.currentTimeMillis()
            while (true) {
                if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) lastForeground = System.currentTimeMillis()
                if (System.currentTimeMillis() - lastForeground > minutes * 60_000L) { stopSession(); break }
                delay(5_000)
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun listenLoop() {
        while (true) {
            if (!MicrophoneGate.mayCapture) {
                updateNotification(paused = true)
                MicrophoneGate.sensitivePause.first { !it }
                updateNotification(paused = false)
            }
            if (MicrophoneGate.assistantBusy.value) {
                MicrophoneGate.assistantBusy.first { !it }
                delay(400)
                continue
            }
            var matched: WakePhraseMatcher.Match? = null
            var backoff = 250L
            engine.listen(ListenRequest(language, partialResults = true, maxAlternatives = 3))
                .takeWhile { matched == null && MicrophoneGate.mayCapture && !MicrophoneGate.assistantBusy.value }
                .collect { ev ->
                    when (ev) {
                        is SpeechEvent.Partial -> matched = WakePhraseMatcher.match(ev.text, sensitivity)
                        is SpeechEvent.Final -> matched = (listOf(ev.transcript.text) + ev.transcript.alternatives)
                            .firstNotNullOfOrNull { WakePhraseMatcher.match(it, sensitivity) }
                        is SpeechEvent.Error -> backoff = when (ev.kind) {
                            SpeechError.PERMISSION, SpeechError.UNAVAILABLE -> { stopSession(); return@collect }
                            SpeechError.BUSY -> 1_500L
                            SpeechError.NETWORK -> 3_000L
                            else -> 250L
                        }
                        else -> Unit
                    }
                }
            val m = matched
            if (m != null) {
                engine.stop()
                WakeEvents.emit(m)
                if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    // Cannot start an activity from the background; ask the user to tap instead.
                    postHeardNotification()
                }
                delay(1_000)
            } else {
                delay(backoff)
            }
        }
    }

    private fun stopSession() {
        loop?.cancel()
        engine.stop()
        WakeEvents.setRunning(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        WakeEvents.setRunning(false)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- notifications

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.wake_channel), NotificationManager.IMPORTANCE_LOW)
                .apply { description = getString(R.string.wake_channel_desc) },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_HEARD, getString(R.string.wake_heard_title), NotificationManager.IMPORTANCE_HIGH),
        )
    }

    private fun openAppIntent(): PendingIntent? =
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            PendingIntent.getActivity(this, 1, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

    private fun buildNotification(paused: Boolean): Notification {
        val stop = PendingIntent.getService(
            this, 2, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_vx_mic)
            .setContentTitle(getString(R.string.wake_notif_title))
            .setContentText(getString(if (paused) R.string.wake_notif_paused else R.string.wake_notif_text))
            .setOngoing(true)
            .setContentIntent(openAppIntent())
            .addAction(0, getString(R.string.wake_stop), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification(paused: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(paused))
    }

    private fun postHeardNotification() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val n = NotificationCompat.Builder(this, CHANNEL_HEARD)
            .setSmallIcon(R.drawable.ic_vx_mic)
            .setContentTitle(getString(R.string.wake_heard_title))
            .setContentText(getString(R.string.wake_heard_text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAppIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_HEARD_ID, n)
    }

    companion object {
        private const val CHANNEL = "voxentra_wake"
        private const val CHANNEL_HEARD = "voxentra_wake_heard"
        private const val NOTIF_ID = 4101
        private const val NOTIF_HEARD_ID = 4102
        const val ACTION_STOP = "com.voxentra.wake.STOP"
        const val EXTRA_SENSITIVITY = "sensitivity"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_LANGUAGE = "language"

        /** Must be called while an activity of the app is visible. */
        fun start(context: Context, sensitivity: Int, minutes: Int, language: LanguagePreference) {
            val i = Intent(context, WakeWordService::class.java)
                .putExtra(EXTRA_SENSITIVITY, sensitivity).putExtra(EXTRA_MINUTES, minutes).putExtra(EXTRA_LANGUAGE, language.name)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, WakeWordService::class.java).setAction(ACTION_STOP))
        }
    }
}
