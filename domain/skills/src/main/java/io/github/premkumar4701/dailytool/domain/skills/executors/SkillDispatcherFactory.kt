package io.github.premkumar4701.dailytool.domain.skills.executors

import android.content.Context
import android.net.Uri
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.domain.skills.DocumentSummarySkill
import io.github.premkumar4701.dailytool.domain.skills.GarmentRecolorSkill
import io.github.premkumar4701.dailytool.domain.skills.InpaintBlemishSkill
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchSkill
import io.github.premkumar4701.dailytool.domain.skills.SummaryProgress
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillDispatcher
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine

/**
 * Single unified factory binding all 8 action skills (5 image + 3 document) into one
 * [SkillDispatcher]. Skills whose required dependencies are null remain unbound and
 * return a clear non-crashing `PartialFailure` if dispatched.
 */
fun createSkillDispatcher(
    context: Context? = null,
    imageUri: Uri? = null,
    passportSkill: PassportPhotoSkill? = null,
    segmenterEngine: ImageSegmenterEngine? = null,
    garmentRecolorSkill: GarmentRecolorSkill? = segmenterEngine?.let { GarmentRecolorSkill(it) },
    inpaintBlemishSkill: InpaintBlemishSkill? = if (context != null && imageUri != null) InpaintBlemishSkill() else null,
    searchStore: SessionSearchStore? = null,
    docId: String? = null,
    summarySkill: DocumentSummarySkill? = null,
    smartPatchSkill: SmartPatchSkill? = null,
    requirePersonDetectedForPassport: Boolean = false,
    isCancelled: () -> Boolean = { false },
    onSummaryProgress: (SummaryProgress) -> Unit = {},
    onImageProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
): SkillDispatcher = SkillDispatcher.Builder()
    .apply {
        if (context != null && imageUri != null) {
            if (passportSkill != null) {
                bindPassportPhoto(
                    PassportPhotoSkillExecutor(
                        context = context,
                        imageUri = imageUri,
                        passportSkill = passportSkill,
                        requirePersonDetected = requirePersonDetectedForPassport,
                        onProgress = onImageProgress,
                    )
                )
            }
            if (segmenterEngine != null) {
                bindResizeCompress(ResizeCompressSkillExecutor(context, imageUri, segmenterEngine, onImageProgress))
                bindRemoveBackground(RemoveBackgroundSkillExecutor(context, imageUri, segmenterEngine, onImageProgress))
            }
            if (garmentRecolorSkill != null) {
                bindRecolorGarment(GarmentRecolorSkillExecutor(context, imageUri, garmentRecolorSkill, onImageProgress))
            }
            if (inpaintBlemishSkill != null) {
                bindInpaintBlemish(InpaintBlemishSkillExecutor(context, imageUri, inpaintBlemishSkill, onImageProgress))
            }
        }
        if (searchStore != null) {
            bindSearchDocument(SearchDocumentSkillExecutor(searchStore))
            if (docId != null && summarySkill != null) {
                bindSummarizeDocument(
                    SummarizeDocumentSkillExecutor(
                        searchStore = searchStore,
                        docId = docId,
                        summarySkill = summarySkill,
                        isCancelled = isCancelled,
                        onProgress = onSummaryProgress,
                    )
                )
            }
            if (docId != null && smartPatchSkill != null) {
                bindSmartPatch(
                    SmartPatchSkillExecutor(
                        searchStore = searchStore,
                        docId = docId,
                        smartPatchSkill = smartPatchSkill,
                    )
                )
            }
        }
    }
    .build()
