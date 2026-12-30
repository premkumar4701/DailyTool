package io.github.premkumar4701.dailytool.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.EmptyState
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
                debugOverflowItems = debugOverflowItems,
            )
            AppRoute.Settings -> SettingsPlaceholderScreen(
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
    onBack: () -> Unit,
    onOpenModelSetup: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.route_settings_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(text = stringResource(R.string.nav_back))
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
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.route_setup_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(text = stringResource(R.string.nav_back))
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
