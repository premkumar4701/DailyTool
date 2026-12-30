package io.github.premkumar4701.dailytool.ui.navigation

sealed interface AppRoute {
    data object Chat : AppRoute
    data object Settings : AppRoute
    data object Setup : AppRoute
}
