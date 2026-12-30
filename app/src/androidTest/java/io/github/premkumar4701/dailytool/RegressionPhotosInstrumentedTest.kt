package io.github.premkumar4701.dailytool

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.domain.skills.executors.ImageSkillOutput
import io.github.premkumar4701.dailytool.domain.skills.executors.createSkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.router.SkillPreRouter
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.LiteRtImageSegmenter
import io.github.premkumar4701.dailytool.engine.image.PlayAssetPackSegmentationModelLoader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * Instrumented regression suite running the 4 reference photos through
 * passport, resize/compress, and garment recolor via SkillPreRouter + SkillDispatcher,
 * checking output properties (dimensions, KB budget, input immutability) rather than pixel equality.
 */
@RunWith(AndroidJUnit4::class)
class RegressionPhotosInstrumentedTest {

    private val photoNames = listOf(
        "SimpleStraight.jpg",
        "WithSpecsSideAngle.jpg",
        "Large size.jpg",
        "IMG_20240325_190947461.MP.jpg",
    )

    private fun resolvePhotos(): List<File> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dirs = listOfNotNull(
            File(context.getExternalFilesDir(null), "spike3_originals"),
            File("/sdcard/Pictures/spike3_originals"),
        )
        return photoNames.mapNotNull { name ->
            dirs.map { File(it, name) }.firstOrNull { it.isFile && it.canRead() }
        }
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    @Test
    fun regressionPhotosPassPassportResizeAndRecolorPropertyChecks() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val photos = resolvePhotos()
        assumeTrue("Regression photos not pushed to device (spike3_originals)", photos.isNotEmpty())

        val segmenter = LiteRtImageSegmenter(
            modelLoader = PlayAssetPackSegmentationModelLoader(context)
        )
        val passportSkill = PassportPhotoSkill(segmenter)

        try {
            for (photo in photos) {
                val hashBefore = sha256(photo)
                val uri = Uri.fromFile(photo)
                val dispatcher = createSkillDispatcher(
                    context = context,
                    imageUri = uri,
                    passportSkill = passportSkill,
                    segmenterEngine = segmenter
                )

                // 1. Passport (US: 600x600, <= 240 KB)
                val rPassport = SkillPreRouter.route("US visa photo white bg under 240kb", FileKind.IMAGE) as RoutingResult.Dispatch
                val pOut = dispatcher.dispatch(rPassport)
                assertTrue("Passport failed on ${photo.name}: ${pOut.result}", pOut.result is SkillExecutionResult.Success)
                val pData = (pOut.result as SkillExecutionResult.Success<*>).data as ImageSkillOutput
                assertEquals("Passport width for ${photo.name}", 600, pData.afterBitmap.width)
                assertEquals("Passport height for ${photo.name}", 600, pData.afterBitmap.height)
                val pJpeg = CanvasTransformTool.compressJpegBinarySearch(pData.afterBitmap, targetMaxKb = 240)
                assertTrue("Passport KB budget exceeded for ${photo.name}: ${pJpeg.sizeKb} KB", pJpeg.sizeKb <= 240.0)
                pData.beforePreviewBitmap.recycle()
                pData.afterBitmap.recycle()

                // 2. Resize / Compress (300x300, <= 50 KB)
                val rResize = SkillPreRouter.route("resize photo to 300x300 under 50kb", FileKind.IMAGE) as RoutingResult.Dispatch
                val resOut = dispatcher.dispatch(rResize)
                assertTrue("Resize failed on ${photo.name}: ${resOut.result}", resOut.result is SkillExecutionResult.Success)
                val resData = (resOut.result as SkillExecutionResult.Success<*>).data as ImageSkillOutput
                assertEquals("Resize width for ${photo.name}", 300, resData.afterBitmap.width)
                assertEquals("Resize height for ${photo.name}", 300, resData.afterBitmap.height)
                val rJpeg = CanvasTransformTool.compressJpegBinarySearch(resData.afterBitmap, targetMaxKb = 50)
                assertTrue("Resize KB budget exceeded for ${photo.name}: ${rJpeg.sizeKb} KB", rJpeg.sizeKb <= 50.0)
                resData.beforePreviewBitmap.recycle()
                resData.afterBitmap.recycle()

                // 3. Garment Recolor (valid output image dimensions)
                val rRecolor = SkillPreRouter.route("change shirt to maroon", FileKind.IMAGE) as RoutingResult.Dispatch
                val recOut = dispatcher.dispatch(rRecolor)
                assertTrue("Recolor failed on ${photo.name}: ${recOut.result}", recOut.result is SkillExecutionResult.Success)
                val recData = (recOut.result as SkillExecutionResult.Success<*>).data as ImageSkillOutput
                assertTrue("Recolor width > 0 for ${photo.name}", recData.afterBitmap.width > 0)
                assertTrue("Recolor height > 0 for ${photo.name}", recData.afterBitmap.height > 0)
                recData.beforePreviewBitmap.recycle()
                recData.afterBitmap.recycle()

                // Original file must stay completely untouched.
                assertEquals("Original file mutated for ${photo.name}", hashBefore, sha256(photo))
            }
        } finally {
            segmenter.close()
        }
    }
}
