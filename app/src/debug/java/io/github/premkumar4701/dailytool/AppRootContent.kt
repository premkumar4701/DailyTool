package io.github.premkumar4701.dailytool

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import io.github.premkumar4701.dailytool.ui.AppShell
import io.github.premkumar4701.dailytool.ui.spikelab.SpikeLabScreen

private enum class DebugOverlay {
    NONE,
    SPIKE_LAB,
    GALLERY,
}

@Composable
internal fun AppRootContent(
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
                modifier = modifier,
                homeDebugFooter = { _ ->
                    val spacing = DailyToolTheme.spacing
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = spacing.xs))
                        Text(
                            text = stringResource(R.string.debug_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        OutlinedButton(
                            onClick = { debugOverlay = DebugOverlay.SPIKE_LAB },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.debug_open_spike_lab))
                        }
                        OutlinedButton(
                            onClick = { debugOverlay = DebugOverlay.GALLERY },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.debug_open_gallery))
                        }
                        OutlinedButton(
                            onClick = { overrideDark = !(overrideDark ?: systemDark) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.debug_toggle_theme))
                        }
                    }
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
