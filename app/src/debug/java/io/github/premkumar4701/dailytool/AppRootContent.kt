package io.github.premkumar4701.dailytool

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.premkumar4701.dailytool.core.designsystem.gallery.ComponentGalleryScreen
import io.github.premkumar4701.dailytool.core.modeldelivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.data.preferences.ThemeMode
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioUiState
import io.github.premkumar4701.dailytool.ui.navigation.AppShell
import io.github.premkumar4701.dailytool.ui.spikelab.SpikeLabScreen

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
    var debugOverlayName by rememberSaveable { mutableStateOf(DebugOverlay.NONE.name) }
    val debugOverlay = DebugOverlay.entries.firstOrNull { it.name == debugOverlayName } ?: DebugOverlay.NONE

    BackHandler(enabled = debugOverlay != DebugOverlay.NONE) {
        debugOverlayName = DebugOverlay.NONE.name
    }

    when (debugOverlay) {
        DebugOverlay.NONE -> AppShell(
            uiState = uiState,
            onEvent = onEvent,
            isDarkTheme = isDarkTheme,
            themeMode = themeMode,
            onToggleTheme = onToggleTheme,
            onThemeModeChange = onThemeModeChange,
            modifier = modifier,
            debugOverflowItems = { dismiss ->
                DropdownMenuItem(
                    text = { Text(text = stringResource(R.string.debug_menu_spike_lab)) },
                    onClick = {
                        dismiss()
                        debugOverlayName = DebugOverlay.SPIKE_LAB.name
                    },
                )
                DropdownMenuItem(
                    text = { Text(text = stringResource(R.string.debug_menu_gallery)) },
                    onClick = {
                        dismiss()
                        debugOverlayName = DebugOverlay.GALLERY.name
                    },
                )
            },
        )
        DebugOverlay.SPIKE_LAB -> SpikeLabScreen(
            llmEngine = llmEngine,
            modelDeliveryManager = modelDeliveryManager,
            imageSegmenterEngine = imageSegmenterEngine,
            modifier = modifier
                .fillMaxSize()
                .systemBarsPadding(),
        )
        DebugOverlay.GALLERY -> ComponentGalleryScreen(
            onBack = { debugOverlayName = DebugOverlay.NONE.name },
            initialDarkTheme = isDarkTheme,
            modifier = modifier.fillMaxSize(),
        )
    }
}
