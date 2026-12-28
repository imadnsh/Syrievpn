package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PulseDarkColorScheme = darkColorScheme(
    primary = PulseCyan,
    onPrimary = VoidObsidian,
    primaryContainer = PulseCyanDim,
    onPrimaryContainer = PulseCyanBright,
    secondary = ElectricSky,
    onSecondary = VoidObsidian,
    secondaryContainer = ElectricSkyDim,
    onSecondaryContainer = ElectricSky,
    tertiary = SignalAmber,
    onTertiary = VoidObsidian,
    tertiaryContainer = SignalAmberDim,
    onTertiaryContainer = SignalAmber,
    error = SignalRed,
    onError = VoidObsidian,
    errorContainer = SignalRedDim,
    onErrorContainer = SignalRed,
    background = VoidObsidian,
    onBackground = IceWhite,
    surface = DeepSlate,
    onSurface = IceWhite,
    surfaceVariant = CardSlate,
    onSurfaceVariant = MistGrey,
    surfaceContainerLowest = VoidObsidian,
    surfaceContainerLow = DeepSlate,
    surfaceContainer = CardSlate,
    surfaceContainerHigh = ElevatedSlate,
    surfaceContainerHighest = BorderSlate,
    outline = BorderSlate,
    outlineVariant = HairlineSlate,
)

val PulseShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun PulseVpnTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = PulseDarkColorScheme,
        typography = PulseTypography,
        shapes = PulseShapes,
        content = content,
    )
}
