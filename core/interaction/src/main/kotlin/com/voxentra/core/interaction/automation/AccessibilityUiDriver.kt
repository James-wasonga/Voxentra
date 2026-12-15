package com.voxentra.core.interaction.automation

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.voxentra.core.interaction.ObservationGate
import com.voxentra.core.interaction.VoxentraAccessibilityService

/**
 * [UiDriver] over Voxentra's user-enabled accessibility service.
 *
 * Safety properties enforced here (in addition to the agent's own checks):
 *  - reads only while [ObservationGate] is open and only windows of the allowed packages;
 *  - a snapshot containing a password field closes the gate immediately and is not returned;
 *  - never sets text in, or clicks, a password field;
 *  - elements are located from the live node tree; when a list row does not accept a click action
 *    the fallback is a tap at that row's own on-screen bounds (documented dispatchGesture API),
 *    never a fixed coordinate.
 */
object AccessibilityUiDriver : UiDriver {

    private var nodes: List<AccessibilityNodeInfo> = emptyList()
    private var nodesAt = 0L

    override val connected: Boolean get() = VoxentraAccessibilityService.instance != null

    override fun snapshot(allowedPackages: Set<String>): SnapshotResult {
        val svc = VoxentraAccessibilityService.instance ?: return SnapshotResult.ServiceOff
        if (!ObservationGate.isOpen) return SnapshotResult.GateClosed
        val root = svc.rootInActiveWindow ?: return SnapshotResult.OtherPackage(null)
        val pkg = root.packageName?.toString()
        if (pkg == null || pkg !in allowedPackages || pkg !in VoxentraAccessibilityService.ALLOWED_PACKAGES) {
            return SnapshotResult.OtherPackage(pkg)
        }
        val collected = ArrayList<AccessibilityNodeInfo>()
        val elements = ArrayList<UiElement>()
        fun walk(n: AccessibilityNodeInfo, inList: Boolean, depth: Int) {
            if (depth > 40 || elements.size > 400) return
            val cls = n.className?.toString().orEmpty()
            val listy = inList || cls.endsWith("ListView") || cls.endsWith("RecyclerView")
            val text = n.text?.toString()?.takeIf { !n.isPassword }.orEmpty()
            if (n.isPassword) {
                // A secret field is on screen: stop observing before anything else is read.
                ObservationGate.close()
            }
            if (text.isNotBlank() || n.isEditable || n.isPassword || n.isClickable) {
                elements += UiElement(
                    ref = collected.size, text = text.trim(), viewId = n.viewIdResourceName, className = cls,
                    editable = n.isEditable, password = n.isPassword, clickable = n.isClickable,
                    inList = listy && !cls.endsWith("ListView"),
                )
                collected += n
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, listy, depth + 1) }
        }
        walk(root, false, 0)
        if (!ObservationGate.isOpen) return SnapshotResult.GateClosed
        val now = System.currentTimeMillis()
        nodes = collected
        nodesAt = now
        return SnapshotResult.Ok(UiSnapshot(pkg, elements, now))
    }

    private fun live(s: UiSnapshot, e: UiElement): AccessibilityNodeInfo? =
        if (s.atMillis == nodesAt && ObservationGate.isOpen) nodes.getOrNull(e.ref)?.takeIf { it.refresh() } else null

    override fun click(snapshot: UiSnapshot, element: UiElement): Boolean {
        val n = live(snapshot, element) ?: return false
        if (n.isPassword) return false
        // 1) the element itself or its nearest clickable ancestor
        var cur: AccessibilityNodeInfo? = n
        var hops = 0
        while (cur != null && hops < 4) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            hops++
        }
        // 2) list rows: the row (direct child of the list) handles ACTION_CLICK via the list's item delegate
        val row = rowOf(n)
        if (row != null && row.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        // 3) tap the row's own bounds
        val target = row ?: n
        val r = Rect().also(target::getBoundsInScreen)
        if (r.isEmpty) return false
        val svc = VoxentraAccessibilityService.instance ?: return false
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        return svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null)
    }

    private fun rowOf(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var child: AccessibilityNodeInfo = n
        var p = n.parent
        var hops = 0
        while (p != null && hops < 5) {
            val cls = p.className?.toString().orEmpty()
            if (cls.endsWith("ListView") || cls.endsWith("RecyclerView")) return child
            child = p
            p = p.parent
            hops++
        }
        return null
    }

    override fun setText(snapshot: UiSnapshot, element: UiElement, value: String): Boolean {
        val n = live(snapshot, element) ?: return false
        if (n.isPassword || !n.isEditable) return false
        if (value.length > 20 || !value.all { it.isLetterOrDigit() || it == ' ' || it == '-' }) return false
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        n.refresh()
        return n.text?.toString() == value
    }
}
