package com.unremarkable.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.unremarkable.android.storage.AccentColorPreset
import kotlin.math.pow

// Light Theme: Tactile Warm Paper & Charcoal Ink (matching container app style.css [data-theme="light"])
val PaperBgPrimary = Color(0xFFF6F5F1)       // var(--bg-primary): Warm Tactile Paper
val PaperBgSecondary = Color(0xFFFFFFFF)     // var(--bg-secondary): Pure Card Surface
val PaperBgTertiary = Color(0xFFECEAE3)      // var(--bg-tertiary): Input / Chip Background
val PaperBorder = Color(0xFFDFDDD4)          // var(--border-color)
val PaperBorderStrong = Color(0xFFCAC7BC)    // var(--border-strong)
val CharcoalTextPrimary = Color(0xFF181816)  // var(--text-primary): Deep Charcoal Ink
val CharcoalTextSecondary = Color(0xFF585750)// var(--text-secondary)
val CharcoalTextMuted = Color(0xFF8C8A81)    // var(--text-muted)

// Dark Theme: Nordic Basalt & E-Ink Chalk (matching container app style.css :root dark)
val BasaltBgPrimary = Color(0xFF121211)      // var(--bg-primary): Deep Basalt
val BasaltBgSecondary = Color(0xFF1A1A18)    // var(--bg-secondary): Surface Card
val BasaltBgTertiary = Color(0xFF242422)     // var(--bg-tertiary): Input / Chip Background
val BasaltBorder = Color(0xFF2B2B28)         // var(--border-color)
val BasaltBorderStrong = Color(0xFF3F3E3A)   // var(--border-strong)
val ChalkTextPrimary = Color(0xFFF5F4EF)     // var(--text-primary): E-Ink Chalk Text
val ChalkTextSecondary = Color(0xFFB5B4AC)   // var(--text-secondary)
val ChalkTextMuted = Color(0xFF949289)       // var(--text-muted)

// Status & Accent Tokens from container app
val StatusSuccess = Color(0xFF34D399)        // var(--success)
val StatusWarning = Color(0xFFFBBF24)        // var(--warning)
val StatusDanger = Color(0xFFF87171)         // var(--danger)
val StatusDangerLight = Color(0xFFDC2626)

// Backwards-compatible aliases for ReaderScreen HUD
val Zinc950 = BasaltBgPrimary
val Zinc900 = BasaltBgSecondary
val Zinc800 = BasaltBgTertiary
val Zinc700 = BasaltBorderStrong
val Zinc400 = ChalkTextSecondary
val Zinc200 = PaperBorder
val Zinc100 = PaperBgTertiary
val Amber500 = StatusWarning

private val DarkColorScheme = darkColorScheme(
    primary = ChalkTextPrimary,
    onPrimary = BasaltBgPrimary,
    primaryContainer = BasaltBgTertiary,
    onPrimaryContainer = ChalkTextPrimary,
    surface = BasaltBgSecondary,
    onSurface = ChalkTextPrimary,
    surfaceVariant = BasaltBgTertiary,
    onSurfaceVariant = ChalkTextSecondary,
    background = BasaltBgPrimary,
    onBackground = ChalkTextPrimary,
    outline = BasaltBorder,
    outlineVariant = BasaltBorderStrong,
    secondary = ChalkTextPrimary,
    onSecondary = BasaltBgPrimary,
    secondaryContainer = BasaltBgTertiary,
    onSecondaryContainer = ChalkTextPrimary,
    tertiary = StatusWarning,
    onTertiary = BasaltBgPrimary,
    error = StatusDanger,
    onError = BasaltBgPrimary,
    errorContainer = Color(0xFF3F1D1D),
    onErrorContainer = Color(0xFFFECACA)
)

private val LightColorScheme = lightColorScheme(
    primary = CharcoalTextPrimary,
    onPrimary = PaperBgSecondary,
    primaryContainer = PaperBgTertiary,
    onPrimaryContainer = CharcoalTextPrimary,
    surface = PaperBgSecondary,
    onSurface = CharcoalTextPrimary,
    surfaceVariant = PaperBgTertiary,
    onSurfaceVariant = CharcoalTextSecondary,
    background = PaperBgPrimary,
    onBackground = CharcoalTextPrimary,
    outline = PaperBorder,
    outlineVariant = PaperBorderStrong,
    secondary = CharcoalTextPrimary,
    onSecondary = PaperBgSecondary,
    secondaryContainer = PaperBgTertiary,
    onSecondaryContainer = CharcoalTextPrimary,
    tertiary = StatusWarning,
    onTertiary = PaperBgPrimary,
    error = StatusDangerLight,
    onError = PaperBgSecondary,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

val UnremarkableTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontSize = 17.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.15).sp
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp
    )
)

data class ResolvedAccent(
    val accent: Color,
    val onAccent: Color,
    val container: Color,
    val onContainer: Color
)

private val HEX6_REGEX = Regex("^[0-9a-fA-F]{6}$")
private val HEX3_REGEX = Regex("^[0-9a-fA-F]{3}$")

fun normalizeAccentHex(raw: String?, fallback: String = "#FF4D94"): String {
    val cleaned = raw?.trim()?.removePrefix("#").orEmpty()
    return when {
        HEX6_REGEX.matches(cleaned) -> "#${cleaned.uppercase()}"
        HEX3_REGEX.matches(cleaned) -> {
            val expanded = buildString(6) {
                for (ch in cleaned) {
                    append(ch)
                    append(ch)
                }
            }
            "#${expanded.uppercase()}"
        }
        else -> fallback.uppercase()
    }
}

fun parseHexColorOrNull(hex: String?): Color? {
    val cleaned = hex?.trim()?.removePrefix("#").orEmpty()
    val full = when {
        HEX6_REGEX.matches(cleaned) -> cleaned
        HEX3_REGEX.matches(cleaned) -> buildString(6) { cleaned.forEach { append(it); append(it) } }
        else -> return null
    }
    val rgb = full.toLongOrNull(16) ?: return null
    return Color(0xFF000000L or rgb)
}

fun computeOnAccentColor(color: Color): Color {
    fun linearize(c: Float): Double =
        if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    val luminance = 0.2126 * linearize(color.red) +
        0.7152 * linearize(color.green) +
        0.0722 * linearize(color.blue)
    return if (luminance > 0.36) Color(0xFF0B0B0C) else Color.White
}

fun resolveAccentColors(
    preset: AccentColorPreset,
    customHex: String,
    darkTheme: Boolean,
    experimentalUi: Boolean = false
): ResolvedAccent {
    val effectivePreset = if (preset == AccentColorPreset.DEFAULT) {
        if (experimentalUi) AccentColorPreset.ROSE else AccentColorPreset.MONO
    } else {
        preset
    }

    val accent: Color
    val onAccent: Color
    when (effectivePreset) {
        AccentColorPreset.ROSE -> {
            accent = if (darkTheme) Color(0xFFFF4D94) else Color(0xFFE0006B)
            onAccent = if (darkTheme) Color(0xFF0B0B0C) else Color.White
        }
        AccentColorPreset.COBALT -> {
            accent = if (darkTheme) Color(0xFF5B9BFF) else Color(0xFF1D5CE6)
            onAccent = if (darkTheme) Color(0xFF0B0B0C) else Color.White
        }
        AccentColorPreset.EMERALD -> {
            accent = if (darkTheme) Color(0xFF34D399) else Color(0xFF058A5E)
            onAccent = if (darkTheme) Color(0xFF0B0B0C) else Color.White
        }
        AccentColorPreset.AMBER -> {
            accent = if (darkTheme) Color(0xFFFBBF24) else Color(0xFFB86B00)
            onAccent = if (darkTheme) Color(0xFF0B0B0C) else Color.White
        }
        AccentColorPreset.VIOLET -> {
            accent = if (darkTheme) Color(0xFFA78BFA) else Color(0xFF6D28D9)
            onAccent = if (darkTheme) Color(0xFF0B0B0C) else Color.White
        }
        AccentColorPreset.CORAL -> {
            accent = if (darkTheme) Color(0xFFFF785A) else Color(0xFFD94126)
            onAccent = if (darkTheme) Color(0xFF0B0B0C) else Color.White
        }
        AccentColorPreset.TEAL -> {
            accent = if (darkTheme) Color(0xFF2DD4BF) else Color(0xFF0F766E)
            onAccent = if (darkTheme) Color(0xFF0B0B0C) else Color.White
        }
        AccentColorPreset.CUSTOM -> {
            val normalized = normalizeAccentHex(customHex, if (darkTheme) "#FF4D94" else "#E0006B")
            accent = parseHexColorOrNull(normalized) ?: if (darkTheme) Color(0xFFFF4D94) else Color(0xFFE0006B)
            onAccent = computeOnAccentColor(accent)
        }
        AccentColorPreset.MONO, AccentColorPreset.DEFAULT -> {
            accent = if (darkTheme) ChalkTextPrimary else CharcoalTextPrimary
            onAccent = if (darkTheme) BasaltBgPrimary else PaperBgSecondary
        }
    }

    val isMonochrome = effectivePreset == AccentColorPreset.MONO || effectivePreset == AccentColorPreset.DEFAULT
    val container = when {
        isMonochrome && darkTheme -> BasaltBgTertiary
        isMonochrome && !darkTheme -> PaperBgTertiary
        darkTheme -> lerp(BasaltBgSecondary, accent, 0.24f)
        else -> lerp(PaperBgSecondary, accent, 0.14f)
    }
    val onContainer = when {
        isMonochrome && darkTheme -> ChalkTextPrimary
        isMonochrome && !darkTheme -> CharcoalTextPrimary
        darkTheme -> lerp(Color.White, accent, 0.28f)
        else -> lerp(CharcoalTextPrimary, accent, 0.55f)
    }

    return ResolvedAccent(
        accent = accent,
        onAccent = onAccent,
        container = container,
        onContainer = onContainer
    )
}

@Composable
fun UnremarkableTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accentPreset: AccentColorPreset = AccentColorPreset.DEFAULT,
    customAccentHex: String = "#FF4D94",
    content: @Composable () -> Unit
) {
    val resolved = resolveAccentColors(
        preset = accentPreset,
        customHex = customAccentHex,
        darkTheme = darkTheme,
        experimentalUi = false
    )
    val baseScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val colorScheme = baseScheme.copy(
        primary = resolved.accent,
        onPrimary = resolved.onAccent,
        primaryContainer = resolved.container,
        onPrimaryContainer = resolved.onContainer,
        secondary = resolved.accent,
        onSecondary = resolved.onAccent,
        secondaryContainer = resolved.container,
        onSecondaryContainer = resolved.onContainer
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = UnremarkableTypography,
        content = content
    )
}
