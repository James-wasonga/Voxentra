package com.voxentra.core.interaction

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.voxentra.core.interaction.probe.ProbeNode
import com.voxentra.core.interaction.probe.ProviderProbeStore
import com.voxentra.core.interaction.probe.ScreenProbe

/**
 * User-enabled, package-scoped accessibility service.
 *
 * Phase 1 scope: capability probing only (booleans/counts, never text). Later phases add
 * allowlisted, capability-gated actions; it never performs final payment submission.
 */
class VoxentraAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        ProviderProbeStore.setConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in ALLOWED_PACKAGES) return
        if (!ObservationGate.isOpen) return // nothing at all is observed while the gate is closed
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return
        val root = rootInActiveWindow
        val snap = ScreenProbe.snapshot(pkg, root?.let(::NodeAdapter), System.currentTimeMillis())
        ProviderProbeStore.publish(snap)
        ExternalScreenObserver.publish(pkg, snap.sensitiveScreen)
        if (snap.sensitiveScreen) ObservationGate.close() // stop observing during authorization
        listener?.invoke(pkg, snap.sensitiveScreen)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        ProviderProbeStore.setConnected(false)
        return super.onUnbind(intent)
    }

    private class NodeAdapter(private val n: AccessibilityNodeInfo) : ProbeNode {
        override val isEditable get() = n.isEditable
        override val isClickable get() = n.isClickable
        override val isPassword get() = n.isPassword
        override val hasViewId get() = n.viewIdResourceName != null
        override val childCount get() = n.childCount
        override fun child(index: Int): ProbeNode? = n.getChild(index)?.let(::NodeAdapter)
    }

    companion object {
        /** Must stay in sync with res/xml/vx_accessibility_service.xml packageNames. */
        val ALLOWED_PACKAGES = setOf(
            "com.safaricom.mpesa.lifestyle",
            "com.android.stk",
            "com.android.stk2",
            "com.sec.android.app.stk",
            "com.voxentra.app",
        )

        @Volatile
        var instance: VoxentraAccessibilityService? = null
            private set

        /** Notified with (package, sensitive) on each observed screen. */
        @Volatile
        var listener: ((String, Boolean) -> Unit)? = null
    }
}
