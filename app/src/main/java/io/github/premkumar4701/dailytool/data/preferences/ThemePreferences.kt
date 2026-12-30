package io.github.premkumar4701.dailytool.data.preferences

import android.content.Context
import android.content.SharedPreferences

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
