package com.voxentra.core.interaction.automation

/**
 * A text-free-by-default view of one element of an allowed provider window, as read through the
 * user-enabled accessibility service. Elements are located by their visible label / view id —
 * never by hard-coded screen coordinates. Nothing here is logged or persisted.
 */
data class UiElement(
    /** Index into the snapshot the driver uses to act on the live node. */
    val ref: Int,
    val text: String,
    val viewId: String?,
    val className: String,
    val editable: Boolean,
    val password: Boolean,
    val clickable: Boolean,
    /** True when the element is a row (or inside a row) of a list such as an STK menu. */
    val inList: Boolean,
)

data class UiSnapshot(
    val packageName: String,
    val elements: List<UiElement>,
    val atMillis: Long,
) {
    /** Structural signature used to notice that the screen changed after an action. */
    val signature: String by lazy {
        elements.joinToString("|") { "${it.viewId}:${it.className.substringAfterLast('.')}:${if (it.editable) "E" else it.text}" }
    }
    val hasPasswordField: Boolean get() = elements.any { it.password }
}

sealed interface SnapshotResult {
    data class Ok(val snapshot: UiSnapshot) : SnapshotResult
    /** The accessibility service is not enabled/connected. */
    data object ServiceOff : SnapshotResult
    /** Observation is paused (e.g. a PIN screen appeared). Nothing is read. */
    data object GateClosed : SnapshotResult
    /** The active window belongs to a package Voxentra may not act in. */
    data class OtherPackage(val packageName: String?) : SnapshotResult
}

/** Reads and acts on the active provider window. Implemented with AccessibilityService in the app. */
interface UiDriver {
    val connected: Boolean
    fun snapshot(allowedPackages: Set<String>): SnapshotResult
    /** Clicks the element (or its list row). Refuses password fields. */
    fun click(snapshot: UiSnapshot, element: UiElement): Boolean
    /** Puts [value] into a non-password editable field and returns true only if it reads back exactly. */
    fun setText(snapshot: UiSnapshot, element: UiElement, value: String): Boolean
}
