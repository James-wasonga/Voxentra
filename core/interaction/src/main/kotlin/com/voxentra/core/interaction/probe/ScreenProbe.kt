package com.voxentra.core.interaction.probe

/**
 * Minimal read-only view of an accessibility node used for capability probing.
 * Deliberately exposes NO text content: the probe records capability booleans and counts only.
 */
interface ProbeNode {
    val isEditable: Boolean
    val isClickable: Boolean
    val isPassword: Boolean
    val hasViewId: Boolean
    val childCount: Int
    fun child(index: Int): ProbeNode?
}

/** Non-sensitive capability snapshot of one provider screen (spec §3: booleans, not screen dumps). */
data class ScreenCapabilitySnapshot(
    val packageName: String,
    val rootAccessible: Boolean,
    val nodeCountBucket: String,
    val editableFields: Int,
    val clickableNodes: Int,
    val exposesViewIds: Boolean,
    /** True when a password/PIN field was seen. Traversal stops immediately when this happens. */
    val sensitiveScreen: Boolean,
    val observedAtMillis: Long,
)

object ScreenProbe {
    const val MAX_NODES = 400

    fun snapshot(packageName: String, root: ProbeNode?, now: Long): ScreenCapabilitySnapshot {
        if (root == null) {
            return ScreenCapabilitySnapshot(packageName, false, "0", 0, 0, false, false, now)
        }
        var count = 0
        var editable = 0
        var clickable = 0
        var ids = 0
        var sensitive = false
        val stack = ArrayDeque<ProbeNode>()
        stack.addLast(root)
        while (stack.isNotEmpty() && count < MAX_NODES) {
            val n = stack.removeLast()
            count++
            if (n.isPassword) {
                sensitive = true
                break // stop observing as soon as a secret field is present
            }
            if (n.isEditable) editable++
            if (n.isClickable) clickable++
            if (n.hasViewId) ids++
            for (i in n.childCount - 1 downTo 0) n.child(i)?.let(stack::addLast)
        }
        return if (sensitive) {
            // Do not report anything else about a sensitive screen.
            ScreenCapabilitySnapshot(packageName, true, "-", 0, 0, false, true, now)
        } else {
            ScreenCapabilitySnapshot(packageName, true, bucket(count), editable, clickable, ids > 0, false, now)
        }
    }

    fun bucket(n: Int): String = when {
        n == 0 -> "0"
        n < 10 -> "1-9"
        n < 50 -> "10-49"
        n < 200 -> "50-199"
        else -> "200+"
    }
}
