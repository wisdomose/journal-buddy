package com.wisdomose.journalbuddy.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wisdomose.journalbuddy.R

/**
 * The design system (plan §1), held here and nowhere else while the phone is the only client.
 * Banner tints (errBg, warnBg, warnInk, okBg) are the values the sign-in frames use.
 */
object JbColors {
    val canvas = Color(0xFFE6E6E6)
    val app = Color(0xFFFFFFFF)
    val rail = Color(0xFFF5F5F5)
    val tint = Color(0xFFF4F4F4)
    val tint2 = Color(0xFFEDEDED)
    val border = Color(0xFFE4E4E4)
    val text = Color(0xFF111111)
    val sub = Color(0xFF5F5F5F)
    val dim = Color(0xFF6B6B6B)
    val black = Color(0xFF0E0E0E)
    val onBlack = Color(0xFFFFFFFF)
    val gain = Color(0xFF15803D)
    val loss = Color(0xFFB42318)
    /** The chart's second line ("if rules followed") and a breakeven column. */
    val lineGrey = Color(0xFFA8A8A8)
    val errBg = Color(0xFFFDF0EF)
    val warnBg = Color(0xFFFFF7E6)
    val warnInk = Color(0xFF8A5300)
    val infoBg = Color(0xFFF4F4F4)
    val okBg = Color(0xFFEEF7F1)
    /**
     * Compare's lines, one per item in the order picked: seriesA–C from the design; the design has no fourth,
     * so D is ours, kept apart from the gain green and loss red.
     */
    val series = listOf(Color(0xFF0E0E0E), Color(0xFF2B59C3), Color(0xFFA3A3A3), Color(0xFF8A5CC4))
}

object JbShapes {
    /** Controls: buttons are 12 in the sign-in frames, inputs and code boxes 10, small chips 8. */
    val control = RoundedCornerShape(8.dp)
    val input = RoundedCornerShape(10.dp)
    val button = RoundedCornerShape(12.dp)
    val panel = RoundedCornerShape(12.dp)
}

/** Geist, bundled in the app: every piece of text uses it. */
val Geist = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
    Font(R.font.geist_semibold, FontWeight.SemiBold),
)

/** The text sizes the frames use, all in Geist. */
object JbType {
    private fun style(size: Int, weight: FontWeight = FontWeight.Normal, color: Color = JbColors.text) =
        TextStyle(fontFamily = Geist, fontSize = size.sp, fontWeight = weight, color = color)

    val wordmark = style(17, FontWeight.SemiBold)
    val display = style(30, FontWeight.Medium)
    val title = style(28, FontWeight.Medium)
    val statusTitle = style(24, FontWeight.Medium)
    val codeDigit = style(22, FontWeight.Medium)
    val input = style(15)
    val button = style(15, FontWeight.Medium)
    val body = style(14, color = JbColors.sub)
    val bodyStrong = style(14, FontWeight.Medium)
    val bannerTitle = style(14, FontWeight.Medium)
    val bannerBody = style(13)
    val note = style(13, color = JbColors.sub)
    val label = style(12, FontWeight.Medium, JbColors.sub)
    val small = style(12, color = JbColors.sub)
}

private val materialTypography: Typography = Typography().let { base ->
    fun TextStyle.geist() = copy(fontFamily = Geist)
    Typography(
        displayLarge = base.displayLarge.geist(), displayMedium = base.displayMedium.geist(), displaySmall = base.displaySmall.geist(),
        headlineLarge = base.headlineLarge.geist(), headlineMedium = base.headlineMedium.geist(), headlineSmall = base.headlineSmall.geist(),
        titleLarge = base.titleLarge.geist(), titleMedium = base.titleMedium.geist(), titleSmall = base.titleSmall.geist(),
        bodyLarge = base.bodyLarge.geist(), bodyMedium = base.bodyMedium.geist(), bodySmall = base.bodySmall.geist(),
        labelLarge = base.labelLarge.geist(), labelMedium = base.labelMedium.geist(), labelSmall = base.labelSmall.geist(),
    )
}

@Composable
fun JournalBuddyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = JbColors.black,
            onPrimary = JbColors.onBlack,
            background = JbColors.app,
            onBackground = JbColors.text,
            surface = JbColors.app,
            onSurface = JbColors.text,
            error = JbColors.loss,
            outline = JbColors.border,
        ),
        typography = materialTypography,
    ) {
        CompositionLocalProvider(LocalTextStyle provides JbType.input, content = content)
    }
}
