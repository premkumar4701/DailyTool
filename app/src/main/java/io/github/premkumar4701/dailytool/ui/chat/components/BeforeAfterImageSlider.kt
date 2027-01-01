package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import kotlin.math.roundToInt

/**
 * Stateless before/after comparison viewer supporting both horizontal drag and tap-to-toggle.
 * Labels ("Before" / "After") accompany both sides so state is never conveyed by position/color alone.
 */
@Composable
fun BeforeAfterImageSlider(
    beforeBitmap: Bitmap?,
    afterBitmap: Bitmap?,
    splitFraction: Float,
    onSplitFractionChange: (Float) -> Unit,
    onToggleClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clamped = splitFraction.coerceIn(0f, 1f)
    val latestOnSplitChange by rememberUpdatedState(onSplitFractionChange)
    val density = LocalDensity.current
    val sliderCd = stringResource(R.string.card_image_slider_cd)
    val beforeLabel = stringResource(R.string.card_image_before_label)
    val afterLabel = stringResource(R.string.card_image_after_label)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics { contentDescription = sliderCd }
            .clickable(role = Role.Button, onClick = onToggleClick)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        latestOnSplitChange((startOffset.x / width).coerceIn(0f, 1f))
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        latestOnSplitChange((change.position.x / width).coerceIn(0f, 1f))
                    },
                )
            },
    ) {
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val splitX = (widthPx * clamped).roundToInt()
        val handleSizePx = with(density) { 48.dp.roundToPx() }
        val handleOffsetX = (splitX - handleSizePx / 2).coerceIn(0, (widthPx.roundToInt() - handleSizePx).coerceAtLeast(0))
        val dividerWidthPx = with(density) { 2.dp.roundToPx() }.coerceAtLeast(1)
        val dividerOffsetX = (splitX - dividerWidthPx / 2).coerceIn(0, (widthPx.roundToInt() - dividerWidthPx).coerceAtLeast(0))

        if (afterBitmap != null && !afterBitmap.isRecycled) {
            Image(
                bitmap = afterBitmap.asImageBitmap(),
                contentDescription = afterLabel,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (beforeBitmap != null && !beforeBitmap.isRecycled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        clipRect(right = size.width * clamped) {
                            this@drawWithContent.drawContent()
                        }
                    },
            ) {
                Image(
                    bitmap = beforeBitmap.asImageBitmap(),
                    contentDescription = beforeLabel,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Divider line + 48dp accessible drag handle (clamped inside bounds so never clipped)
        if (beforeBitmap != null && afterBitmap != null) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(dividerOffsetX, 0) }
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface),
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset(handleOffsetX, 0) }
                    .size(48.dp)
                    .padding(10.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "↔",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // Text badges on both corners
        if (clamped > 0.12f && beforeBitmap != null) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
            ) {
                Text(
                    text = beforeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        if (clamped < 0.88f && afterBitmap != null) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                Text(
                    text = afterLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Preview(name = "BeforeAfterImageSlider - Light", showBackground = true)
@Preview(name = "BeforeAfterImageSlider - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun BeforeAfterImageSliderPreview() {
    DailyToolTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            BeforeAfterImageSlider(
                beforeBitmap = null,
                afterBitmap = null,
                splitFraction = 0.5f,
                onSplitFractionChange = {},
                onToggleClick = {},
            )
        }
    }
}
