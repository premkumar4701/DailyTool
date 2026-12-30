package io.github.premkumar4701.dailytool.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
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

enum class StudioEntryKind {
    PHOTO,
    DOCUMENT,
}

sealed interface AppRoute {
    data object Home : AppRoute
    data object Setup : AppRoute
    data class Studio(val initialKind: StudioEntryKind) : AppRoute
    data object Settings : AppRoute
}

/**
 * Single-Activity navigation skeleton for DailyTool supporting Home, Setup, Studio,
 * and Settings with predictive-back handling and edge-to-edge layout.
 */
@Composable
fun AppShell(
    modifier: Modifier = Modifier,
    homeDebugFooter: @Composable ((navigateTo: (AppRoute) -> Unit) -> Unit)? = null,
) {
    val backStack = remember { mutableStateListOf<AppRoute>(AppRoute.Home) }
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
            val isPush = targetState != AppRoute.Home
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
            AppRoute.Home -> HomeScreen(
                onEditPhotoClick = { navigateTo(AppRoute.Studio(StudioEntryKind.PHOTO)) },
                onWorkWithDocumentClick = { navigateTo(AppRoute.Studio(StudioEntryKind.DOCUMENT)) },
                onSettingsClick = { navigateTo(AppRoute.Settings) },
                debugFooter = homeDebugFooter?.let { footer ->
                    { footer(::navigateTo) }
                },
            )
            AppRoute.Setup -> PlaceholderRouteScreen(
                title = stringResource(R.string.route_setup_title),
                message = stringResource(R.string.route_setup_placeholder),
                onBack = ::navigateBack,
            )
            is AppRoute.Studio -> PlaceholderRouteScreen(
                title = stringResource(
                    if (route.initialKind == StudioEntryKind.PHOTO) {
                        R.string.route_studio_photo_title
                    } else {
                        R.string.route_studio_document_title
                    }
                ),
                message = stringResource(R.string.route_studio_placeholder),
                onBack = ::navigateBack,
            )
            AppRoute.Settings -> PlaceholderRouteScreen(
                title = stringResource(R.string.route_settings_title),
                message = stringResource(R.string.route_settings_placeholder),
                onBack = ::navigateBack,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaceholderRouteScreen(
    title: String,
    message: String,
    onBack: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = title) },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(text = stringResource(R.string.nav_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        EmptyState(
            title = title,
            message = message,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        )
    }
}
