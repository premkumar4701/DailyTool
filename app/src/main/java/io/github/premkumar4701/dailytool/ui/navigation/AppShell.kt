package io.github.premkumar4701.dailytool.ui.navigation

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.data.preferences.ThemeMode
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioUiState
import io.github.premkumar4701.dailytool.ui.chat.ChatRoute
import io.github.premkumar4701.dailytool.ui.settings.SettingsScreen
import io.github.premkumar4701.dailytool.ui.setup.SetupScreen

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
    var routeStack by rememberSaveable { mutableStateOf(listOf(ROUTE_CHAT)) }
    val currentRoute = routeStack.lastOrNull().toAppRoute()

    fun navigateTo(route: AppRoute) {
        val key = route.toKey()
        if (routeStack.lastOrNull() != key) {
            routeStack = routeStack + key
        }
    }

    fun navigateBack() {
        if (routeStack.size > 1) {
            routeStack = routeStack.dropLast(1)
        }
    }

    BackHandler(enabled = routeStack.size > 1) {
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
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        label = "app_route_transition",
    ) { route ->
        when (route) {
            AppRoute.Chat -> ChatRoute(
                uiState = uiState,
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onOpenSettings = { navigateTo(AppRoute.Settings) },
                onEvent = onEvent,
                debugOverflowItems = debugOverflowItems,
            )
            AppRoute.Settings -> SettingsScreen(
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                onBack = ::navigateBack,
                onOpenModelSetup = { navigateTo(AppRoute.Setup) },
            )
            AppRoute.Setup -> SetupScreen(
                onBack = ::navigateBack,
            )
        }
    }
}

private const val ROUTE_CHAT = "chat"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_SETUP = "setup"

private fun AppRoute.toKey(): String = when (this) {
    AppRoute.Chat -> ROUTE_CHAT
    AppRoute.Settings -> ROUTE_SETTINGS
    AppRoute.Setup -> ROUTE_SETUP
}

private fun String?.toAppRoute(): AppRoute = when (this) {
    ROUTE_SETTINGS -> AppRoute.Settings
    ROUTE_SETUP -> AppRoute.Setup
    else -> AppRoute.Chat
}

@Preview(name = "AppShell - Light", showBackground = true)
@Preview(name = "AppShell - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun AppShellPreview() {
    DailyToolTheme {
        AppShell(
            uiState = StudioUiState(),
            onEvent = {},
        )
    }
}
