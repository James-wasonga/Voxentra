package com.voxentra.core.interaction

import com.voxentra.core.interaction.probe.ProbeNode
import com.voxentra.core.interaction.probe.ScreenProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenProbeTest {
    private class N(
        override val isEditable: Boolean = false,
        override val isClickable: Boolean = false,
        override val isPassword: Boolean = false,
        override val hasViewId: Boolean = false,
        val kids: List<N> = emptyList(),
    ) : ProbeNode {
        override val childCount get() = kids.size
        override fun child(index: Int) = kids[index]
    }

    @Test fun `counts editable and clickable nodes`() {
        val root = N(kids = listOf(N(isEditable = true, hasViewId = true), N(isClickable = true), N(isClickable = true)))
        val s = ScreenProbe.snapshot("p", root, 1)
        assertEquals(1, s.editableFields)
        assertEquals(2, s.clickableNodes)
        assertTrue(s.exposesViewIds)
        assertFalse(s.sensitiveScreen)
    }

    @Test fun `password field marks screen sensitive and suppresses all other data`() {
        val root = N(kids = listOf(N(isEditable = true), N(isPassword = true, isEditable = true), N(isClickable = true)))
        val s = ScreenProbe.snapshot("p", root, 1)
        assertTrue(s.sensitiveScreen)
        assertEquals(0, s.editableFields)
        assertEquals(0, s.clickableNodes)
        assertEquals("-", s.nodeCountBucket)
    }

    @Test fun `null root is reported as inaccessible`() {
        val s = ScreenProbe.snapshot("p", null, 1)
        assertFalse(s.rootAccessible)
    }
}
