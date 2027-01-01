package io.github.premkumar4701.dailytool.core.designsystem.gallery

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import io.github.premkumar4701.dailytool.core.designsystem.R
import io.github.premkumar4701.dailytool.core.designsystem.component.ActionChipItem
import io.github.premkumar4701.dailytool.core.designsystem.component.ActionChipRow
import io.github.premkumar4701.dailytool.core.designsystem.component.EmptyState
import io.github.premkumar4701.dailytool.core.designsystem.component.NoticeBanner
import io.github.premkumar4701.dailytool.core.designsystem.component.PrivacyBadge
import io.github.premkumar4701.dailytool.core.designsystem.component.ProgressCard
import io.github.premkumar4701.dailytool.core.designsystem.component.ResultCardShell
import io.github.premkumar4701.dailytool.core.designsystem.component.WarningBanner
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

/**
 * Debug-only component gallery for verifying every shared design-system component
 * across light/dark and optional dynamic color themes.
 * Physically excluded from release builds via the `src/debug/` source set.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComponentGalleryScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialDarkTheme: Boolean = isSystemInDarkTheme(),
) {
    var darkTheme by remember(initialDarkTheme) { mutableStateOf(initialDarkTheme) }
    var dynamicColor by remember { mutableStateOf(false) }
    var lastAction by remember { mutableStateOf<String?>(null) }

    val chips = listOf(
        ActionChipItem("passport", stringResource(R.string.ds_gallery_chip_passport)),
        ActionChipItem("compress", stringResource(R.string.ds_gallery_chip_compress)),
        ActionChipItem("summarize", stringResource(R.string.ds_gallery_chip_summarize)),
        ActionChipItem("search", stringResource(R.string.ds_gallery_chip_search)),
    )
    val acceptLabel = stringResource(R.string.ds_gallery_result_accept)
    val exportLabel = stringResource(R.string.ds_gallery_result_export)
    val cancelLabel = stringResource(R.string.ds_cancel)
    val chooseLabel = stringResource(R.string.ds_gallery_empty_action)

    DailyToolTheme(darkTheme = darkTheme, dynamicColor = dynamicColor) {
        val spacing = DailyToolTheme.spacing
        Scaffold(
            modifier = modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text(text = stringResource(R.string.ds_gallery_title)) },
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(spacing.minTouchTarget),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.ds_gallery_back_cd),
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                if (lastAction != null) {
                    NoticeBanner(
                        message = stringResource(R.string.ds_gallery_last_action, lastAction.orEmpty()),
                    )
                }

                SectionHeading(stringResource(R.string.ds_gallery_theme_section))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.ds_gallery_dark_mode),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Switch(checked = darkTheme, onCheckedChange = { darkTheme = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.ds_gallery_dynamic_color),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Switch(checked = dynamicColor, onCheckedChange = { dynamicColor = it })
                }

                HorizontalDivider()
                SectionHeading(stringResource(R.string.ds_gallery_privacy_section))
                PrivacyBadge()

                HorizontalDivider()
                SectionHeading(stringResource(R.string.ds_gallery_chips_section))
                ActionChipRow(
                    chips = chips,
                    onChipClick = { lastAction = it.label },
                )

                HorizontalDivider()
                SectionHeading(stringResource(R.string.ds_gallery_banners_section))
                WarningBanner(
                    message = stringResource(R.string.ds_gallery_warning_sample),
                    actionLabel = stringResource(R.string.ds_dismiss),
                    onActionClick = { lastAction = "dismiss" },
                )
                NoticeBanner(message = stringResource(R.string.ds_gallery_notice_sample))
                NoticeBanner(message = stringResource(R.string.ds_gallery_notice_ai_sample))

                HorizontalDivider()
                SectionHeading(stringResource(R.string.ds_gallery_result_section))
                ResultCardShell(
                    title = stringResource(R.string.ds_gallery_result_title),
                    subtitle = stringResource(R.string.ds_gallery_result_subtitle),
                    banners = {
                        NoticeBanner(message = stringResource(R.string.ds_gallery_preview_notice))
                        WarningBanner(message = stringResource(R.string.ds_gallery_preview_warning))
                    },
                    actions = {
                        OutlinedButton(onClick = { lastAction = exportLabel }) {
                            Text(text = exportLabel)
                        }
                        Button(
                            onClick = { lastAction = acceptLabel },
                            modifier = Modifier.padding(start = spacing.sm),
                        ) {
                            Text(text = acceptLabel)
                        }
                    },
                ) {
                    Text(
                        text = stringResource(R.string.ds_gallery_result_body),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                HorizontalDivider()
                SectionHeading(stringResource(R.string.ds_gallery_progress_section))
                ProgressCard(
                    title = stringResource(R.string.ds_gallery_progress_title),
                    detail = stringResource(R.string.ds_gallery_progress_detail),
                    progress = 0.65f,
                    cancellable = true,
                    onCancel = { lastAction = cancelLabel },
                )
                ProgressCard(
                    title = stringResource(R.string.ds_gallery_progress_indeterminate_title),
                    detail = stringResource(R.string.ds_gallery_progress_indeterminate_detail),
                    progress = null,
                    cancellable = true,
                    onCancel = { lastAction = cancelLabel },
                )

                HorizontalDivider()
                SectionHeading(stringResource(R.string.ds_gallery_empty_section))
                EmptyState(
                    title = stringResource(R.string.ds_gallery_empty_title),
                    message = stringResource(R.string.ds_gallery_empty_message),
                    actionLabel = chooseLabel,
                    onActionClick = { lastAction = chooseLabel },
                )
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Preview(name = "Gallery - Light", showBackground = true, heightDp = 1200)
@Preview(name = "Gallery - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, heightDp = 1200)
@Composable
private fun ComponentGalleryPreview() {
    ComponentGalleryScreen(onBack = {})
}
