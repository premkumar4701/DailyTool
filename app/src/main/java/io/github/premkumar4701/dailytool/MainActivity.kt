package io.github.premkumar4701.dailytool

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.modeldelivery.DefaultModelRepository
import io.github.premkumar4701.dailytool.core.modeldelivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.core.modeldelivery.PadModelDeliveryManager
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.session.SessionCacheManager
import io.github.premkumar4701.dailytool.data.preferences.ThemeMode
import io.github.premkumar4701.dailytool.data.preferences.ThemePreferences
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
import io.github.premkumar4701.dailytool.feature.studio.StudioEffect
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioExportFormat
import io.github.premkumar4701.dailytool.feature.studio.StudioViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

class MainActivity : ComponentActivity() {

    // Guards low-level native inference (LlamaCppEngine + LiteRtImageSegmenter); never hold this
    // around StudioViewModel dispatches because those engines acquire it themselves (non-reentrant).
    private val sharedInferenceMutex = Mutex()
    private val studioOperationMutex = Mutex()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var llmEngine: LlmEngine
    private lateinit var chatSession: ChatSession
    private lateinit var modelDeliveryManager: ModelDeliveryManager
    private lateinit var modelRepository: DefaultModelRepository
    private lateinit var imageSegmenterEngine: ImageSegmenterEngine
    private lateinit var sessionCacheManager: SessionCacheManager
    private lateinit var studioViewModel: StudioViewModel
    private lateinit var themePreferences: ThemePreferences

    private var preloadJob: Job? = null
    private var pendingExportFormat: StudioExportFormat? = null

    private val openAttachmentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && uri.scheme == CONTENT_SCHEME) {
            dispatchContentUri(uri = uri, fallbackMime = null, fromExternalIntent = false)
        }
    }

    private val importModelLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && uri.scheme == CONTENT_SCHEME) {
            lifecycleScope.launch {
                modelRepository.importFromUri(uri)
            }
        }
    }

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val format = pendingExportFormat
        pendingExportFormat = null
        if (uri != null && format != null) {
            studioViewModel.onEvent(
                StudioEvent.ExportDestinationSelected(
                    destinationUri = uri.toString(),
                    format = format,
                )
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        llmEngine = LlamaCppEngine(applicationContext, inferenceMutex = sharedInferenceMutex)
        modelDeliveryManager = PadModelDeliveryManager(applicationContext)
        modelRepository = DefaultModelRepository(applicationContext, modelDeliveryManager)
        modelRepository.start()
        imageSegmenterEngine = LiteRtImageSegmenter(applicationContext, mutex = sharedInferenceMutex)
        sessionCacheManager = SessionCacheManager(applicationContext)
        themePreferences = ThemePreferences(applicationContext)

        val sessionPort = AndroidStudioSessionPort(sessionCacheManager)
        val ingestPort = AndroidStudioDocumentIngestPort(applicationContext, sessionCacheManager)
        val dispatchPort = AndroidStudioSkillDispatchPort(
            context = applicationContext,
            llmEngine = llmEngine,
            segmenterEngine = imageSegmenterEngine,
            ingestPort = ingestPort,
        )
        val exportPort = AndroidStudioExportPort(applicationContext, sessionCacheManager)
        chatSession = LlmChatSession(
            engine = llmEngine,
            modelPathProvider = { (modelRepository.state.value as? ModelState.Ready)?.path },
        )

        studioViewModel = StudioViewModel(
            sessionPort = sessionPort,
            documentIngestPort = ingestPort,
            skillDispatchPort = dispatchPort,
            exportPort = exportPort,
            modelStateFlow = modelRepository.state,
            sharedMutex = studioOperationMutex,
            chatSession = chatSession,
        )

        lifecycleScope.launch(Dispatchers.IO) {
            sessionCacheManager.cleanupOnStartup()
            modelRepository.checkStartupState()
        }

        // Preload the model and warm up the chat session in the background whenever the app
        // is foregrounded and the model is installed, instead of waiting for the first message.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                modelRepository.state.collect { latest ->
                    if (latest is ModelState.Ready && !chatSession.isModelLoaded) {
                        scheduleBackgroundPreload()
                    }
                }
            }
        }

        val handledShare = if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        } else {
            false
        }
        if (!handledShare && savedInstanceState != null) {
            studioViewModel.onEvent(StudioEvent.RestoreLastSession)
        }

        val initialThemeMode = themePreferences.load()

        setContent {
            val uiState by studioViewModel.uiState.collectAsState()
            val systemDark = isSystemInDarkTheme()
            var themeMode by remember { mutableStateOf(initialThemeMode) }
            val isDarkTheme = themeMode.resolveDarkTheme(systemDark)
            val updateThemeMode: (ThemeMode) -> Unit = { mode ->
                themeMode = mode
                themePreferences.save(mode)
            }

            LaunchedEffect(Unit) {
                studioViewModel.effects.collect { effect ->
                    when (effect) {
                        is StudioEffect.OpenFilePicker -> {
                            openAttachmentLauncher.launch(effect.mimeTypes.toTypedArray())
                        }
                        is StudioEffect.OpenSaveAs -> {
                            pendingExportFormat = effect.format
                            createDocumentLauncher.launch(effect.suggestedFileName)
                        }
                        is StudioEffect.ShowMessage -> {
                            Toast.makeText(this@MainActivity, effect.message, Toast.LENGTH_SHORT).show()
                        }
                        StudioEffect.OpenModelImporter -> {
                            importModelLauncher.launch(arrayOf("*/*"))
                        }
                        StudioEffect.TriggerModelDownload -> {
                            modelRepository.startOrRetryDownload()
                        }
                        is StudioEffect.RequestPassword,
                        is StudioEffect.RequestLargeFillConfirmation,
                        StudioEffect.NavigateToSetup -> Unit
                    }
                }
            }

            DailyToolTheme(darkTheme = isDarkTheme) {
                AppRootContent(
                    uiState = uiState,
                    onEvent = studioViewModel::onEvent,
                    llmEngine = llmEngine,
                    modelDeliveryManager = modelDeliveryManager,
                    imageSegmenterEngine = imageSegmenterEngine,
                    isDarkTheme = isDarkTheme,
                    themeMode = themeMode,
                    onToggleTheme = { updateThemeMode(themeMode.toggledFrom(isDarkTheme)) },
                    onThemeModeChange = updateThemeMode,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        llmEngine.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        preloadJob?.cancel()
        preloadJob = null
        llmEngine.onAppBackgrounded()
    }

    override fun onDestroy() {
        super.onDestroy()
        preloadJob?.cancel()
        preloadJob = null
        chatSession.stop()
        modelRepository.close()
        imageSegmenterEngine.close()
        val engineToClose = llmEngine
        cleanupScope.launch {
            runCatching { engineToClose.unload() }
            engineToClose.close()
            cleanupScope.cancel()
        }
    }

    private fun scheduleBackgroundPreload() {
        if (preloadJob?.isActive == true) return
        preloadJob = lifecycleScope.launch(Dispatchers.IO) {
            Log.i(TAG, "Preloading LLM in background")
            val result = chatSession.preload()
            Log.i(TAG, "Background preload finished (ok=${result.isSuccess})")
        }
    }

    private fun handleIncomingIntent(intent: Intent?): Boolean {
        intent ?: return false
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        // Strictly accept content:// URIs only (no file://, http://, or other schemes).
        if (uri == null || uri.scheme != CONTENT_SCHEME) {
            return false
        }
        dispatchContentUri(
            uri = uri,
            fallbackMime = intent.type,
            fromExternalIntent = true,
        )
        return true
    }

    private fun dispatchContentUri(
        uri: Uri,
        fallbackMime: String?,
        fromExternalIntent: Boolean,
    ) {
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: fallbackMime
        val displayName = queryDisplayName(uri)
        studioViewModel.onEvent(
            StudioEvent.FileSelected(
                uriString = uri.toString(),
                fileKind = null,
                displayName = displayName,
                mimeType = mime,
                fromExternalIntent = fromExternalIntent,
            )
        )
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
                } else {
                    null
                }
            }
    }.getOrNull()

    companion object {
        private const val TAG = "MainActivity"
        private const val CONTENT_SCHEME = "content"
    }
}
