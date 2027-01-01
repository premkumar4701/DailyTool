package io.github.premkumar4701.dailytool

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.data.preferences.ThemeMode
import io.github.premkumar4701.dailytool.data.preferences.ThemePreferences
import io.github.premkumar4701.dailytool.feature.studio.StudioEffect
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioExportFormat
import io.github.premkumar4701.dailytool.ui.util.shareFileViaProvider
import io.github.premkumar4701.dailytool.ui.util.sharePlainText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var sessionHolder: DailyToolSessionHolder
    private lateinit var themePreferences: ThemePreferences

    private var pendingExportFormat: StudioExportFormat? = null
    private var pendingSaveSourcePath: String? = null
    private var pendingSaveSummaryText: String? = null
    private var pendingSaveSuggestedName: String? = null
    private var pendingCameraFile: File? = null
    private var pendingCameraUri: Uri? = null

    private val openAttachmentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && uri.scheme == CONTENT_SCHEME) {
            dispatchContentUri(uri = uri, fallbackMime = null, fromExternalIntent = false)
        }
    }

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null && uri.scheme == CONTENT_SCHEME) {
            dispatchContentUri(uri = uri, fallbackMime = "image/*", fromExternalIntent = false)
        }
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        val uri = pendingCameraUri
        val file = pendingCameraFile
        pendingCameraUri = null
        pendingCameraFile = null
        if (success && uri != null) {
            dispatchContentUri(uri = uri, fallbackMime = "image/jpeg", fromExternalIntent = false)
        } else {
            file?.delete()
        }
    }

    private val importModelLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && uri.scheme == CONTENT_SCHEME) {
            lifecycleScope.launch {
                sessionHolder.modelRepository.importFromUri(uri)
            }
        }
    }

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val format = pendingExportFormat
        val sourcePath = pendingSaveSourcePath
        val summaryText = pendingSaveSummaryText
        val suggested = pendingSaveSuggestedName ?: "export"
        pendingExportFormat = null
        pendingSaveSourcePath = null
        pendingSaveSummaryText = null
        pendingSaveSuggestedName = null
        if (uri == null) return@registerForActivityResult
        when {
            sourcePath != null -> {
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            val src = File(sourcePath)
                            contentResolver.openOutputStream(uri)?.use { out ->
                                src.inputStream().use { input -> input.copyTo(out) }
                            } != null
                        }.getOrDefault(false)
                    }
                    val msg = if (ok) {
                        getString(R.string.card_file_saved, suggested)
                    } else {
                        getString(R.string.card_file_save_failed)
                    }
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            summaryText != null -> {
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(summaryText.toByteArray(Charsets.UTF_8))
                            } != null
                        }.getOrDefault(false)
                    }
                    val msg = if (ok) {
                        getString(R.string.card_file_saved, suggested)
                    } else {
                        getString(R.string.card_file_save_failed)
                    }
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            format != null -> {
                sessionHolder.studioViewModel.onEvent(
                    StudioEvent.ExportDestinationSelected(
                        destinationUri = uri.toString(),
                        format = format,
                    )
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        sessionHolder = ViewModelProvider(
            this,
            DailyToolSessionHolder.Factory(application),
        )[DailyToolSessionHolder::class.java]
        themePreferences = ThemePreferences(applicationContext)

        // Preload the model and warm up the chat session in the background whenever the app
        // is foregrounded and the model is installed, instead of waiting for the first message.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                sessionHolder.modelRepository.state.collect { latest ->
                    if (latest is ModelState.Ready && !sessionHolder.chatSession.isModelLoaded) {
                        sessionHolder.triggerBackgroundPreload()
                    }
                }
            }
        }

        val handledShare = if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        } else {
            false
        }
        val currentState = sessionHolder.studioViewModel.uiState.value
        val hasActiveSessionOrChat = currentState.timeline.isNotEmpty() || currentState.activeFile != null
        // Only restore last file session after true process death, never after rotation.
        if (!handledShare && savedInstanceState != null && !hasActiveSessionOrChat) {
            sessionHolder.studioViewModel.onEvent(StudioEvent.RestoreLastSession)
        }

        val initialThemeMode = themePreferences.load()

        setContent {
            val uiState by sessionHolder.studioViewModel.uiState.collectAsState()
            val systemDark = isSystemInDarkTheme()
            var themeMode by remember { mutableStateOf(initialThemeMode) }
            val isDarkTheme = themeMode.resolveDarkTheme(systemDark)
            val updateThemeMode: (ThemeMode) -> Unit = { mode ->
                themeMode = mode
                themePreferences.save(mode)
            }

            LaunchedEffect(Unit) {
                sessionHolder.studioViewModel.effects.collect { effect ->
                    when (effect) {
                        StudioEffect.OpenPhotoPicker -> {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                        StudioEffect.OpenCamera -> {
                            launchSystemCamera()
                        }
                        is StudioEffect.OpenFilePicker -> {
                            openAttachmentLauncher.launch(effect.mimeTypes.toTypedArray())
                        }
                        is StudioEffect.OpenSaveAs -> {
                            pendingExportFormat = effect.format
                            pendingSaveSuggestedName = effect.suggestedFileName
                            createDocumentLauncher.launch(effect.suggestedFileName)
                        }
                        is StudioEffect.OpenSaveFile -> {
                            pendingSaveSourcePath = effect.sourcePath
                            pendingSaveSuggestedName = effect.suggestedFileName
                            createDocumentLauncher.launch(effect.suggestedFileName)
                        }
                        is StudioEffect.OpenSaveSummary -> {
                            pendingSaveSummaryText = effect.text
                            pendingSaveSuggestedName = effect.suggestedFileName
                            createDocumentLauncher.launch(effect.suggestedFileName)
                        }
                        is StudioEffect.ShareFile -> {
                            val ok = shareFileViaProvider(
                                context = this@MainActivity,
                                sourcePath = effect.filePath,
                                mimeType = effect.mimeType,
                                displayName = effect.displayName,
                            )
                            if (!ok) {
                                Toast.makeText(this@MainActivity, R.string.card_share_failed, Toast.LENGTH_SHORT).show()
                            }
                        }
                        is StudioEffect.ShareText -> {
                            val ok = sharePlainText(
                                context = this@MainActivity,
                                text = effect.text,
                                subject = effect.subject,
                            )
                            if (!ok) {
                                Toast.makeText(this@MainActivity, R.string.card_share_failed, Toast.LENGTH_SHORT).show()
                            }
                        }
                        is StudioEffect.ShowMessage -> {
                            Toast.makeText(this@MainActivity, effect.message, Toast.LENGTH_SHORT).show()
                        }
                        StudioEffect.OpenModelImporter -> {
                            importModelLauncher.launch(arrayOf("*/*"))
                        }
                        StudioEffect.TriggerModelDownload -> {
                            sessionHolder.modelRepository.startOrRetryDownload()
                        }
                        StudioEffect.OpenAttachMenu,
                        is StudioEffect.RequestPassword,
                        is StudioEffect.RequestLargeFillConfirmation,
                        StudioEffect.NavigateToSetup -> Unit
                    }
                }
            }

            DailyToolTheme(darkTheme = isDarkTheme) {
                val bgColor = MaterialTheme.colorScheme.background
                SideEffect {
                    window.setBackgroundDrawable(ColorDrawable(bgColor.toArgb()))
                }
                Surface(
                    color = bgColor,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    AppRootContent(
                        uiState = uiState,
                        onEvent = sessionHolder.studioViewModel::onEvent,
                        llmEngine = sessionHolder.llmEngine,
                        modelDeliveryManager = sessionHolder.modelDeliveryManager,
                        imageSegmenterEngine = sessionHolder.imageSegmenterEngine,
                        isDarkTheme = isDarkTheme,
                        themeMode = themeMode,
                        onToggleTheme = { updateThemeMode(themeMode.toggledFrom(isDarkTheme)) },
                        onThemeModeChange = updateThemeMode,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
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
        sessionHolder.onForegrounded()
    }

    override fun onStop() {
        super.onStop()
        sessionHolder.onBackgrounded()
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
        sessionHolder.studioViewModel.onEvent(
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

    private fun launchSystemCamera() {
        val dir = File(cacheDir, CAMERA_CAPTURES_DIR).apply { mkdirs() }
        val photoFile = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            photoFile,
        )
        pendingCameraFile = photoFile
        pendingCameraUri = uri
        runCatching {
            takePictureLauncher.launch(uri)
        }.onFailure {
            pendingCameraFile = null
            pendingCameraUri = null
            photoFile.delete()
            Toast.makeText(this, R.string.chat_camera_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val CONTENT_SCHEME = "content"
        private const val CAMERA_CAPTURES_DIR = "camera_captures"
    }
}
