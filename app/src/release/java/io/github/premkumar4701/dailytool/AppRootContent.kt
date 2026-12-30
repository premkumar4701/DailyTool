package io.github.premkumar4701.dailytool

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.premkumar4701.dailytool.core.modeldelivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.data.preferences.ThemeMode
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioUiState
import io.github.premkumar4701.dailytool.ui.navigation.AppShell

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun AppRootContent(
    uiState: StudioUiState,
    onEvent: (StudioEvent) -> Unit,
    llmEngine: LlmEngine,
    modelDeliveryManager: ModelDeliveryManager,
    imageSegmenterEngine: ImageSegmenterEngine,
    isDarkTheme: Boolean,
    themeMode: ThemeMode,
    onToggleTheme: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    AppShell(
        uiState = uiState,
        onEvent = onEvent,
        isDarkTheme = isDarkTheme,
        themeMode = themeMode,
        onToggleTheme = onToggleTheme,
        onThemeModeChange = onThemeModeChange,
        modifier = modifier,
    )
}
