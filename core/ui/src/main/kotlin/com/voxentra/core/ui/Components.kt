package com.voxentra.core.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voxentra.core.model.OperatingMode

enum class MicVisualState { IDLE, LISTENING, PROCESSING, SPEAKING, PAUSED }

/** Large, accessible microphone button (≥ 96dp touch target) with listening pulse. */
@Composable
fun MicButton(
    state: MicVisualState,
    label: String,
    stateLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val scale by pulse.animateFloat(
        initialValue = 1f, targetValue = if (state == MicVisualState.LISTENING) 1.18f else 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "scale",
    )
    Box(modifier.size(168.dp), contentAlignment = Alignment.Center) {
        if (state == MicVisualState.LISTENING) {
            Box(
                Modifier.size(132.dp).scale(scale)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), CircleShape),
            )
        }
        if (state == MicVisualState.PROCESSING) {
            CircularProgressIndicator(Modifier.size(140.dp), strokeWidth = 4.dp)
        }
        FilledIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(112.dp).semantics {
                contentDescription = label
                stateDescription = stateLabel
            },
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (state == MicVisualState.LISTENING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            ),
        ) {
            Icon(
                when (state) {
                    MicVisualState.LISTENING -> Icons.Filled.Stop
                    MicVisualState.SPEAKING -> Icons.Filled.GraphicEq
                    MicVisualState.PAUSED -> Icons.Filled.MicOff
                    else -> Icons.Filled.Mic
                },
                contentDescription = null,
                modifier = Modifier.size(48.dp),
            )
        }
    }
}

/** Always-visible mode indicator. Simulation uses a reserved amber colour that live mode never uses. */
@Composable
fun ModeBanner(mode: OperatingMode, simulationText: String, liveText: String, modifier: Modifier = Modifier) {
    val sim = mode == OperatingMode.MOCK
    val bg = if (sim) VxColors.SimAmber else VxColors.LiveGreen
    val fg = if (sim) VxColors.OnSimAmber else Color.White
    val text = if (sim) simulationText else liveText
    Row(
        modifier.fillMaxWidth().background(bg).padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (sim) Icons.Filled.Science else Icons.Filled.VerifiedUser, contentDescription = null, tint = fg)
        Text(text, color = fg, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
    }
}
