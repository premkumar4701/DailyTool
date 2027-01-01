package io.github.premkumar4701.dailytool.feature.studio

import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.domain.skills.DiffOp
import io.github.premkumar4701.dailytool.domain.skills.DiffToken
import io.github.premkumar4701.dailytool.domain.skills.PatchProposal
import io.github.premkumar4701.dailytool.core.storage.session.SaveResult
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.core.storage.session.SessionSnapshot
import io.github.premkumar4701.dailytool.core.storage.session.SessionVersion
import io.github.premkumar4701.dailytool.core.storage.session.StageResult
import io.github.premkumar4701.dailytool.core.storage.session.VersionCommitResult
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.engine.document.DocumentType
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentInfo
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import io.github.premkumar4701.dailytool.engine.llm.ChatSession
import io.github.premkumar4701.dailytool.engine.llm.ChatTurnStats
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class StudioViewModelTest {

    private class FakeSessionPort(
        var imageDims: StudioImageDimensions = StudioImageDimensions(1000, 1000),
    ) : StudioSessionPort {
        val snapshots = linkedMapOf<String, SessionSnapshot>()
        var closedSessionIds = mutableListOf<String>()
        var committedLabels = mutableListOf<String>()

        override fun startSessionFromUri(uriString: String, fileKind: SessionFileKind): StageResult {
            val id = "sess_${snapshots.size + 1}"
            val name = uriString.substringAfterLast('/')
            val ext = name.substringAfterLast('.', if (fileKind == SessionFileKind.IMAGE) "jpg" else "pdf")
            val mime = if (fileKind == SessionFileKind.IMAGE) "image/jpeg" else "application/pdf"
            val snapshot = SessionSnapshot(
                sessionId = id,
                fileKind = fileKind,
                originalDisplayName = name,
                originalExtension = ext,
                originalMimeType = mime,
                originalSizeBytes = 1024L,
                createdAtMs = 1L,
                lastAccessedAtMs = 1L,
                versions = listOf(
                    SessionVersion("v0", 0, "Original", "v0.$ext", 1024L, mime, "thumb_v0.jpg", 1L)
                ),
                activeVersionIndex = 0,
            )
            snapshots[id] = snapshot
            return StageResult.Success(snapshot)
        }

        override fun listRestorableSessions(): List<SessionSnapshot> =
            snapshots.values.sortedByDescending { it.lastAccessedAtMs }

        override fun restoreSession(sessionId: String): SessionSnapshot? = snapshots[sessionId]

        override fun commitVersionFile(
            sessionId: String,
            sourcePath: String,
            label: String,
            extension: String?,
            mimeType: String?,
        ): VersionCommitResult {
            val snap = snapshots[sessionId] ?: error("Missing session")
            committedLabels.add(label)
            val nextSeq = snap.versions.size
            val newVersion = SessionVersion(
                versionId = "v$nextSeq",
                sequenceNumber = nextSeq,
                label = label,
                fileName = "v$nextSeq.${extension ?: snap.originalExtension}",
                sizeBytes = 2048L,
                mimeType = mimeType ?: snap.originalMimeType,
                thumbnailFileName = "thumb_v$nextSeq.jpg",
                createdAtMs = nextSeq.toLong(),
            )
            val updated = snap.copy(
                versions = snap.versions.take(snap.activeVersionIndex + 1) + newVersion,
                activeVersionIndex = snap.activeVersionIndex + 1,
                lastAccessedAtMs = nextSeq.toLong(),
            )
            snapshots[sessionId] = updated
            return VersionCommitResult.Success(updated, evictedCount = 0)
        }

        override fun undo(sessionId: String): SessionSnapshot? {
            val snap = snapshots[sessionId] ?: return null
            val updated = snap.copy(activeVersionIndex = (snap.activeVersionIndex - 1).coerceAtLeast(0))
            snapshots[sessionId] = updated
            return updated
        }

        override fun redo(sessionId: String): SessionSnapshot? {
            val snap = snapshots[sessionId] ?: return null
            val updated = snap.copy(activeVersionIndex = (snap.activeVersionIndex + 1).coerceAtMost(snap.versions.lastIndex))
            snapshots[sessionId] = updated
            return updated
        }

        override fun getActiveVersionFilePath(sessionId: String): String? =
            snapshots[sessionId]?.activeVersion?.let { "/fake/$sessionId/${it.fileName}" }

        override fun getThumbnailFilePath(sessionId: String, snapshot: SessionSnapshot): String? =
            snapshot.activeVersion?.thumbnailFileName?.let { "/fake/$sessionId/$it" }

        override fun getPatchSessionFile(sessionId: String): File? = null

        override fun getSuggestedSaveName(sessionId: String, format: StudioExportFormat): String? {
            val snap = snapshots[sessionId] ?: return null
            return "${snap.originalDisplayName.substringBeforeLast('.')}_edited.${format.extension}"
        }

        override fun saveActiveVersionToUri(sessionId: String, destinationUri: String): SaveResult =
            SaveResult.Saved(destinationUri, "saved.jpg", 2048L)

        override fun closeSession(sessionId: String) {
            closedSessionIds.add(sessionId)
            snapshots.remove(sessionId)
        }

        override fun readImageDimensions(filePath: String): StudioImageDimensions = imageDims
    }

    private class FakeDocumentIngestPort(
        var handler: suspend (password: String?) -> DocumentIngestResult = {
            DocumentIngestResult.Success(
                DocumentInfo(
                    docId = "doc1",
                    type = DocumentType.PDF,
                    pageKind = PageKind.PAGE,
                    unitCount = 5,
                    paragraphCount = 20,
                    characterCount = 1200L,
                    pagesNeedingOcr = emptyList(),
                    warnings = emptyList(),
                )
            )
        },
    ) : StudioDocumentIngestPort {
        val passwordsTried = mutableListOf<String?>()
        val closedStores = mutableListOf<String>()

        override suspend fun ingest(
            sessionId: String,
            filePath: String,
            mimeType: String,
            fileName: String,
            password: String?,
            isCancelled: () -> Boolean,
            onProgress: (StudioProgressUpdate) -> Unit,
        ): DocumentIngestResult {
            passwordsTried.add(password)
            return handler(password)
        }

        override fun getAllParagraphs(sessionId: String): List<DocumentParagraph> = emptyList()

        override fun closeDocumentStore(sessionId: String) {
            closedStores.add(sessionId)
        }
    }

    private class FakeSkillDispatchPort(
        var handler: suspend (
            routing: RoutingResult.Dispatch,
            isCancelled: () -> Boolean,
            onProgress: (StudioProgressUpdate) -> Unit,
        ) -> StudioDispatchOutcome = { routing, _, _ ->
            StudioDispatchOutcome.ImageReady(
                skillId = routing.skillId,
                summary = "Done ${routing.skillId}",
                beforePreviewPath = "/tmp/before.jpg",
                afterPreviewPath = "/tmp/after.jpg",
                stagedOutputPath = "/tmp/out.jpg",
            )
        },
    ) : StudioSkillDispatchPort {
        var dispatchCount = 0
        var lastSkillId: String? = null

        override suspend fun dispatch(
            activeFile: ActiveFileInfo,
            filePath: String,
            routing: RoutingResult.Dispatch,
            modelState: ModelState,
            isCancelled: () -> Boolean,
            onProgress: (StudioProgressUpdate) -> Unit,
        ): StudioDispatchOutcome {
            dispatchCount++
            lastSkillId = routing.skillId
            return handler(routing, isCancelled, onProgress)
        }
    }

    private class FakeExportPort : StudioExportPort {
        var lastFormat: StudioExportFormat? = null
        var lastDestination: String? = null

        override suspend fun export(
            sessionId: String,
            activeFile: ActiveFileInfo,
            destinationUri: String,
            format: StudioExportFormat,
            patchedParagraphs: List<DocumentParagraph>?,
            appliedPatchCount: Int,
            onProgress: (StudioProgressUpdate) -> Unit,
        ): SaveResult {
            lastFormat = format
            lastDestination = destinationUri
            onProgress(StudioProgressUpdate("Saving file…", 0.5f))
            onProgress(StudioProgressUpdate("Saved", 1f))
            return SaveResult.Saved(destinationUri, "photo_edited.${format.extension}", 2048L)
        }
    }

    private class SimpleFakeChatSession(
        private val reply: String = "Sure, attach your document and I can help.",
    ) : ChatSession {
        private val _stats = MutableStateFlow<ChatTurnStats?>(null)
        override val lastTurnStats: StateFlow<ChatTurnStats?> = _stats.asStateFlow()
        private val _loading = MutableStateFlow(false)
        override val isLoadingModel: StateFlow<Boolean> = _loading.asStateFlow()
        override val isModelLoaded: Boolean = true
        override val canContinue: Boolean = false
        override fun start(systemPrompt: String) = Unit
        override fun send(userMessage: String): Flow<String> = flow { emit(reply) }
        override fun continueGeneration(): Flow<String> = flow {}
        override fun stop() = Unit
        override suspend fun reset() = Unit
    }

    private fun createVm(
        scope: TestScope,
        sessionPort: FakeSessionPort = FakeSessionPort(),
        ingestPort: FakeDocumentIngestPort = FakeDocumentIngestPort(),
        dispatchPort: FakeSkillDispatchPort = FakeSkillDispatchPort(),
        exportPort: FakeExportPort = FakeExportPort(),
        modelState: MutableStateFlow<ModelState> = MutableStateFlow(ModelState.NotInstalled),
        mutex: Mutex = Mutex(),
        chatSession: ChatSession? = null,
        progressClockMs: () -> Long = { System.currentTimeMillis() },
    ): StudioViewModel {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        return StudioViewModel(
            sessionPort = sessionPort,
            documentIngestPort = ingestPort,
            skillDispatchPort = dispatchPort,
            exportPort = exportPort,
            modelStateFlow = modelState,
            sharedMutex = mutex,
            ioDispatcher = dispatcher,
            externalScope = scope,
            chatSession = chatSession,
            progressClockMs = progressClockMs,
        )
    }

    @Test
    fun `pick photo command result accept undo redo export and discard confirmation`() = runTest {
        val sessionPort = FakeSessionPort()
        val exportPort = FakeExportPort()
        val vm = createVm(this, sessionPort = sessionPort, exportPort = exportPort)
        val effects = mutableListOf<StudioEffect>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        vm.onEvent(StudioEvent.PickFile(SessionFileKind.IMAGE))
        advanceUntilIdle()
        assertTrue(effects.any { it is StudioEffect.OpenFilePicker && it.fileKind == SessionFileKind.IMAGE })

        vm.onEvent(StudioEvent.FileSelected("content://media/portrait.jpg", SessionFileKind.IMAGE, "portrait.jpg"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.phase is StudioPhase.Ready)

        vm.onEvent(StudioEvent.SendCommand("US visa photo white background"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.phase is StudioPhase.HasResult)

        vm.onEvent(StudioEvent.Accept)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.phase is StudioPhase.Ready)
        assertTrue(vm.uiState.value.hasUnsavedEdits)
        assertTrue(vm.uiState.value.canUndo)
        assertEquals(1, sessionPort.committedLabels.size)

        // Closing with unsaved edits must require confirmation.
        vm.onEvent(StudioEvent.CloseSession(forceDiscard = false))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.pendingDiscardConfirmation)
        assertTrue(sessionPort.closedSessionIds.isEmpty())
        vm.onEvent(StudioEvent.DismissDiscardConfirmation)
        assertFalse(vm.uiState.value.pendingDiscardConfirmation)

        // Undo & redo (card accepted state stays in sync)
        assertTrue(vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().last().accepted)
        vm.onEvent(StudioEvent.Undo)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.canUndo)
        assertTrue(vm.uiState.value.canRedo)
        assertFalse(vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().last().accepted)
        vm.onEvent(StudioEvent.Redo)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canUndo)
        assertFalse(vm.uiState.value.canRedo)
        assertTrue(vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().last().accepted)

        // Export
        vm.onEvent(StudioEvent.Export())
        advanceUntilIdle()
        val saveAs = effects.filterIsInstance<StudioEffect.OpenSaveAs>().last()
        assertEquals("portrait_edited.jpg", saveAs.suggestedFileName)
        vm.onEvent(StudioEvent.ExportDestinationSelected("content://downloads/portrait_edited.jpg", saveAs.format))
        advanceUntilIdle()
        assertEquals(StudioExportFormat.IMAGE_ACTIVE, exportPort.lastFormat)
        assertFalse(vm.uiState.value.hasUnsavedEdits)

        // Closing now succeeds without discard confirmation.
        vm.onEvent(StudioEvent.CloseSession(forceDiscard = false))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.phase is StudioPhase.NoFile)
        assertEquals(1, sessionPort.closedSessionIds.size)
        collectJob.cancel()
        vm.cancelObservers()
    }

    @Test
    fun `vague command produces clarification chips and unsupported command produces card`() = runTest {
        val dispatchPort = FakeSkillDispatchPort()
        val vm = createVm(this, dispatchPort = dispatchPort)

        vm.onEvent(StudioEvent.FileSelected("content://media/photo.jpg", SessionFileKind.IMAGE))
        advanceUntilIdle()

        vm.onEvent(StudioEvent.SendCommand("fix the photo"))
        advanceUntilIdle()
        val clarify = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ClarificationCard>().single()
        assertTrue(clarify.chips.isNotEmpty())
        assertEquals(0, dispatchPort.dispatchCount)

        vm.onEvent(StudioEvent.SendCommand("translate this pdf into tamil"))
        advanceUntilIdle()
        val unsupported = vm.uiState.value.timeline.filterIsInstance<TimelineItem.UnsupportedCard>().single()
        assertTrue(unsupported.reason.isNotBlank())
        assertEquals(0, dispatchPort.dispatchCount)
        vm.cancelObservers()
    }

    @Test
    fun `cancel mid-run returns to Ready cleanly`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val dispatchPort = FakeSkillDispatchPort { routing, isCancelled, _ ->
            gate.await()
            if (isCancelled()) {
                StudioDispatchOutcome.Cancelled()
            } else {
                StudioDispatchOutcome.ImageReady(routing.skillId, "ok", null, null, "/tmp/out.jpg")
            }
        }
        val vm = createVm(this, dispatchPort = dispatchPort)

        vm.onEvent(StudioEvent.FileSelected("content://media/photo.jpg", SessionFileKind.IMAGE))
        advanceUntilIdle()

        vm.onEvent(StudioEvent.SendCommand("US visa photo white background"))
        testScheduler.runCurrent()
        assertTrue(vm.uiState.value.phase is StudioPhase.Processing)

        vm.onEvent(StudioEvent.Cancel)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.phase is StudioPhase.Ready)
        assertTrue(
            vm.uiState.value.timeline.any {
                it is TimelineItem.AssistantMessage && it.text.contains("Cancelled", ignoreCase = true)
            }
        )
        vm.cancelObservers()
    }

    @Test
    fun `model missing prompts setup for summarize without blocking image tools`() = runTest {
        val modelState = MutableStateFlow<ModelState>(ModelState.NotInstalled)
        val dispatchPort = FakeSkillDispatchPort()
        val vm = createVm(this, dispatchPort = dispatchPort, modelState = modelState)
        val effects = mutableListOf<StudioEffect>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        vm.onEvent(StudioEvent.FileSelected("content://docs/report.pdf", SessionFileKind.DOCUMENT))
        advanceUntilIdle()

        vm.onEvent(StudioEvent.SendCommand("summarize pages 1-2"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.pendingModelSetupPrompt)
        assertEquals(0, dispatchPort.dispatchCount)
        assertTrue(vm.uiState.value.phase is StudioPhase.Ready)
        val initialCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ModelSetupCard>().single()
        assertTrue(initialCard.modelState is ModelState.NotInstalled)

        // Progress updates reflect live inside the in-chat ModelSetupCard.
        modelState.value = ModelState.Downloading(0.45f, 45L, 100L, "Downloading")
        advanceUntilIdle()
        val updatedCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ModelSetupCard>().single()
        assertTrue(updatedCard.modelState is ModelState.Downloading)
        assertTrue(updatedCard.message.contains("45%"))

        vm.onEvent(StudioEvent.ImportModel)
        advanceUntilIdle()
        assertTrue(effects.any { it is StudioEffect.OpenModelImporter })

        vm.onEvent(StudioEvent.OpenModelSetup)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.pendingModelSetupPrompt)
        assertTrue(effects.any { it is StudioEffect.NavigateToSetup })
        collectJob.cancel()
        vm.cancelObservers()
    }

    @Test
    fun `command first without attachment shows AttachRequiredCard and auto-runs after photo attach`() = runTest {
        val dispatchPort = FakeSkillDispatchPort()
        val vm = createVm(this, dispatchPort = dispatchPort)

        vm.onEvent(StudioEvent.SendCommand("make a US visa photo"))
        advanceUntilIdle()
        assertEquals(0, dispatchPort.dispatchCount)
        val attachCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.AttachRequiredCard>().single()
        assertEquals("make a US visa photo", attachCard.pendingCommand)
        assertTrue(vm.uiState.value.timeline.none { it is TimelineItem.ModelSetupCard })

        // Now attach a photo with MIME type only (no explicit fileKind).
        vm.onEvent(
            StudioEvent.FileSelected(
                uriString = "content://media/external/images/42",
                fileKind = null,
                displayName = "selfie.jpg",
                mimeType = "image/jpeg",
            )
        )
        advanceUntilIdle()
        assertEquals(1, dispatchPort.dispatchCount)
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, dispatchPort.lastSkillId)
        assertTrue(vm.uiState.value.phase is StudioPhase.HasResult)
        vm.cancelObservers()
    }

    @Test
    fun `shared file preloaded from external intent opens Ready and handles commands`() = runTest {
        val dispatchPort = FakeSkillDispatchPort()
        val vm = createVm(this, dispatchPort = dispatchPort)

        vm.onEvent(
            StudioEvent.FileSelected(
                uriString = "content://com.android.providers.media.documents/document/gallery_share.jpg",
                fileKind = null,
                displayName = "gallery_share.jpg",
                mimeType = "image/jpeg",
                fromExternalIntent = true,
            )
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.phase is StudioPhase.Ready)
        assertEquals("gallery_share.jpg", vm.uiState.value.activeFile?.displayName)
        assertTrue(
            vm.uiState.value.timeline.any {
                it is TimelineItem.AssistantMessage && it.text.contains("attached", ignoreCase = true)
            }
        )

        vm.onEvent(StudioEvent.SendCommand("make a US visa photo"))
        advanceUntilIdle()
        assertEquals(1, dispatchPort.dispatchCount)
        assertTrue(vm.uiState.value.phase is StudioPhase.HasResult)
        vm.cancelObservers()
    }

    @Test
    fun `attaching second file with unsaved edits asks to start a new chat`() = runTest {
        val sessionPort = FakeSessionPort()
        val vm = createVm(this, sessionPort = sessionPort)

        vm.onEvent(StudioEvent.FileSelected("content://media/first.jpg", SessionFileKind.IMAGE, "first.jpg"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.SendCommand("US visa photo white background"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.Accept)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.hasUnsavedEdits)
        val firstSessionId = vm.uiState.value.activeFile?.sessionId

        // Attaching a second file must prompt before discarding unsaved edits.
        vm.onEvent(
            StudioEvent.FileSelected(
                uriString = "content://docs/second.pdf",
                fileKind = null,
                displayName = "second.pdf",
                mimeType = "application/pdf",
            )
        )
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.pendingNewChatConfirmation)
        assertEquals(firstSessionId, vm.uiState.value.activeFile?.sessionId)
        assertTrue(sessionPort.closedSessionIds.isEmpty())

        // Dismiss keeps the first session.
        vm.onEvent(StudioEvent.DismissReplaceFile)
        advanceUntilIdle()
        assertNull(vm.uiState.value.pendingNewChatConfirmation)
        assertEquals(firstSessionId, vm.uiState.value.activeFile?.sessionId)

        // Trigger again and confirm replacement.
        vm.onEvent(
            StudioEvent.FileSelected(
                uriString = "content://docs/second.pdf",
                fileKind = null,
                displayName = "second.pdf",
                mimeType = "application/pdf",
            )
        )
        advanceUntilIdle()
        vm.onEvent(StudioEvent.ConfirmReplaceFile)
        advanceUntilIdle()
        assertEquals(listOf(firstSessionId), sessionPort.closedSessionIds)
        assertEquals("second.pdf", vm.uiState.value.activeFile?.displayName)
        assertEquals(SessionFileKind.DOCUMENT, vm.uiState.value.activeFile?.fileKind)
        vm.cancelObservers()
    }

    @Test
    fun `resolveSessionFileKind detects image and document from MIME and extension`() {
        assertEquals(SessionFileKind.IMAGE, resolveSessionFileKind("image/jpeg", "a.bin"))
        assertEquals(SessionFileKind.IMAGE, resolveSessionFileKind("image/png", null))
        assertEquals(SessionFileKind.DOCUMENT, resolveSessionFileKind("application/pdf", null))
        assertEquals(
            SessionFileKind.DOCUMENT,
            resolveSessionFileKind("application/vnd.openxmlformats-officedocument.wordprocessingml.document", null)
        )
        assertEquals(SessionFileKind.DOCUMENT, resolveSessionFileKind("text/plain", null))
        assertEquals(SessionFileKind.DOCUMENT, resolveSessionFileKind("text/markdown", null))
        assertEquals(SessionFileKind.DOCUMENT, resolveSessionFileKind("application/octet-stream", "notes.md"))
        assertNull(resolveSessionFileKind("application/zip", "archive.zip"))
    }

    @Test
    fun `password PDF emits RequestPassword effect and retries with entered password`() = runTest {
        val ingestPort = FakeDocumentIngestPort { password ->
            when (password) {
                null -> DocumentIngestResult.PasswordRequired("This PDF is password protected.")
                "wrong" -> DocumentIngestResult.WrongPassword("Wrong password. Please try again.")
                "secret" -> DocumentIngestResult.Success(
                    DocumentInfo(
                        docId = "doc1",
                        type = DocumentType.PDF,
                        pageKind = PageKind.PAGE,
                        unitCount = 3,
                        paragraphCount = 12,
                        characterCount = 900L,
                        pagesNeedingOcr = emptyList(),
                        warnings = emptyList(),
                    )
                )
                else -> DocumentIngestResult.WrongPassword("Wrong password.")
            }
        }
        val vm = createVm(this, ingestPort = ingestPort)
        val effects = mutableListOf<StudioEffect>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        vm.onEvent(StudioEvent.FileSelected("content://docs/locked.pdf", SessionFileKind.DOCUMENT, "locked.pdf"))
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.pendingPasswordPrompt)
        assertFalse(vm.uiState.value.pendingPasswordPrompt!!.isWrongPassword)
        assertTrue(effects.any { it is StudioEffect.RequestPassword && !it.isWrongPassword })

        vm.onEvent(StudioEvent.EnterPassword("wrong"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.pendingPasswordPrompt!!.isWrongPassword)
        assertTrue(effects.any { it is StudioEffect.RequestPassword && it.isWrongPassword })

        vm.onEvent(StudioEvent.EnterPassword("secret"))
        advanceUntilIdle()
        assertNull(vm.uiState.value.pendingPasswordPrompt)
        assertTrue(vm.uiState.value.phase is StudioPhase.Ready)
        assertEquals(listOf(null, "wrong", "secret"), ingestPort.passwordsTried)
        collectJob.cancel()
        vm.cancelObservers()
    }

    @Test
    fun `large inpaint requires explicit confirmation before dispatch`() = runTest {
        val sessionPort = FakeSessionPort(imageDims = StudioImageDimensions(1000, 1000))
        val dispatchPort = FakeSkillDispatchPort { routing, _, _ ->
            StudioDispatchOutcome.ImageReady(
                skillId = routing.skillId,
                summary = "Filled large area",
                beforePreviewPath = null,
                afterPreviewPath = null,
                stagedOutputPath = "/tmp/out.jpg",
                notices = listOf(SkillNotice.LargeArea),
            )
        }
        val vm = createVm(this, sessionPort = sessionPort, dispatchPort = dispatchPort)
        val effects = mutableListOf<StudioEffect>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        vm.onEvent(StudioEvent.FileSelected("content://media/photo.jpg", SessionFileKind.IMAGE))
        advanceUntilIdle()

        // 300x300 box on 1000x1000 image = 30% > 15% threshold
        vm.onEvent(StudioEvent.SendCommand("remove pimple at 100, 100, 400, 400"))
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.pendingLargeFillConfirmation)
        assertEquals(0, dispatchPort.dispatchCount)
        assertTrue(effects.any { it is StudioEffect.RequestLargeFillConfirmation })

        vm.onEvent(StudioEvent.ConfirmLargeFill)
        advanceUntilIdle()
        assertNull(vm.uiState.value.pendingLargeFillConfirmation)
        assertEquals(1, dispatchPort.dispatchCount)
        assertEquals(SkillRegistry.ID_INPAINT_BLEMISH, dispatchPort.lastSkillId)
        val resultCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single()
        assertTrue(resultCard.notices.contains(SkillNotice.LargeArea))
        collectJob.cancel()
        vm.cancelObservers()
    }

    @Test
    fun `process death restores last persisted session with unsaved edits flag`() = runTest {
        val sessionPort = FakeSessionPort()
        sessionPort.snapshots["sess_restored"] = SessionSnapshot(
            sessionId = "sess_restored",
            fileKind = SessionFileKind.IMAGE,
            originalDisplayName = "passport_raw.jpg",
            originalExtension = "jpg",
            originalMimeType = "image/jpeg",
            originalSizeBytes = 1024L,
            createdAtMs = 1L,
            lastAccessedAtMs = 10L,
            versions = listOf(
                SessionVersion("v0", 0, "Original", "v0.jpg", 1024L, "image/jpeg", null, 1L),
                SessionVersion("v1", 1, "US Visa", "v1.jpg", 2048L, "image/jpeg", null, 2L),
            ),
            activeVersionIndex = 1,
        )

        val vm = createVm(this, sessionPort = sessionPort)
        assertTrue(vm.uiState.value.phase is StudioPhase.NoFile)

        vm.onEvent(StudioEvent.RestoreLastSession)
        testScheduler.advanceUntilIdle()
        val phase = vm.uiState.value.phase
        assertTrue("Expected Ready, got $phase", phase is StudioPhase.Ready)
        assertEquals("passport_raw.jpg", (phase as StudioPhase.Ready).fileInfo.displayName)
        assertTrue(vm.uiState.value.hasUnsavedEdits)
        assertTrue(vm.uiState.value.canUndo)
        vm.cancelObservers()
    }

    @Test
    fun `conversation continuity keeps prior chat messages when attaching and removing PDF`() = runTest {
        val vm = createVm(
            scope = this,
            modelState = MutableStateFlow(ModelState.Ready("/models/qwen.gguf", "qwen")),
            chatSession = SimpleFakeChatSession(),
        )

        vm.onEvent(StudioEvent.SendCommand("Hi can you read my doc"))
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.timeline.size)

        // Attach a PDF: prior messages MUST stay and an attachment UserMessage is appended.
        vm.onEvent(StudioEvent.FileSelected("content://docs/report.pdf", SessionFileKind.DOCUMENT, "report.pdf", "application/pdf"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.timeline.any { it is TimelineItem.UserMessage && it.text == "Hi can you read my doc" })
        assertTrue(vm.uiState.value.timeline.any { it is TimelineItem.UserMessage && it.attachmentName == "report.pdf" })
        assertTrue(vm.uiState.value.hasPendingAttachmentInComposer)

        // Sending a message moves the file from composer chip into the pinned file bar.
        vm.onEvent(StudioEvent.SendCommand("search for total"))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.hasPendingAttachmentInComposer)
        assertNotNull(vm.uiState.value.activeFile)

        // Removing the active file from the pinned bar clears ONLY the file session, keeping chat & cards.
        val timelineCountBeforeRemove = vm.uiState.value.timeline.size
        vm.onEvent(StudioEvent.RemoveAttachment)
        advanceUntilIdle()
        assertNull(vm.uiState.value.activeFile)
        assertFalse(vm.uiState.value.pendingDiscardConfirmation)
        assertEquals(timelineCountBeforeRemove, vm.uiState.value.timeline.size)
        vm.cancelObservers()
    }

    @Test
    fun `removing pending attachment chip before sending removes chip and keeps chat`() = runTest {
        val vm = createVm(
            scope = this,
            modelState = MutableStateFlow(ModelState.Ready("/models/qwen.gguf", "qwen")),
            chatSession = SimpleFakeChatSession(),
        )

        vm.onEvent(StudioEvent.SendCommand("Hello"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.FileSelected("content://media/wrong.jpg", SessionFileKind.IMAGE, "wrong.jpg", "image/jpeg"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.hasPendingAttachmentInComposer)

        vm.onEvent(StudioEvent.RemovePendingAttachment)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.hasPendingAttachmentInComposer)
        assertNull(vm.uiState.value.activeFile)
        assertTrue(vm.uiState.value.timeline.any { it is TimelineItem.UserMessage && it.text == "Hello" })
        assertTrue(vm.uiState.value.timeline.none { it is TimelineItem.UserMessage && it.attachmentName == "wrong.jpg" })
        vm.cancelObservers()
    }

    @Test
    fun `clarification card disables chips highlights selection and ignores double taps`() = runTest {
        val dispatchPort = FakeSkillDispatchPort()
        val vm = createVm(this, dispatchPort = dispatchPort)

        vm.onEvent(StudioEvent.FileSelected("content://media/photo.jpg", SessionFileKind.IMAGE, "photo.jpg"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.SendCommand("fix the photo"))
        advanceUntilIdle()

        val card = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ClarificationCard>().single()
        assertFalse(card.answered)
        val firstChip = card.chips.first()
        val timelineBeforeTap = vm.uiState.value.timeline.size

        vm.onEvent(StudioEvent.TapChip(firstChip, cardId = card.id))
        vm.onEvent(StudioEvent.TapChip(card.chips.last(), cardId = card.id)) // double tap ignored
        advanceUntilIdle()

        val updatedCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ClarificationCard>().single()
        assertTrue(updatedCard.answered)
        assertEquals(firstChip.id, updatedCard.selectedChipId)
        assertEquals(1, vm.uiState.value.timeline.drop(timelineBeforeTap).count { it is TimelineItem.UserMessage })
        vm.cancelObservers()
    }

    @Test
    fun `throttled progress StateFlow forwards stage labels and final update from fake task`() = runTest {
        var nowMs = 0L
        val emitted = mutableListOf<StudioProgressUpdate?>()
        val gate = CompletableDeferred<Unit>()
        val dispatchPort = FakeSkillDispatchPort { routing, _, onProgress ->
            onProgress(StudioProgressUpdate("Finding the person", null))
            // 10 rapid updates inside 90ms on same stage -> only the first should emit.
            for (step in 1..9) {
                nowMs = step * 10L
                onProgress(StudioProgressUpdate("Finding the person", step / 10f))
            }
            // Cross 100ms threshold -> emits.
            nowMs = 120L
            onProgress(StudioProgressUpdate("Finding the person", 0.5f))
            // Stage label change -> always emits even if < 100ms.
            nowMs = 130L
            onProgress(StudioProgressUpdate("Compressing", 0.9f))
            gate.await()
            StudioDispatchOutcome.ImageReady(routing.skillId, "ok", null, null, "/tmp/out.jpg")
        }
        val vm = createVm(this, dispatchPort = dispatchPort, progressClockMs = { nowMs })
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.progressState.collect { emitted.add(it) }
        }

        vm.onEvent(StudioEvent.FileSelected("content://media/photo.jpg", SessionFileKind.IMAGE))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.SendCommand("US visa photo white background"))
        testScheduler.runCurrent()

        val nonNull = emitted.filterNotNull()
        assertEquals(
            listOf(
                StudioProgressUpdate("Finding the person", null),
                StudioProgressUpdate("Finding the person", 0.5f),
                StudioProgressUpdate("Compressing", 0.9f),
            ),
            nonNull,
        )
        val phase = vm.uiState.value.phase as StudioPhase.Processing
        assertEquals("Compressing", phase.statusLabel)
        assertEquals(0.9f, phase.progress)

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.phase is StudioPhase.HasResult)
        collectJob.cancel()
        vm.cancelObservers()
    }

    @Test
    fun `maps domain outputs to rich result cards and handles save share reject and OCR copy-only`() = runTest {
        val mode = MutableStateFlow("image")
        val dispatchPort = FakeSkillDispatchPort { routing, _, _ ->
            when (mode.value) {
                "image" -> StudioDispatchOutcome.ImageReady(
                    skillId = routing.skillId,
                    summary = "US Passport",
                    beforePreviewPath = "/tmp/before.jpg",
                    afterPreviewPath = "/tmp/after.jpg",
                    stagedOutputPath = "/tmp/out.jpg",
                    outputWidthPx = 600,
                    outputHeightPx = 600,
                    outputSizeKb = 42.5,
                    targetMaxKb = 50,
                    withinTargetBudget = true,
                    passportInfo = "Head is 60% of the photo",
                )
                "summary" -> StudioDispatchOutcome.SummaryReady(
                    summaryText = "- Key bullet",
                    sourceRangeLabel = "pages 2-9",
                    usedMapReduce = true,
                )
                "patch" -> StudioDispatchOutcome.PatchProposed(
                    proposal = PatchProposal(
                        paragraphIndex = 2,
                        requestedParagraph = 2,
                        requestedPage = 1,
                        resolvedFromPageLocal = false,
                        pageNum = 1,
                        pageKind = PageKind.PAGE,
                        beforeText = "Old text",
                        afterText = "New text",
                        diffTokens = listOf(DiffToken(DiffOp.DELETE, "Old"), DiffToken(DiffOp.INSERT, "New"), DiffToken(DiffOp.EQUAL, "text")),
                        diffText = "",
                        warnings = emptyList(),
                        locationLabel = "Page 1, paragraph 2",
                    ),
                )
                else -> StudioDispatchOutcome.RefusedOcrOnly(
                    reason = "OCR text is copy-only.",
                    suggestedText = "Verified text",
                    locationLabel = "Page 1, paragraph 1",
                )
            }
        }
        val vm = createVm(
            this,
            dispatchPort = dispatchPort,
            modelState = MutableStateFlow(ModelState.Ready("/models/qwen.gguf", "qwen")),
        )
        val effects = mutableListOf<StudioEffect>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.effects.collect { effects.add(it) }
        }

        // Image result card mapping + Save/Share effects
        vm.onEvent(StudioEvent.FileSelected("content://media/face.jpg", SessionFileKind.IMAGE, "face.jpg"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.SendCommand("make a US visa photo"))
        advanceUntilIdle()
        val imgCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single()
        assertEquals(600, imgCard.outputWidthPx)
        assertEquals(42.5, imgCard.outputSizeKb!!, 0.01)
        assertEquals(true, imgCard.withinTargetBudget)
        assertEquals("Head is 60% of the photo", imgCard.passportInfo)
        assertTrue(imgCard.refinementChips.isNotEmpty())

        vm.onEvent(StudioEvent.SaveImageCopy("/tmp/out.jpg", "face_edited.jpg", "image/jpeg"))
        vm.onEvent(StudioEvent.ShareImage("/tmp/out.jpg", "image/jpeg", "face_edited.jpg"))
        advanceUntilIdle()
        assertTrue(effects.any { it is StudioEffect.OpenSaveFile })
        assertTrue(effects.any { it is StudioEffect.ShareFile })

        // Document cards: Summary, Patch Reject, OCR copy-only
        vm.onEvent(StudioEvent.FileSelected("content://docs/report.pdf", SessionFileKind.DOCUMENT, "report.pdf"))
        advanceUntilIdle()

        mode.value = "summary"
        vm.onEvent(StudioEvent.SendCommand("summarize pages 2-9"))
        advanceUntilIdle()
        val sumCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.SummaryResultCard>().single()
        assertEquals("pages 2-9", sumCard.sourceRangeLabel)
        assertTrue(sumCard.refinementChips.isNotEmpty())
        vm.onEvent(StudioEvent.ShareText(sumCard.summaryText, "Summary"))
        vm.onEvent(StudioEvent.ExportSummary(sumCard.summaryText, "report_summary.md", StudioExportFormat.DOCUMENT_MARKDOWN))
        advanceUntilIdle()
        assertTrue(effects.any { it is StudioEffect.ShareText })
        assertTrue(effects.any { it is StudioEffect.OpenSaveSummary })

        mode.value = "patch"
        vm.onEvent(StudioEvent.SendCommand("""replace para 2 with: "New text""""))
        advanceUntilIdle()
        val patchCards = vm.uiState.value.timeline.filterIsInstance<TimelineItem.PatchProposalCard>()
        assertTrue("Expected PatchProposalCard, timeline=${vm.uiState.value.timeline}", patchCards.size == 1)
        val patchCard = patchCards.single()
        vm.onEvent(StudioEvent.RejectPatch(patchCard.id))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.timeline.filterIsInstance<TimelineItem.PatchProposalCard>().single().rejected)

        mode.value = "ocr_refused"
        vm.onEvent(StudioEvent.SendCommand("""replace para 1 with: "Verified text""""))
        advanceUntilIdle()
        val ocrCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.OcrCopyOnlyCard>().single()
        assertEquals("Verified text", ocrCard.suggestedText)
        assertEquals("Page 1, paragraph 1", ocrCard.locationLabel)

        collectJob.cancel()
        vm.cancelObservers()
    }

    @Test
    fun `recolor navy blue suggests other colours and cancel emits only one message`() = runTest {
        val dispatchPort = FakeSkillDispatchPort { routing, isCancelled, _ ->
            when (routing.skillId) {
                SkillRegistry.ID_RECOLOR_GARMENT -> StudioDispatchOutcome.ImageReady(
                    skillId = routing.skillId,
                    summary = "Recolored",
                    beforePreviewPath = "/tmp/before.jpg",
                    afterPreviewPath = "/tmp/after.jpg",
                    stagedOutputPath = "/tmp/after.jpg",
                    outputExtension = "jpg",
                    outputMimeType = "image/jpeg",
                )
                else -> {
                    while (!isCancelled()) {
                        kotlinx.coroutines.delay(10L)
                    }
                    StudioDispatchOutcome.Cancelled("Summarization cancelled.")
                }
            }
        }
        val vm = createVm(
            this,
            dispatchPort = dispatchPort,
            modelState = MutableStateFlow(ModelState.Ready("/models/qwen.gguf", "qwen")),
        )
        vm.onEvent(StudioEvent.FileSelected("content://media/shirt.jpg", SessionFileKind.IMAGE, "shirt.jpg"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.SendCommand("change shirt to navy blue"))
        advanceUntilIdle()
        val recolorCard = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single()
        assertTrue(recolorCard.refinementChips.none { it.label.equals("Navy blue", ignoreCase = true) })
        assertTrue(recolorCard.refinementChips.any { it.label == "Maroon" })

        vm.onEvent(StudioEvent.FileSelected("content://docs/long.pdf", SessionFileKind.DOCUMENT, "long.pdf"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.SendCommand("summarize page 1"))
        testScheduler.runCurrent()
        vm.onEvent(StudioEvent.Cancel)
        advanceUntilIdle()
        val cancelMsgs = vm.uiState.value.timeline
            .filterIsInstance<TimelineItem.AssistantMessage>()
            .filter { it.text.contains("cancel", ignoreCase = true) }
        assertEquals("Expected exactly one cancel message, got $cancelMsgs", 1, cancelMsgs.size)
        vm.cancelObservers()
    }

    @Test
    fun `image apply then undo then apply again succeeds`() = runTest {
        val vm = createVm(this)
        vm.onEvent(StudioEvent.FileSelected("content://media/portrait.jpg", SessionFileKind.IMAGE, "portrait.jpg"))
        advanceUntilIdle()
        vm.onEvent(StudioEvent.SendCommand("make a US visa photo"))
        advanceUntilIdle()
        val card = vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single()

        // Apply #1
        vm.onEvent(StudioEvent.AcceptCard(card.id))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single().accepted)
        assertTrue(vm.uiState.value.canUndo)
        assertTrue(vm.uiState.value.hasUnsavedEdits)

        // Undo
        vm.onEvent(StudioEvent.Undo)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single().accepted)
        assertFalse(vm.uiState.value.canUndo)
        assertFalse(vm.uiState.value.hasUnsavedEdits)

        // Apply #2 via AcceptCard
        vm.onEvent(StudioEvent.AcceptCard(card.id))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single().accepted)
        assertTrue(vm.uiState.value.canUndo)
        assertTrue(vm.uiState.value.hasUnsavedEdits)

        // Undo #2 and Apply #3 via legacy Accept event
        vm.onEvent(StudioEvent.Undo)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single().accepted)
        vm.onEvent(StudioEvent.Accept)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.timeline.filterIsInstance<TimelineItem.ImageResultCard>().single().accepted)
        assertTrue(vm.uiState.value.canUndo)
        vm.cancelObservers()
    }
}
