package com.mrfeng.kivotoschat

import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun AppearanceSettings(close: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { AppPreferences.get(context) }
    TaskPage("外观", close) {
        ToolSection("主题", "选择后立即生效，自动保存到本机。") {
            AppThemeMode.values().forEachIndexed { index, mode ->
                if (index > 0) HorizontalDivider()
                AppRow(
                    title = mode.title,
                    detail = if (mode == AppThemeMode.FOLLOW_SYSTEM) "随系统切换浅色和深色" else "",
                    glyph = UiGlyph.Screen,
                    selected = preferences.themeMode == mode,
                    onClick = { preferences.updateThemeMode(mode) }
                )
            }
        }
    }
}
