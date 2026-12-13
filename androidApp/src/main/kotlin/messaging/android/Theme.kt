package messaging.android

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

internal val paperColors =
    lightColorScheme(
        primary = Color(0xFFA2380A),
        onPrimary = Color.White,
        surface = Color(0xFFFBFAF6),
        onSurface = Color(0xFF26221E),
        primaryContainer = Color(0xFF3B2E26),
        onPrimaryContainer = Color(0xFFFFFAF3),
        surfaceVariant = Color(0xFFEFEBE3),
        onSurfaceVariant = Color(0xFF26221E),
        secondaryContainer = Color(0xFFFFDFC8),
        onSecondaryContainer = Color(0xFF512509),
    )
internal val nightColors =
    darkColorScheme(
        primary = Color(0xFFFFA66B),
        onPrimary = Color(0xFF291C11),
        surface = Color(0xFF1E1A17),
        onSurface = Color(0xFFFBFAF6),
        primaryContainer = Color(0xFF5E3D2B),
        onPrimaryContainer = Color(0xFFFFFAF3),
        surfaceVariant = Color(0xFF332E29),
        onSurfaceVariant = Color(0xFFFBFAF6),
        secondaryContainer = Color(0xFF69351B),
        onSecondaryContainer = Color(0xFFFFDFC8),
    )
