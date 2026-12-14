package com.voxentra.core.interaction

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.voxentra.core.model.CapabilityLevel
import com.voxentra.core.model.ProviderCapabilities

/** A provider control identified by its documented/verified view id — never by coordinates. */
data class NodeSelector(val viewId: String)

/**
 * Allowlisted accessibility actions (click a named control, set text in a named non-secret field).
 * Every call requires the caller's [ProviderCapabilities] and refuses unless the matching level is
 * granted, the target package is allowed, observation is open and the field is not a password.
 * Currently NO live provider is granted these levels (docs/PROVIDER_CAPABILITIES.md §4).
 */
object AccessibilityActuator {

    enum class Result { OK, NOT_PERMITTED, SERVICE_OFF, WRONG_PACKAGE, NOT_FOUND, SENSITIVE, ACTION_FAILED }

    fun click(caps: ProviderCapabilities, pkg: String, sel: NodeSelector): Result {
        if (!caps.allows(CapabilityLevel.PERMITTED_ASSISTED_NAVIGATION)) return Result.NOT_PERMITTED
        val node = find(pkg, sel) { return it }
        return if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) Result.OK else Result.ACTION_FAILED
    }

    fun setText(caps: ProviderCapabilities, pkg: String, sel: NodeSelector, value: String): Result {
        if (!caps.allows(CapabilityLevel.PERMITTED_FIELD_PREPARATION)) return Result.NOT_PERMITTED
        if (value.length > 20 || !value.all { it.isLetterOrDigit() }) return Result.ACTION_FAILED
        val node = find(pkg, sel) { return it }
        if (node.isPassword) return Result.SENSITIVE
        if (!node.isEditable) return Result.ACTION_FAILED
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) Result.OK else Result.ACTION_FAILED
    }

    private inline fun find(pkg: String, sel: NodeSelector, fail: (Result) -> Nothing): AccessibilityNodeInfo {
        val svc = VoxentraAccessibilityService.instance ?: fail(Result.SERVICE_OFF)
        if (!ObservationGate.isOpen) fail(Result.NOT_PERMITTED)
        if (pkg !in VoxentraAccessibilityService.ALLOWED_PACKAGES) fail(Result.WRONG_PACKAGE)
        val root = svc.rootInActiveWindow ?: fail(Result.NOT_FOUND)
        if (root.packageName?.toString() != pkg) fail(Result.WRONG_PACKAGE)
        val nodes = root.findAccessibilityNodeInfosByViewId("$pkg:id/${sel.viewId}")
        if (nodes.size != 1) fail(Result.NOT_FOUND) // ambiguous or missing: never guess
        return nodes[0]
    }
}
