package com.voxentra.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.voxentra.core.model.ThemeMode

object VxColors {
    val Indigo = Color(0xFF3047D8)
    val IndigoLight = Color(0xFFB9C3FF)
    val Teal = Color(0xFF00897B)
    val TealLight = Color(0xFF5EE0C8)
    /** Reserved exclusively for SIMULATION indicators so mock mode is unmistakable. */
    val SimAmber = Color(0xFFFFB300)
    val OnSimAmber = Color(0xFF1F1300)
    val LiveGreen = Color(0xFF1B7F3B)
}

private val Light = lightColorScheme(
    primary = VxColors.Indigo, onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE1FF), onPrimaryContainer = Color(0xFF001257),
    secondary = VxColors.Teal, onSecondary = Color.White,
    secondaryContainer = Color(0xFFB2F1E6), onSecondaryContainer = Color(0xFF00201C),
    background = Color(0xFFFBF8FF), surface = Color(0xFFFBF8FF),
    surfaceContainer = Color(0xFFEFEDF6), surfaceContainerHigh = Color(0xFFE9E7F0),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = VxColors.IndigoLight, onPrimary = Color(0xFF00208C),
    primaryContainer = Color(0xFF1530BF), onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = VxColors.TealLight, onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF005048), onSecondaryContainer = Color(0xFFB2F1E6),
    background = Color(0xFF121318), surface = Color(0xFF121318),
    surfaceContainer = Color(0xFF1E1F25), surfaceContainerHigh = Color(0xFF292A2F),
    error = Color(0xFFF2B8B5),
)

private val VxTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.SemiBold),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 26.sp),
    )
}

@Composable
fun VoxentraTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = VxTypography, content = content)
}
