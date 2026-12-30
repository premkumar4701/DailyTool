package io.github.premkumar4701.dailytool.core.designsystem.component

import android.content.res.Configuration
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.core.designsystem.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

@Immutable
data class ActionChipItem(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
    val selected: Boolean = false,
)

/**
 * Horizontally scrollable row of suggested actions or clarification options
 * with 48dp minimum touch targets. When a chip is [ActionChipItem.selected] and disabled,
 * it remains visually highlighted to reflect the answered state.
 */
@Composable
fun ActionChipRow(
    chips: List<ActionChipItem>,
    onChipClick: (ActionChipItem) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 0.dp),
) {
    val spacing = DailyToolTheme.spacing
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        for (chip in chips) {
            val colors = if (chip.selected) {
                AssistChipDefaults.assistChipColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    labelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    disabledContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    disabledLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            } else {
                AssistChipDefaults.assistChipColors()
            }
            AssistChip(
                onClick = { onChipClick(chip) },
                enabled = chip.enabled,
                colors = colors,
                modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                shape = MaterialTheme.shapes.small,
                label = {
                    Text(
                        text = chip.label,
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
            )
        }
    }
}

@Preview(name = "ActionChipRow - Light", showBackground = true)
@Preview(name = "ActionChipRow - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ActionChipRowPreview() {
    val sample = listOf(
        ActionChipItem("1", stringResource(R.string.ds_privacy_badge)),
        ActionChipItem("2", stringResource(R.string.ds_cancel)),
    )
    DailyToolTheme {
        Surface {
            ActionChipRow(
                chips = sample,
                onChipClick = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
