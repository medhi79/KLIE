package com.karbi.llbot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import com.karbi.llbot.model.AppTheme
import com.karbi.llbot.ui.ChatScreen
import com.karbi.llbot.ui.ChatViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: ChatViewModel = viewModel()
            val state by vm.uiState.collectAsState()
            MaterialTheme(colorScheme = themeColors(state.appTheme, state.isDarkMode)) {
                ChatScreen(viewModel = vm)
            }
        }
    }
}

private fun buildChatScheme(
    dark: Boolean,
    primaryLight: Long,
    userBubbleLight: Long,
    userTextLight: Long,
    botBubbleLight: Long,
    chatBgLight: Long,
    primaryDark: Long,
    userBubbleDark: Long,
    userTextDark: Long,
    botBubbleDark: Long,
    chatBgDark: Long
): ColorScheme = if (dark) {
    darkColorScheme(
        primary = Color(primaryDark),
        onPrimary = Color(0xFF101214),
        primaryContainer = Color(userBubbleDark),
        onPrimaryContainer = Color(userTextDark),
        background = Color(chatBgDark),
        onBackground = Color(0xFFE6E1E5),
        surface = Color(0xFF1A1C1E),
        onSurface = Color(0xFFE6E1E5),
        surfaceContainer = Color(0xFF1A1C1E),
        surfaceVariant = Color(botBubbleDark),
        onSurfaceVariant = Color(0xFFC8C5CA),
        outlineVariant = Color(0xFF2E3136)
    )
} else {
    lightColorScheme(
        primary = Color(primaryLight),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(userBubbleLight),
        onPrimaryContainer = Color(userTextLight),
        background = Color(chatBgLight),
        onBackground = Color(0xFF1A1C1E),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF1A1C1E),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceVariant = Color(botBubbleLight),
        onSurfaceVariant = Color(0xFF3E4248),
        outlineVariant = Color(0xFFE4E6EA)
    )
}

private fun themeColors(theme: AppTheme, dark: Boolean): ColorScheme = when (theme) {
    AppTheme.KARBI_HILLS -> buildChatScheme(
        dark,
        primaryLight = 0xFF1B5E20, userBubbleLight = 0xFFC8E6C9, userTextLight = 0xFF0A2E0D,
        botBubbleLight = 0xFFF8FCF8, chatBgLight = 0xFFEAF4EB,
        primaryDark = 0xFF81C784, userBubbleDark = 0xFF1B5E20, userTextDark = 0xFFE8F5E9,
        botBubbleDark = 0xFF1D2820, chatBgDark = 0xFF111813
    )
    AppTheme.INDIGO -> buildChatScheme(
        dark,
        primaryLight = 0xFF283593, userBubbleLight = 0xFFDDE1FA, userTextLight = 0xFF11174A,
        botBubbleLight = 0xFFF7F8FE, chatBgLight = 0xFFECEFFA,
        primaryDark = 0xFF9FA8DA, userBubbleDark = 0xFF283593, userTextDark = 0xFFE8EAF6,
        botBubbleDark = 0xFF1E2130, chatBgDark = 0xFF11131C
    )
    AppTheme.TERRACOTTA -> buildChatScheme(
        dark,
        primaryLight = 0xFF9E3214, userBubbleLight = 0xFFFFDBD0, userTextLight = 0xFF421004,
        botBubbleLight = 0xFFFFFAF8, chatBgLight = 0xFFFAEDE8,
        primaryDark = 0xFFFFAB91, userBubbleDark = 0xFF8D2B12, userTextDark = 0xFFFBE9E7,
        botBubbleDark = 0xFF2B1D19, chatBgDark = 0xFF18110F
    )
    AppTheme.OCEAN -> buildChatScheme(
        dark,
        primaryLight = 0xFF006978, userBubbleLight = 0xFFC4EEF4, userTextLight = 0xFF00272E,
        botBubbleLight = 0xFFF5FCFD, chatBgLight = 0xFFE6F4F7,
        primaryDark = 0xFF4DD0E1, userBubbleDark = 0xFF006064, userTextDark = 0xFFE0F7FA,
        botBubbleDark = 0xFF182629, chatBgDark = 0xFF0E1618
    )
    AppTheme.AMBER -> buildChatScheme(
        dark,
        primaryLight = 0xFFB45309, userBubbleLight = 0xFFFDE6B8, userTextLight = 0xFF451A03,
        botBubbleLight = 0xFFFFFCF5, chatBgLight = 0xFFFCF3E3,
        primaryDark = 0xFFFBBF24, userBubbleDark = 0xFF92400E, userTextDark = 0xFFFEF3C7,
        botBubbleDark = 0xFF2A2116, chatBgDark = 0xFF17130D
    )
    AppTheme.PLUM -> buildChatScheme(
        dark,
        primaryLight = 0xFF6B21A8, userBubbleLight = 0xFFECD5FC, userTextLight = 0xFF2E1065,
        botBubbleLight = 0xFFFCF8FF, chatBgLight = 0xFFF4ECFA,
        primaryDark = 0xFFD8B4FE, userBubbleDark = 0xFF6B21A8, userTextDark = 0xFFF3E8FF,
        botBubbleDark = 0xFF261D30, chatBgDark = 0xFF15101B
    )
    AppTheme.ROSE -> buildChatScheme(
        dark,
        primaryLight = 0xFF9D174D, userBubbleLight = 0xFFFCD6E4, userTextLight = 0xFF500724,
        botBubbleLight = 0xFFFFF8FA, chatBgLight = 0xFFFBEEF3,
        primaryDark = 0xFFF9A8D4, userBubbleDark = 0xFF9D174D, userTextDark = 0xFFFCE7F3,
        botBubbleDark = 0xFF2D1B23, chatBgDark = 0xFF191014
    )
    AppTheme.SLATE -> buildChatScheme(
        dark,
        primaryLight = 0xFF334155, userBubbleLight = 0xFFD9E2EC, userTextLight = 0xFF0F172A,
        botBubbleLight = 0xFFFAFAFC, chatBgLight = 0xFFEEF1F5,
        primaryDark = 0xFF94A3B8, userBubbleDark = 0xFF334155, userTextDark = 0xFFF1F5F9,
        botBubbleDark = 0xFF1E242D, chatBgDark = 0xFF11151B
    )
}
