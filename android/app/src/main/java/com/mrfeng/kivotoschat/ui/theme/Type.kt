package com.mrfeng.kivotoschat.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun appTextStyle(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = height.sp,
    letterSpacing = 0.sp
)

val Typography = Typography(
    displayLarge = appTextStyle(57, 64),
    displayMedium = appTextStyle(45, 52),
    displaySmall = appTextStyle(36, 44),
    headlineLarge = appTextStyle(32, 40),
    headlineMedium = appTextStyle(28, 36),
    headlineSmall = appTextStyle(24, 32),
    titleLarge = appTextStyle(20, 28, FontWeight.Medium),
    titleMedium = appTextStyle(16, 24, FontWeight.Medium),
    titleSmall = appTextStyle(15, 22, FontWeight.Medium),
    bodyLarge = appTextStyle(16, 24),
    bodyMedium = appTextStyle(15, 22),
    bodySmall = appTextStyle(13, 20),
    labelLarge = appTextStyle(14, 20, FontWeight.Medium),
    labelMedium = appTextStyle(12, 16, FontWeight.Medium),
    labelSmall = appTextStyle(12, 16, FontWeight.Medium)
)
