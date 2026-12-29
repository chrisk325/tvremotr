package dev.tvremotr.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import dev.tvremotr.app.R

private val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

/** Google Sans Flex; [roundness] (0 to 100) drives its ROND axis. */
private fun googleSansFlex(roundness: Float) = FontFamily(
    weights.map { weight ->
        Font(
            resId = R.font.google_sans_flex,
            weight = weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.Setting("ROND", roundness),
            ),
        )
    },
)

private val Rounded = googleSansFlex(100f)
private val Plain = googleSansFlex(0f)

internal val AppTypography = Typography().run {
    fun TextStyle.rounded(weight: FontWeight) = copy(fontFamily = Rounded, fontWeight = weight)
    fun TextStyle.plain() = copy(fontFamily = Plain)
    copy(
        displayLarge = displayLarge.rounded(FontWeight.SemiBold),
        displayMedium = displayMedium.rounded(FontWeight.SemiBold),
        displaySmall = displaySmall.rounded(FontWeight.SemiBold),
        headlineLarge = headlineLarge.rounded(FontWeight.SemiBold),
        headlineMedium = headlineMedium.rounded(FontWeight.SemiBold),
        headlineSmall = headlineSmall.rounded(FontWeight.SemiBold),
        titleLarge = titleLarge.rounded(FontWeight.SemiBold),
        titleMedium = titleMedium.rounded(FontWeight.SemiBold),
        titleSmall = titleSmall.rounded(FontWeight.SemiBold),
        bodyLarge = bodyLarge.plain(),
        bodyMedium = bodyMedium.plain(),
        bodySmall = bodySmall.plain(),
        labelLarge = labelLarge.rounded(FontWeight.SemiBold),
        labelMedium = labelMedium.rounded(FontWeight.Medium),
        labelSmall = labelSmall.rounded(FontWeight.Medium),
    )
}
