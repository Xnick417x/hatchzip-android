package io.github.xnick417x.hatch.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Generated from the icon's amber (#F2B705) with Material's tonal palettes, for devices without dynamic color and for people who turn it off.

internal val LightScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF785A00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDF9E),
    onPrimaryContainer = Color(0xFF261A00),
    secondary = Color(0xFF6B5D3F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF5E0BB),
    onSecondaryContainer = Color(0xFF241A04),
    tertiary = Color(0xFF4A6547),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCCEBC4),
    onTertiaryContainer = Color(0xFF072109),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFFF8F2),
    onBackground = Color(0xFF1F1B13),
    surface = Color(0xFFFFF8F2),
    onSurface = Color(0xFF1F1B13),
    surfaceVariant = Color(0xFFEDE1CF),
    onSurfaceVariant = Color(0xFF4D4639),
    outline = Color(0xFF7F7667),
    outlineVariant = Color(0xFFD0C5B4),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF343027),
    inverseOnSurface = Color(0xFFF8EFE2),
    inversePrimary = Color(0xFFF2BF48),
    surfaceDim = Color(0xFFE2D9CC),
    surfaceBright = Color(0xFFFFF8F2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFCF2E5),
    surfaceContainer = Color(0xFFF6EDDF),
    surfaceContainerHigh = Color(0xFFF1E7D9),
    surfaceContainerHighest = Color(0xFFEBE1D4),
)

internal val DarkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFF2BF48),
    onPrimary = Color(0xFF3F2E00),
    primaryContainer = Color(0xFF5B4300),
    onPrimaryContainer = Color(0xFFFFDF9E),
    secondary = Color(0xFFD8C4A0),
    onSecondary = Color(0xFF3A2F15),
    secondaryContainer = Color(0xFF52452A),
    onSecondaryContainer = Color(0xFFF5E0BB),
    tertiary = Color(0xFFB0CFAA),
    onTertiary = Color(0xFF1D361C),
    tertiaryContainer = Color(0xFF334D31),
    onTertiaryContainer = Color(0xFFCCEBC4),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF17130B),
    onBackground = Color(0xFFEBE1D4),
    surface = Color(0xFF17130B),
    onSurface = Color(0xFFEBE1D4),
    surfaceVariant = Color(0xFF4D4639),
    onSurfaceVariant = Color(0xFFD0C5B4),
    outline = Color(0xFF999080),
    outlineVariant = Color(0xFF4D4639),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFEBE1D4),
    inverseOnSurface = Color(0xFF343027),
    inversePrimary = Color(0xFF785A00),
    surfaceDim = Color(0xFF17130B),
    surfaceBright = Color(0xFF3E382F),
    surfaceContainerLowest = Color(0xFF110E07),
    surfaceContainerLow = Color(0xFF1F1B13),
    surfaceContainer = Color(0xFF231F17),
    surfaceContainerHigh = Color(0xFF2E2921),
    surfaceContainerHighest = Color(0xFF39342B),
)

// Stronger contrast for people who turn on high contrast text or the setting.
internal val LightHighContrastScheme: ColorScheme = LightScheme.copy(
    primary = Color(0xFF3B2A00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF5E4600),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFF332812),
    secondaryContainer = Color(0xFF52452A),
    onSecondaryContainer = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF000000),
    onSurface = Color(0xFF000000),
    onBackground = Color(0xFF000000),
    outline = Color(0xFF2E281D),
    outlineVariant = Color(0xFF4B4437),
    error = Color(0xFF600004),
)

internal val DarkHighContrastScheme: ColorScheme = DarkScheme.copy(
    primary = Color(0xFFFFEED3),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFFF2BF48),
    onPrimaryContainer = Color(0xFF000000),
    secondary = Color(0xFFFFEED3),
    secondaryContainer = Color(0xFFD4C09C),
    onSecondaryContainer = Color(0xFF000000),
    onSurfaceVariant = Color(0xFFFFFFFF),
    onSurface = Color(0xFFFFFFFF),
    onBackground = Color(0xFFFFFFFF),
    outline = Color(0xFFFAEEDC),
    outlineVariant = Color(0xFFCBC1AF),
    error = Color(0xFFFFECE9),
)

// Folder and file type tints, readable on both themes' surfaces.
object FileTints {
    val folderLight = Color(0xFFF2BF48)
    val folderDark = Color(0xFFF2BF48)
    val archiveLight = Color(0xFF7B2CBF)
    val archiveDark = Color(0xFFC084FC)
    val imageLight = Color(0xFF1B6C3A)
    val imageDark = Color(0xFF8DD9A2)
    val videoLight = Color(0xFFB3261E)
    val videoDark = Color(0xFFFFB4AB)
    val pdfLight = Color(0xFFC62828)
    val pdfDark = Color(0xFFEF6C6C)
    val audioLight = Color(0xFF8E3B9C)
    val audioDark = Color(0xFFF2B0FF)
    val documentLight = Color(0xFF1B5FA8)
    val documentDark = Color(0xFFA4C8FF)
    val apkLight = Color(0xFF3A6A00)
    val apkDark = Color(0xFFA8D674)
    val codeLight = Color(0xFF00696E)
    val codeDark = Color(0xFF6FD7DE)
    val unknownIconLight = Color(0xFF2B2930)
    val unknownIconDark = Color(0xFFECEAE6)
}
