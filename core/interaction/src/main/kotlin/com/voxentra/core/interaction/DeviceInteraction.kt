package com.voxentra.core.interaction

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tracks which of Voxentra's own activities is resumed (used for foreground checks and BAL rules). */
object ForegroundTracker : Application.ActivityLifecycleCallbacks {
    private val _top = MutableStateFlow<String?>(null)
    /** Simple class name of the resumed Voxentra activity, or null when Voxentra is not in the foreground. */
    val topActivity: StateFlow<String?> = _top.asStateFlow()
    val appVisible: Boolean get() = _top.value != null

    fun install(app: Application) = app.registerActivityLifecycleCallbacks(this)

    override fun onActivityResumed(activity: Activity) { _top.value = activity.javaClass.simpleName }
    override fun onActivityPaused(activity: Activity) { if (_top.value == activity.javaClass.simpleName) _top.value = null }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/**
 * Device Interaction Engine — documented OS mechanisms only: PackageManager visibility via
 * <queries> and the provider's own launcher intent. No coordinates, no input injection, no hidden APIs.
 */
class DeviceInteraction(private val context: Context) {

    fun isInstalled(pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrElse { it !is PackageManager.NameNotFoundException && false }

    fun versionName(pkg: String): String? = runCatching { context.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull()

    fun hasLauncher(pkg: String): Boolean = context.packageManager.getLaunchIntentForPackage(pkg) != null

    /**
     * Opens the provider exactly as the home-screen icon does (MAIN/LAUNCHER intent with
     * NEW_TASK | RESET_TASK_IF_NEEDED). [freshTask] additionally clears an existing task so the
     * provider starts at its first screen. Allowed while Voxentra is visible, or while its
     * accessibility service is bound (an Android background-activity-start exemption).
     */
    fun launch(pkg: String, freshTask: Boolean = false): AdapterResult {
        if (!ForegroundTracker.appVisible && VoxentraAccessibilityService.instance == null) return AdapterResult.Failed(FailureReason.LAUNCH_BLOCKED)
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return AdapterResult.Failed(FailureReason.NOT_INSTALLED)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (freshTask) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return runCatching { context.startActivity(intent); AdapterResult.Done }
            .getOrElse { AdapterResult.Failed(FailureReason.LAUNCH_BLOCKED) }
    }
}
