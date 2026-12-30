package io.github.premkumar4701.dailytool.ui

import android.content.Context
import android.content.SharedPreferences

enum class ThemeMode(val storageValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    fun resolveDarkTheme(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    fun toggledFrom(currentlyDark: Boolean): ThemeMode =
        if (currentlyDark) LIGHT else DARK

    companion object {
        fun fromStorage(raw: String?): ThemeMode =
            entries.firstOrNull { it.storageValue == raw } ?: SYSTEM
    }
}

/**
 * Persists the user's light/dark/system theme choice in app-private preferences.
 * App backup is disabled in the merged manifest (`android:allowBackup="false"`).
 */
class ThemePreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ThemeMode = ThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, null))

    fun save(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.storageValue).apply()
    }

    companion object {
        const val PREFS_NAME = "dailytool_preferences"
        const val KEY_THEME_MODE = "theme_mode"
    }
}
