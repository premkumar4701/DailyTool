package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.PrivacyBadge
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTopBar(
    isDarkTheme: Boolean,
    menuExpanded: Boolean,
    onToggleTheme: () -> Unit,
    onMenuExpandedChange: (Boolean) -> Unit,
    onNewChatClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    debugOverflowItems: @Composable ((dismissMenu: () -> Unit) -> Unit)? = null,
) {
    val spacing = DailyToolTheme.spacing
    TopAppBar(
        modifier = modifier,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                )
                PrivacyBadge(compact = true)
            }
        },
        actions = {
            IconButton(
                onClick = onToggleTheme,
                modifier = Modifier.size(spacing.minTouchTarget),
            ) {
                Icon(
                    painter = painterResource(
                        if (isDarkTheme) R.drawable.ic_theme_light else R.drawable.ic_theme_dark
                    ),
                    contentDescription = stringResource(
                        if (isDarkTheme) {
                            R.string.theme_switch_to_light_cd
                        } else {
                            R.string.theme_switch_to_dark_cd
                        }
                    ),
                )
            }
            Box {
                IconButton(
                    onClick = { onMenuExpandedChange(true) },
                    modifier = Modifier.size(spacing.minTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chat_more),
                        contentDescription = stringResource(R.string.menu_more_cd),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { onMenuExpandedChange(false) },
                ) {
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.menu_new_chat)) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onNewChatClick()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.menu_settings)) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onSettingsClick()
                        },
                    )
                    if (debugOverflowItems != null) {
                        HorizontalDivider()
                        debugOverflowItems { onMenuExpandedChange(false) }
                    }
                }
            }
        },
    )
}

@Preview(name = "ChatTopBar - Light", showBackground = true)
@Preview(name = "ChatTopBar - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ChatTopBarPreview() {
    DailyToolTheme {
        ChatTopBar(
            isDarkTheme = false,
            menuExpanded = false,
            onToggleTheme = {},
            onMenuExpandedChange = {},
            onNewChatClick = {},
            onSettingsClick = {},
        )
    }
}
