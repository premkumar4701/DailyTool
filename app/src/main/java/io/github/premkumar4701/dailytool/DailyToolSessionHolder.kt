package io.github.premkumar4701.dailytool

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.github.premkumar4701.dailytool.core.modeldelivery.DefaultModelRepository
import io.github.premkumar4701.dailytool.core.modeldelivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.core.modeldelivery.PadModelDeliveryManager
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.session.SessionCacheManager
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.LiteRtImageSegmenter
import io.github.premkumar4701.dailytool.engine.llm.ChatSession
import io.github.premkumar4701.dailytool.engine.llm.LlamaCppEngine
import io.github.premkumar4701.dailytool.engine.llm.LlmChatSession
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.feature.studio.AndroidStudioDocumentIngestPort
import io.github.premkumar4701.dailytool.feature.studio.AndroidStudioExportPort
import io.github.premkumar4701.dailytool.feature.studio.AndroidStudioSessionPort
import io.github.premkumar4701.dailytool.feature.studio.AndroidStudioSkillDispatchPort
import io.github.premkumar4701.dailytool.feature.studio.StudioViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Retained across configuration changes (screen rotation, system theme switch) so the
 * in-memory chat history, KV cache, loaded LLM, and active file session stay intact.
 * Releases native and coroutine resources only in [onCleared] when the Activity truly finishes.
 */
class DailyToolSessionHolder(app: Application) : ViewModel() {

    // Guards low-level native inference (LlamaCppEngine + LiteRtImageSegmenter); never hold this
    // around StudioViewModel dispatches because those engines acquire it themselves (non-reentrant).
    private val sharedInferenceMutex = Mutex()
    private val studioOperationMutex = Mutex()
    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val llmEngine: LlmEngine = LlamaCppEngine(app, inferenceMutex = sharedInferenceMutex)
    val modelDeliveryManager: ModelDeliveryManager = PadModelDeliveryManager(app)
    val modelRepository: DefaultModelRepository = DefaultModelRepository(app, modelDeliveryManager)
    val imageSegmenterEngine: ImageSegmenterEngine = LiteRtImageSegmenter(app, mutex = sharedInferenceMutex)
    val sessionCacheManager: SessionCacheManager = SessionCacheManager(app)

    val chatSession: ChatSession = LlmChatSession(
        engine = llmEngine,
        modelPathProvider = { (modelRepository.state.value as? ModelState.Ready)?.path },
    )

    val studioViewModel: StudioViewModel

    private var preloadJob: Job? = null
    private var startupInitialized: Boolean = false

    init {
        modelRepository.start()
        val sessionPort = AndroidStudioSessionPort(sessionCacheManager)
        val ingestPort = AndroidStudioDocumentIngestPort(app, sessionCacheManager)
        val dispatchPort = AndroidStudioSkillDispatchPort(
            context = app,
            llmEngine = llmEngine,
            segmenterEngine = imageSegmenterEngine,
            ingestPort = ingestPort,
        )
        val exportPort = AndroidStudioExportPort(app, sessionCacheManager)

        studioViewModel = StudioViewModel(
            sessionPort = sessionPort,
            documentIngestPort = ingestPort,
            skillDispatchPort = dispatchPort,
            exportPort = exportPort,
            modelStateFlow = modelRepository.state,
            sharedMutex = studioOperationMutex,
            chatSession = chatSession,
        )

        if (!startupInitialized) {
            startupInitialized = true
            runtimeScope.launch {
                sessionCacheManager.cleanupOnStartup()
                modelRepository.checkStartupState()
            }
        }
    }

    fun triggerBackgroundPreload() {
        if (chatSession.isModelLoaded || preloadJob?.isActive == true) return
        preloadJob = runtimeScope.launch {
            Log.i(TAG, "Preloading LLM in background")
            val result = chatSession.preload()
            Log.i(TAG, "Background preload finished (ok=${result.isSuccess})")
        }
    }

    fun onForegrounded() {
        llmEngine.onAppForegrounded()
    }

    fun onBackgrounded() {
        preloadJob?.cancel()
        preloadJob = null
        llmEngine.onAppBackgrounded()
    }

    override fun onCleared() {
        super.onCleared()
        preloadJob?.cancel()
        preloadJob = null
        chatSession.stop()
        studioViewModel.release()
        modelRepository.close()
        imageSegmenterEngine.close()
        val engineToClose = llmEngine
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        runtimeScope.cancel()
        cleanupScope.launch {
            runCatching { engineToClose.unload() }
            engineToClose.close()
            cleanupScope.cancel()
        }
    }

    class Factory(private val app: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(DailyToolSessionHolder::class.java))
            return DailyToolSessionHolder(app) as T
        }
    }

    companion object {
        private const val TAG = "DailyToolSessionHolder"
    }
}
