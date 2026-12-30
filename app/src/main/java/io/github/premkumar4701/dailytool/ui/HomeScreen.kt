package io.github.premkumar4701.dailytool.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.PrivacyBadge
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

/**
 * Final Home screen for DailyTool:
 * - Privacy badge ("Works offline, no internet permission")
 * - Two large primary actions ("Edit a photo", "Work with a document")
 * - Settings entry in the top app bar
 * - Optional debug-only footer slot (empty in release builds)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onEditPhotoClick: () -> Unit,
    onWorkWithDocumentClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    debugFooter: @Composable (() -> Unit)? = null,
) {
    val spacing = DailyToolTheme.spacing
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                actions = {
                    IconButton(
                        onClick = onSettingsClick,
                        modifier = Modifier.size(spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_home_settings),
                            contentDescription = stringResource(R.string.home_settings_cd),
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
                .padding(horizontal = spacing.lg, vertical = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.lg),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                PrivacyBadge()
                Spacer(modifier = Modifier.height(spacing.xs))
                Text(
                    text = stringResource(R.string.home_headline),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.home_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                HomePrimaryActionCard(
                    title = stringResource(R.string.home_action_photo_title),
                    subtitle = stringResource(R.string.home_action_photo_subtitle),
                    iconRes = R.drawable.ic_home_photo,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = onEditPhotoClick,
                )
                HomePrimaryActionCard(
                    title = stringResource(R.string.home_action_document_title),
                    subtitle = stringResource(R.string.home_action_document_subtitle),
                    iconRes = R.drawable.ic_home_document,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    onClick = onWorkWithDocumentClick,
                )
            }

            if (debugFooter != null) {
                Spacer(modifier = Modifier.height(spacing.sm))
                debugFooter()
            }
        }
    }
}

@Composable
private fun HomePrimaryActionCard(
    title: String,
    subtitle: String,
    iconRes: Int,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    ElevatedCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 124.dp)
            .semantics { role = Role.Button },
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.elevatedCardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.xl),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.lg),
        ) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = contentColor.copy(alpha = 0.12f),
                modifier = Modifier.size(56.dp),
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier
                        .padding(spacing.md)
                        .size(28.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = contentColor,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.85f),
                )
            }
        }
    }
}

@Preview(name = "HomeScreen - Light", showBackground = true)
@Preview(name = "HomeScreen - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun HomeScreenPreview() {
    DailyToolTheme {
        HomeScreen(
            onEditPhotoClick = {},
            onWorkWithDocumentClick = {},
            onSettingsClick = {},
        )
    }
}
