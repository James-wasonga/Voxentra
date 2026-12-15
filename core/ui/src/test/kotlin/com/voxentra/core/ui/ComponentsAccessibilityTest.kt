package com.voxentra.core.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.voxentra.core.model.OperatingMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric (JVM-emulated Android) checks of TalkBack semantics. Not a substitute for device TalkBack testing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComponentsAccessibilityTest {
    @get:Rule val rule = createComposeRule()

    @Test fun `mic button exposes label, state, large target and click`() {
        var clicks = 0
        rule.setContent {
            VoxentraTheme { MicButton(MicVisualState.LISTENING, "Microphone", "Listening", onClick = { clicks++ }) }
        }
        rule.onNodeWithContentDescription("Microphone")
            .assertHasClickAction()
            .assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Listening"))
            .assertWidthIsAtLeast(96.dp).assertHeightIsAtLeast(96.dp)
            .performClick()
        assertEquals(1, clicks)
    }

    @Test fun `paused mic is disabled`() {
        rule.setContent { VoxentraTheme { MicButton(MicVisualState.PAUSED, "Microphone", "Paused", onClick = {}, enabled = false) } }
        rule.onNodeWithContentDescription("Microphone").assertIsNotEnabled()
    }

    @Test fun `mode banner text is announced`() {
        rule.setContent { VoxentraTheme { ModeBanner(OperatingMode.MOCK, "SIMULATION MODE", "LIVE") } }
        rule.onNodeWithText("SIMULATION MODE", substring = true).assertExists()
    }
}
