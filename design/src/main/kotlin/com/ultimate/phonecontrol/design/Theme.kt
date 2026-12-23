package com.ultimate.phonecontrol.design

import com.ultimate.phonecontrol.core.R.string as S
import com.ultimate.phonecontrol.core.tr
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

enum class Accent(@param:androidx.annotation.StringRes val titleId: Int, val main: Color, val second: Color, val third: Color) {
    EMERALD(S.emerald, Color(0xFF00FF88), Color(0xFF29B6FF), Color(0xFFA66BFF)),
    ICE(S.ice_blue, Color(0xFF4FE3FF), Color(0xFF5B8CFF), Color(0xFF00FFB2)),
    VIOLET(S.violet, Color(0xFFC08BFF), Color(0xFFFF6BD6), Color(0xFF5CC8FF)),
    AMBER(S.amber, Color(0xFFFFB938), Color(0xFFFF6B4A), Color(0xFFFFE27A)),
    CRIMSON(S.crimson, Color(0xFFFF6277), Color(0xFFFF9A4A), Color(0xFFB57BFF)),;
    val title get() = tr(titleId)
}

object Neon {
    val text = Color(0xFFF1F7F4)
    val dim = Color(0xFFA3B3AC)
    val warn = Color(0xFFFFC04D)
    val bad = Color(0xFFFF6B7D)
    val card = Color(0xD90B110F)
    val line = Color(0xFF1D2A25)
}

val LocalAccent = staticCompositionLocalOf { Accent.EMERALD }
val LocalNav = staticCompositionLocalOf<(String) -> Unit> { {} }
val LocalBack = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
fun UpcTheme(accent: Accent, content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = accent.main, onPrimary = Color(0xFF00140A), secondary = accent.second, tertiary = accent.third,
        background = Color.Black, onBackground = Neon.text, surface = Color.Black, onSurface = Neon.text,
        surfaceVariant = Color(0xFF121A17), onSurfaceVariant = Neon.dim, outline = Color(0xFF3A4A43), outlineVariant = Neon.line, error = Neon.bad,
        surfaceContainer = Color(0xFF080D0B), surfaceContainerHigh = Color(0xFF0E1512), surfaceContainerHighest = Color(0xFF151E1A), surfaceContainerLow = Color(0xFF060A08),
        primaryContainer = accent.main.copy(alpha = .18f), onPrimaryContainer = accent.main,
        secondaryContainer = accent.main.copy(alpha = .16f), onSecondaryContainer = accent.main,
    )
    val type = Typography(
        headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
        titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
        labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    )
    CompositionLocalProvider(LocalAccent provides accent) { MaterialTheme(scheme, typography = type, content = content) }
}
