package io.github.premkumar4701.dailytool

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.premkumar4701.dailytool.core.designsystem.gallery.ComponentGalleryScreen
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.modeldelivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioUiState
import io.github.premkumar4701.dailytool.ui.AppShell
import io.github.premkumar4701.dailytool.ui.spikelab.SpikeLabScreen

private enum class DebugOverlay {
    NONE,
    SPIKE_LAB,
    GALLERY,
}

@Composable
internal fun AppRootContent(
    uiState: StudioUiState,
    onEvent: (StudioEvent) -> Unit,
    llmEngine: LlmEngine,
    modelDeliveryManager: ModelDeliveryManager,
    imageSegmenterEngine: ImageSegmenterEngine,
    modifier: Modifier = Modifier,
) {
    val systemDark = isSystemInDarkTheme()
    var overrideDark by remember { mutableStateOf<Boolean?>(null) }
    var debugOverlay by remember { mutableStateOf(DebugOverlay.NONE) }

    BackHandler(enabled = debugOverlay != DebugOverlay.NONE) {
        debugOverlay = DebugOverlay.NONE
    }

    DailyToolTheme(darkTheme = overrideDark ?: systemDark) {
        when (debugOverlay) {
            DebugOverlay.NONE -> AppShell(
                uiState = uiState,
                onEvent = onEvent,
                modifier = modifier,
                debugOverflowItems = { dismiss ->
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.debug_menu_spike_lab)) },
                        onClick = {
                            dismiss()
                            debugOverlay = DebugOverlay.SPIKE_LAB
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.debug_menu_gallery)) },
                        onClick = {
                            dismiss()
                            debugOverlay = DebugOverlay.GALLERY
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.debug_menu_toggle_theme)) },
                        onClick = {
                            dismiss()
                            overrideDark = !(overrideDark ?: systemDark)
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
                onBack = { debugOverlay = DebugOverlay.NONE },
                modifier = modifier.fillMaxSize(),
            )
        }
    }
}
