package io.github.premkumar4701.dailytool

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.premkumar4701.dailytool.core.modeldelivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.ui.spikelab.SpikeLabScreen

@Composable
internal fun AppRootContent(
    llmEngine: LlmEngine,
    modelDeliveryManager: ModelDeliveryManager,
    imageSegmenterEngine: ImageSegmenterEngine,
    modifier: Modifier = Modifier
) {
    SpikeLabScreen(
        llmEngine = llmEngine,
        modelDeliveryManager = modelDeliveryManager,
        imageSegmenterEngine = imageSegmenterEngine,
        modifier = modifier
    )
}
