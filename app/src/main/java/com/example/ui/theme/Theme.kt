package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val QelemDarkColorScheme = darkColorScheme(
    primary = QelemDarkPrimary,
    onPrimary = QelemDarkOnPrimary,
    primaryContainer = QelemDarkPrimaryContainer,
    onPrimaryContainer = QelemDarkOnPrimaryContainer,
    secondary = QelemDarkSecondary,
    onSecondary = QelemDarkOnSecondary,
    secondaryContainer = QelemDarkSecondaryContainer,
    onSecondaryContainer = QelemDarkOnSecondaryContainer,
    tertiary = QelemDarkTertiary,
    onTertiary = QelemDarkOnTertiary,
    tertiaryContainer = QelemDarkTertiaryContainer,
    onTertiaryContainer = QelemDarkOnTertiaryContainer,
    background = QelemDarkBackground,
    onBackground = QelemDarkOnBackground,
    surface = QelemDarkSurface,
    onSurface = QelemDarkOnSurface,
    surfaceVariant = QelemDarkSurfaceVariant,
    onSurfaceVariant = QelemDarkOnSurfaceVariant,
    outline = QelemDarkOutline,
    error = QelemDarkError
)

private val QelemLightColorScheme = lightColorScheme(
    primary = QelemLightPrimary,
    onPrimary = QelemLightOnPrimary,
    primaryContainer = QelemLightPrimaryContainer,
    onPrimaryContainer = QelemLightOnPrimaryContainer,
    secondary = QelemLightSecondary,
    onSecondary = QelemLightOnSecondary,
    secondaryContainer = QelemLightSecondaryContainer,
    onSecondaryContainer = QelemLightOnSecondaryContainer,
    tertiary = QelemLightTertiary,
    onTertiary = QelemLightOnTertiary,
    tertiaryContainer = QelemLightTertiaryContainer,
    onTertiaryContainer = QelemLightOnTertiaryContainer,
    background = QelemLightBackground,
    onBackground = QelemLightOnBackground,
    surface = QelemLightSurface,
    onSurface = QelemLightOnSurface,
    surfaceVariant = QelemLightSurfaceVariant,
    onSurfaceVariant = QelemLightOnSurfaceVariant,
    outline = QelemLightOutline,
    error = QelemLightError
)

val QelemShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun QelemTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) QelemDarkColorScheme else QelemLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = QelemTypography,
        shapes = QelemShapes,
        content = content
    )
}
