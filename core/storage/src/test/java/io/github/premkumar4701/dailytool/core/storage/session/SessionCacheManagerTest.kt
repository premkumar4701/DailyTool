package io.github.premkumar4701.dailytool.core.storage.session

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private class FakeSessionStorageIo(
    var currentTimeMs: Long = 1_000_000L,
    var freeSpaceBytes: Long = 500L * 1024L * 1024L
) : SessionStorageIo {
    val inputs = mutableMapOf<String, () -> InputStream?>()
    val metadata = mutableMapOf<String, InputFileMetadata>()
    val outputs = mutableMapOf<String, ByteArrayOutputStream>()
    var openOutputBehavior: ((String) -> OutputStream?)? = null

    fun putInput(uri: String, displayName: String?, bytes: ByteArray, mimeType: String? = "image/jpeg") {
        metadata[uri] = InputFileMetadata(displayName, bytes.size.toLong(), mimeType)
        inputs[uri] = { ByteArrayInputStream(bytes) }
    }

    override fun queryMetadata(uriString: String): InputFileMetadata =
        metadata[uriString] ?: InputFileMetadata(null, -1L, null)

    override fun openInputStream(uriString: String): InputStream? =
        inputs[uriString]?.invoke()

    override fun openOutputStream(uriString: String): OutputStream? {
        openOutputBehavior?.let { return it(uriString) }
        return ByteArrayOutputStream().also { outputs[uriString] = it }
    }

    override fun availableSpaceBytes(dir: File): Long = freeSpaceBytes

    override fun nowMs(): Long = currentTimeMs
}

class SessionCacheManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val fakeThumbGenerator = ThumbnailGenerator { _, targetFile, _, _, _ ->
        targetFile.writeBytes("thumb".toByteArray())
        true
    }

    private fun createManager(
        root: File,
        io: FakeSessionStorageIo,
        maxVersions: Int = 5,
        safetyMarginBytes: Long = 1_024L,
        lowStorageThresholdBytes: Long = 10_000L
    ) = SessionCacheManager(
        sessionsRootDir = root,
        io = io,
        thumbnailGenerator = fakeThumbGenerator,
        maxVersions = maxVersions,
        staleAgeMs = 24L * 60L * 60L * 1000L,
        safetyMarginBytes = safetyMarginBytes,
        lowStorageThresholdBytes = lowStorageThresholdBytes,
        copyBufferSizeBytes = 4_096
    )

    @Test
    fun `stages input file with thumbnail, persists metadata, and suggests non-destructive save name`() {
        val root = tempFolder.newFolder("sessions")
        val io = FakeSessionStorageIo()
        val payload = ByteArray(16_384) { (it % 251).toByte() }
        io.putInput("content://in/photo.jpg", "vacation.jpg", payload, "image/jpeg")

        val mgr = createManager(root, io)
        val result = mgr.startSessionFromUri("content://in/photo.jpg", SessionFileKind.IMAGE)

        assertTrue("Expected Success, got $result", result is StageResult.Success)
        val snap = (result as StageResult.Success).snapshot
        assertEquals(1, snap.versions.size)
        assertEquals(0, snap.activeVersionIndex)
        assertFalse(snap.canUndo)
        assertFalse(snap.canRedo)
        assertEquals("vacation_edited.jpg", mgr.getSuggestedSaveName(snap.sessionId))

        val stagedFile = mgr.getActiveVersionFile(snap.sessionId)
        assertNotNull(stagedFile)
        assertArrayEquals(payload, stagedFile!!.readBytes())
        assertNotNull(mgr.getThumbnailFile(snap.sessionId, snap.versions.first()))
    }

    @Test
    fun `unreadable input URI returns UnreadableInput and leaves cache empty`() {
        val root = tempFolder.newFolder("unreadable")
        val io = FakeSessionStorageIo()
        io.inputs["content://missing"] = { throw SecurityException("expired") }

        val mgr = createManager(root, io)
        val result = mgr.startSessionFromUri("content://missing")

        assertTrue(result is StageResult.Failure)
        assertTrue((result as StageResult.Failure).reason is StorageErrorReason.UnreadableInput)
        assertTrue(mgr.isCacheEmpty())
    }

    @Test
    fun `low storage during staging rejects or cleans up partial files`() {
        val root = tempFolder.newFolder("low_space")
        val io = FakeSessionStorageIo(freeSpaceBytes = 2_000L)
        io.putInput("content://big", "big.jpg", ByteArray(4_096) { 1 })

        val mgr = createManager(root, io, safetyMarginBytes = 1_000L)
        val preCheck = mgr.startSessionFromUri("content://big")
        assertTrue(preCheck is StageResult.Failure)
        assertTrue((preCheck as StageResult.Failure).reason is StorageErrorReason.InsufficientStorage)
        assertTrue(mgr.isCacheEmpty())

        // Simulate ENOSPC mid-stream
        io.freeSpaceBytes = 500_000L
        io.inputs["content://enospc"] = {
            object : InputStream() {
                override fun read(): Int = throw IOException("write failed: ENOSPC (No space left on device)")
            }
        }
        io.metadata["content://enospc"] = InputFileMetadata("big.jpg", 10_000L, "image/jpeg")
        val midStream = mgr.startSessionFromUri("content://enospc")
        assertTrue(midStream is StageResult.Failure)
        assertTrue((midStream as StageResult.Failure).reason is StorageErrorReason.InsufficientStorage)
        assertTrue(mgr.isCacheEmpty())
    }

    @Test
    fun `version limit evicts oldest versions and thumbnails and supports undo redo with branch truncation`() {
        val root = tempFolder.newFolder("versions")
        val io = FakeSessionStorageIo()
        io.putInput("content://in/p.jpg", "p.jpg", "v0".toByteArray())
        val mgr = createManager(root, io, maxVersions = 5)

        val s0 = (mgr.startSessionFromUri("content://in/p.jpg") as StageResult.Success).snapshot
        val sid = s0.sessionId
        val originalFile = mgr.getVersionFile(sid, s0.versions.first())
        val originalThumb = mgr.getThumbnailFile(sid, s0.versions.first())!!

        // Commit v1..v5 -> total would be 6, so v0 must be evicted.
        var lastEvicted = 0
        for (i in 1..5) {
            val res = mgr.commitVersionStream(sid, "Step $i") { it.write("v$i".toByteArray()) }
            assertTrue(res is VersionCommitResult.Success)
            lastEvicted = (res as VersionCommitResult.Success).evictedCount
        }
        assertEquals(1, lastEvicted)
        val afterFive = mgr.getSnapshot(sid)!!
        assertEquals(5, afterFive.versions.size)
        assertEquals(listOf("Step 1", "Step 2", "Step 3", "Step 4", "Step 5"), afterFive.versions.map { it.label })
        assertFalse("Oldest version file must be evicted", originalFile.exists())
        assertFalse("Oldest thumbnail must be evicted", originalThumb.exists())

        // Undo twice -> active is Step 3
        val u1 = mgr.undo(sid)!!
        val u2 = mgr.undo(sid)!!
        assertEquals("Step 3", u2.activeVersion!!.label)
        assertTrue(u2.canUndo)
        assertTrue(u2.canRedo)
        assertEquals("v3", mgr.getActiveVersionFile(sid)!!.readText())

        // Redo once -> Step 4
        val r1 = mgr.redo(sid)!!
        assertEquals("Step 4", r1.activeVersion!!.label)

        // Commit new branch -> Step 5 is dropped immediately
        val droppedFile = mgr.getVersionFile(sid, afterFive.versions.last())
        val branch = (mgr.commitVersionStream(sid, "Branch 5") { it.write("b5".toByteArray()) }
            as VersionCommitResult.Success).snapshot
        assertEquals(5, branch.versions.size)
        assertEquals("Branch 5", branch.activeVersion!!.label)
        assertFalse("Dropped redo file must be deleted", droppedFile.exists())
        assertFalse(branch.canRedo)
        assertEquals("Step 1", u1.versions.first().label)
    }

    @Test
    fun `cleanupOnStartup sweeps stale sessions, corrupt dirs, temp files, and low-storage LRU`() {
        val root = tempFolder.newFolder("cleanup")
        val io = FakeSessionStorageIo(currentTimeMs = 1_000L, freeSpaceBytes = 100_000L)
        io.putInput("content://old", "old.jpg", ByteArray(2048) { 1 })
        io.putInput("content://fresh1", "f1.jpg", ByteArray(2048) { 2 })
        io.putInput("content://fresh2", "f2.jpg", ByteArray(2048) { 3 })
        io.putInput("content://active", "act.jpg", ByteArray(2048) { 4 })

        val mgr = createManager(root, io, lowStorageThresholdBytes = 50_000L)
        val oldSnap = (mgr.startSessionFromUri("content://old") as StageResult.Success).snapshot

        io.currentTimeMs = 25L * 60L * 60L * 1000L // 25h later
        val fresh1 = (mgr.startSessionFromUri("content://fresh1") as StageResult.Success).snapshot
        io.currentTimeMs += 10_000L
        val fresh2 = (mgr.startSessionFromUri("content://fresh2") as StageResult.Success).snapshot
        io.currentTimeMs += 10_000L
        val active = (mgr.startSessionFromUri("content://active") as StageResult.Success).snapshot

        // Add corrupt dir and stray temp file
        File(root, "corrupt_session").apply {
            mkdirs()
            File(this, SessionCacheManager.METADATA_FILE_NAME).writeText("{broken")
        }
        val tempFile = File(File(root, active.sessionId), "partial.tmp").apply { writeBytes(ByteArray(128)) }

        val report = mgr.cleanupOnStartup(activeSessionId = active.sessionId)
        assertTrue(report.deletedSessionDirs >= 2)
        assertEquals(1, report.deletedTempFiles)
        assertFalse(tempFile.exists())
        assertNull(mgr.getSnapshot(oldSnap.sessionId))
        assertNull(mgr.getSnapshot("corrupt_session"))
        assertNotNull(mgr.getSnapshot(fresh1.sessionId))
        assertNotNull(mgr.getSnapshot(fresh2.sessionId))
        assertNotNull(mgr.getSnapshot(active.sessionId))

        // Low-storage sweep evicts oldest inactive (fresh1) while preserving active
        io.freeSpaceBytes = 10_000L
        val lowReport = mgr.cleanupForLowStorage(activeSessionId = active.sessionId, requiredBytes = 12_000L)
        assertEquals(1, lowReport.deletedSessionDirs)
        assertNull(mgr.getSnapshot(fresh1.sessionId))
        assertNotNull(mgr.getSnapshot(fresh2.sessionId))
        assertNotNull(mgr.getSnapshot(active.sessionId))
    }

    @Test
    fun `process-death restore recovers valid session across fresh manager instance`() {
        val root = tempFolder.newFolder("restore")
        val io = FakeSessionStorageIo()
        io.putInput("content://in/doc.pdf", "report.pdf", "pdf-bytes".toByteArray(), "application/pdf")

        val mgr1 = createManager(root, io)
        val snap = (mgr1.startSessionFromUri("content://in/doc.pdf", SessionFileKind.DOCUMENT) as StageResult.Success).snapshot
        mgr1.commitVersionStream(snap.sessionId, "Cleaned", extension = "pdf", mimeType = "application/pdf") {
            it.write("pdf-v1".toByteArray())
        }

        // Simulate app restart with a fresh manager pointing to the same cache dir
        val mgr2 = createManager(root, io)
        val restorable = mgr2.listRestorableSessions()
        assertEquals(1, restorable.size)
        val restored = mgr2.restoreSession(snap.sessionId)
        assertNotNull(restored)
        assertEquals("Cleaned", restored!!.activeVersion!!.label)
        assertEquals("pdf-v1", mgr2.getActiveVersionFile(snap.sessionId)!!.readText())
    }

    @Test
    fun `save errors keep staged file intact and Saved keeps staged file until closeSession`() {
        val root = tempFolder.newFolder("save")
        val io = FakeSessionStorageIo()
        val payload = ByteArray(8_192) { (it % 199).toByte() }
        io.putInput("content://in/img.jpg", "portrait.jpg", payload)

        val mgr = createManager(root, io)
        val snap = (mgr.startSessionFromUri("content://in/img.jpg") as StageResult.Success).snapshot
        val sid = snap.sessionId

        // 1. Cancelled (null URI)
        val cancelled = mgr.saveActiveVersionToUri(sid, null)
        assertTrue((cancelled as SaveResult.Error).reason is SaveErrorReason.Cancelled)
        assertNotNull(mgr.getActiveVersionFile(sid))

        // 2. Write failed (null output stream)
        io.openOutputBehavior = { null }
        val writeFailed = mgr.saveActiveVersionToUri(sid, "content://out/fail")
        assertTrue((writeFailed as SaveResult.Error).reason is SaveErrorReason.WriteFailed)
        assertNotNull(mgr.getActiveVersionFile(sid))

        // 3. Insufficient storage (ENOSPC during write)
        io.openOutputBehavior = {
            object : OutputStream() {
                override fun write(b: Int) {
                    throw IOException("ENOSPC: No space left on device")
                }
            }
        }
        val noSpace = mgr.saveActiveVersionToUri(sid, "content://out/nospace")
        assertTrue((noSpace as SaveResult.Error).reason is SaveErrorReason.InsufficientStorage)
        assertNotNull(mgr.getActiveVersionFile(sid))

        // 4. Success
        io.openOutputBehavior = null
        val saved = mgr.saveActiveVersionToUri(sid, "content://out/portrait_edited.jpg")
        assertTrue("Expected Saved, got $saved", saved is SaveResult.Saved)
        val ok = saved as SaveResult.Saved
        assertEquals("portrait_edited.jpg", ok.suggestedFileName)
        assertEquals(payload.size.toLong(), ok.bytesWritten)
        assertArrayEquals(payload, io.outputs["content://out/portrait_edited.jpg"]!!.toByteArray())
        assertNotNull("Staged file must stay until session closes", mgr.getActiveVersionFile(sid))

        // 5. Missing session save error
        val missing = mgr.saveActiveVersionToUri("does-not-exist", "content://out/x")
        assertTrue((missing as SaveResult.Error).reason is SaveErrorReason.NoActiveVersion)

        // 6. Close session cleans everything
        val closed = mgr.closeSession(sid)
        assertEquals(1, closed.deletedSessionDirs)
        assertTrue(mgr.isCacheEmpty())
        assertEquals(0L, mgr.totalCacheBytes())
    }
}
