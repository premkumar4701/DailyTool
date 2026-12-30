package io.github.premkumar4701.dailytool.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.EmptyState
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioUiState

sealed interface AppRoute {
    data object Chat : AppRoute
    data object Settings : AppRoute
    data object Setup : AppRoute
}

/**
 * Single-Activity navigation host starting directly on [AppRoute.Chat].
 * Setup is reachable only from Settings (in-chat missing-model prompts use `ModelSetupCard`).
 */
@Composable
fun AppShell(
    uiState: StudioUiState,
    onEvent: (StudioEvent) -> Unit,
    isDarkTheme: Boolean = false,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onToggleTheme: () -> Unit = {},
    onThemeModeChange: (ThemeMode) -> Unit = {},
    modifier: Modifier = Modifier,
    debugOverflowItems: @Composable ((dismissMenu: () -> Unit) -> Unit)? = null,
) {
    val backStack = remember { mutableStateListOf<AppRoute>(AppRoute.Chat) }
    val currentRoute = backStack.last()

    fun navigateTo(route: AppRoute) {
        if (backStack.lastOrNull() != route) {
            backStack.add(route)
        }
    }

    fun navigateBack() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    BackHandler(enabled = backStack.size > 1) {
        navigateBack()
    }

    AnimatedContent(
        targetState = currentRoute,
        transitionSpec = {
            val isPush = targetState != AppRoute.Chat
            if (isPush) {
                (slideInHorizontally { it / 6 } + fadeIn()) togetherWith
                    (slideOutHorizontally { -it / 12 } + fadeOut())
            } else {
                (slideInHorizontally { -it / 12 } + fadeIn()) togetherWith
                    (slideOutHorizontally { it / 6 } + fadeOut())
            }
        },
        modifier = modifier.fillMaxSize(),
        label = "app_route_transition",
    ) { route ->
        when (route) {
            AppRoute.Chat -> ChatScreen(
                uiState = uiState,
                onEvent = onEvent,
                onOpenSettings = { navigateTo(AppRoute.Settings) },
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                debugOverflowItems = debugOverflowItems,
            )
            AppRoute.Settings -> SettingsPlaceholderScreen(
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                onBack = ::navigateBack,
                onOpenModelSetup = { navigateTo(AppRoute.Setup) },
            )
            AppRoute.Setup -> SetupPlaceholderScreen(
                onBack = ::navigateBack,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPlaceholderScreen(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onBack: () -> Unit,
    onOpenModelSetup: () -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    val themeOptions = listOf(
        ThemeMode.SYSTEM to R.string.settings_theme_system,
        ThemeMode.LIGHT to R.string.settings_theme_light,
        ThemeMode.DARK to R.string.settings_theme_dark,
    )
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.route_settings_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(spacing.minTouchTarget),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.nav_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.lg, vertical = spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.settings_theme_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    themeOptions.forEachIndexed { index, (mode, labelRes) ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = themeOptions.size,
                            ),
                            onClick = { onThemeModeChange(mode) },
                            selected = themeMode == mode,
                            label = { Text(text = stringResource(labelRes)) },
                        )
                    }
                }
            }
            HorizontalDivider()
            ListItem(
                headlineContent = { Text(text = stringResource(R.string.settings_model_title)) },
                supportingContent = { Text(text = stringResource(R.string.settings_model_subtitle)) },
                modifier = Modifier.clickable(onClick = onOpenModelSetup),
            )
            HorizontalDivider()
            ListItem(
                headlineContent = { Text(text = stringResource(R.string.settings_privacy_title)) },
                supportingContent = { Text(text = stringResource(R.string.settings_privacy_subtitle)) },
            )
            HorizontalDivider()
            ListItem(
                headlineContent = { Text(text = stringResource(R.string.settings_licenses_title)) },
                supportingContent = { Text(text = stringResource(R.string.settings_licenses_subtitle)) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupPlaceholderScreen(
    onBack: () -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.route_setup_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(spacing.minTouchTarget),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.nav_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        EmptyState(
            title = stringResource(R.string.route_setup_title),
            message = stringResource(R.string.route_setup_placeholder),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        )
    }
}
