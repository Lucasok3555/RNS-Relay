package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class RelayExtendedColors(
    val running: Color,
    val runningContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val bleAccent: Color,
    val bleContainer: Color,
    val tcpAccent: Color,
    val tcpContainer: Color
)

val LocalRelayColors = staticCompositionLocalOf {
    RelayExtendedColors(
        running = SignalEmerald,
        runningContainer = SignalEmeraldContainer,
        warning = SignalAmber,
        warningContainer = SignalAmberContainer,
        bleAccent = ColumbaIndigo,
        bleContainer = ColumbaIndigoContainer,
        tcpAccent = SignalCyan,
        tcpContainer = SignalCyanContainer
    )
}

private val RelayDarkColorScheme = darkColorScheme(
    primary = SignalEmerald,
    onPrimary = VoidObsidian,
    primaryContainer = SignalEmeraldContainer,
    onPrimaryContainer = SignalEmerald,
    secondary = SignalCyan,
    onSecondary = VoidObsidian,
    secondaryContainer = SignalCyanContainer,
    onSecondaryContainer = SignalCyan,
    tertiary = ColumbaIndigo,
    onTertiary = VoidObsidian,
    tertiaryContainer = ColumbaIndigoContainer,
    onTertiaryContainer = ColumbaIndigo,
    background = VoidObsidian,
    onBackground = TextPrimaryDark,
    surface = SlateSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = SteelCard,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = VoidObsidian,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SteelCard,
    surfaceContainerHigh = SteelCardHigh,
    surfaceContainerHighest = OutlineSubtle,
    outline = OutlineSubtle,
    outlineVariant = OutlineDim,
    error = SignalCoral,
    onError = VoidObsidian,
    errorContainer = SignalCoralContainer,
    onErrorContainer = SignalCoral
)

private val RelayLightColorScheme = lightColorScheme(
    primary = DeepEmerald,
    onPrimary = PureSurface,
    primaryContainer = DeepEmeraldContainer,
    onPrimaryContainer = DeepEmerald,
    secondary = DeepCyan,
    onSecondary = PureSurface,
    secondaryContainer = DeepCyanContainer,
    onSecondaryContainer = DeepCyan,
    tertiary = DeepIndigo,
    onTertiary = PureSurface,
    tertiaryContainer = DeepIndigoContainer,
    onTertiaryContainer = DeepIndigo,
    background = CloudBackground,
    onBackground = TextPrimaryLight,
    surface = PureSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = SoftSteelCard,
    onSurfaceVariant = TextSecondaryLight,
    outline = OutlineLight,
    outlineVariant = SoftSteelCard,
    error = Color(0xFFDC2626),
    onError = PureSurface,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF991B1B)
)

private val RelayShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) RelayDarkColorScheme else RelayLightColorScheme
    val extendedColors = if (darkTheme) {
        RelayExtendedColors(
            running = SignalEmerald,
            runningContainer = SignalEmeraldContainer,
            warning = SignalAmber,
            warningContainer = SignalAmberContainer,
            bleAccent = ColumbaIndigo,
            bleContainer = ColumbaIndigoContainer,
            tcpAccent = SignalCyan,
            tcpContainer = SignalCyanContainer
        )
    } else {
        RelayExtendedColors(
            running = DeepEmerald,
            runningContainer = DeepEmeraldContainer,
            warning = Color(0xFFD97706),
            warningContainer = Color(0xFFFEF3C7),
            bleAccent = DeepIndigo,
            bleContainer = DeepIndigoContainer,
            tcpAccent = DeepCyan,
            tcpContainer = DeepCyanContainer
        )
    }

    CompositionLocalProvider(LocalRelayColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RnsTypography,
            shapes = RelayShapes,
            content = content
        )
    }
}
