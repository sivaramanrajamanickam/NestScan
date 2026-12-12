package app.neatscan.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Brand = Color(0xFF2F5BEA)
val BrandDeep = Color(0xFF1E3FB8)
val Mint = Color(0xFF14B8A6)
val Sun = Color(0xFFFFC53D)
val Coral = Color(0xFFFF6B6B)

private val Light = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE4FF),
    onPrimaryContainer = Color(0xFF0E2A80),
    secondary = Mint,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFF5EF),
    onSecondaryContainer = Color(0xFF00403A),
    tertiary = Color(0xFFF59E0B),
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF151821),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF151821),
    surfaceVariant = Color(0xFFEDEFF5),
    onSurfaceVariant = Color(0xFF5B6070),
    surfaceContainer = Color(0xFFF0F2F8),
    surfaceContainerHigh = Color(0xFFE9ECF4),
    outline = Color(0xFFC6CAD6),
    outlineVariant = Color(0xFFE2E5EE),
    error = Color(0xFFE5484D),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8EA8FF),
    onPrimary = Color(0xFF0B1F66),
    primaryContainer = Color(0xFF2441A8),
    onPrimaryContainer = Color(0xFFDCE4FF),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF003731),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE5E7EE),
    surface = Color(0xFF181B22),
    onSurface = Color(0xFFE5E7EE),
    surfaceVariant = Color(0xFF242833),
    onSurfaceVariant = Color(0xFFB4B9C8),
    surfaceContainer = Color(0xFF1E222B),
    surfaceContainerHigh = Color(0xFF262A35),
    outline = Color(0xFF454B5C),
    outlineVariant = Color(0xFF2E3340),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val base = Typography()
private val AppType = base.copy(
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
fun NeatScanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        shapes = AppShapes,
        typography = AppType,
        content = content,
    )
}

val CaptionStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
