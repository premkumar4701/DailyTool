package io.github.premkumar4701.dailytool.engine.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import java.io.File
import java.io.FileOutputStream

/**
 * Generates a deterministic 12 MP (`4000x3000`) synthetic JPEG fixture in `cacheDir`
 * so the Spike 3 latency benchmark can run even without a 12 MP gallery image on device.
 */
object SyntheticPortraitGenerator {

    private const val WIDTH_PX = 4000
    private const val HEIGHT_PX = 3000
    private const val FILE_NAME = "spike3_benchmark_12mp.jpg"

    fun ensure12MpTestJpeg(context: Context): File {
        val outFile = File(context.cacheDir, FILE_NAME)
        if (outFile.exists() && outFile.length() > 100_000L) {
            return outFile
        }

        val bitmap = Bitmap.createBitmap(WIDTH_PX, HEIGHT_PX, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, WIDTH_PX.toFloat(), HEIGHT_PX.toFloat(),
                    Color.rgb(65, 92, 128), Color.rgb(180, 198, 214),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, WIDTH_PX.toFloat(), HEIGHT_PX.toFloat(), bgPaint)

            // Simple foreground torso + head shape for visual inspection on synthetic runs.
            val shirtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(32, 54, 92) }
            canvas.drawOval(RectF(1100f, 1750f, 2900f, 3400f), shirtPaint)

            val skinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(224, 176, 146) }
            canvas.drawOval(RectF(1520f, 650f, 2480f, 1850f), skinPaint)

            val hairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(34, 28, 26) }
            canvas.drawArc(RectF(1490f, 560f, 2510f, 1420f), 180f, 180f, true, hairPaint)

            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
        } finally {
            bitmap.recycle()
        }
        return outFile
    }
}
