package io.github.premkumar4701.dailytool

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import io.github.premkumar4701.dailytool.delivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.delivery.PadModelDeliveryManager
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.MediaPipeImageSegmenter
import io.github.premkumar4701.dailytool.engine.llm.LlamaCppEngine
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.ui.spikelab.SpikeLabScreen
import io.github.premkumar4701.dailytool.ui.theme.DailyToolTheme

class MainActivity : ComponentActivity() {

    private lateinit var llmEngine: LlmEngine
    private lateinit var modelDeliveryManager: ModelDeliveryManager
    private lateinit var imageSegmenterEngine: ImageSegmenterEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        llmEngine = LlamaCppEngine(applicationContext)
        modelDeliveryManager = PadModelDeliveryManager(applicationContext)
        imageSegmenterEngine = MediaPipeImageSegmenter(applicationContext)

        setContent {
            DailyToolTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    SpikeLabScreen(
                        llmEngine = llmEngine,
                        modelDeliveryManager = modelDeliveryManager,
                        imageSegmenterEngine = imageSegmenterEngine,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        modelDeliveryManager.unregisterListener()
        llmEngine.unload()
        imageSegmenterEngine.close()
    }
}
