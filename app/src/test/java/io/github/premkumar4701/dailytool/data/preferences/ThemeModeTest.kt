package io.github.premkumar4701.dailytool.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {
    @Test
    fun `default storage falls back to SYSTEM`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("unknown"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromStorage("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromStorage("dark"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("system"))
    }

    @Test
    fun `resolveDarkTheme obeys explicit mode and follows system otherwise`() {
        assertTrue(ThemeMode.SYSTEM.resolveDarkTheme(systemDark = true))
        assertFalse(ThemeMode.SYSTEM.resolveDarkTheme(systemDark = false))
        assertFalse(ThemeMode.LIGHT.resolveDarkTheme(systemDark = true))
        assertTrue(ThemeMode.DARK.resolveDarkTheme(systemDark = false))
    }

    @Test
    fun `toggledFrom flips current rendered mode`() {
        assertEquals(ThemeMode.LIGHT, ThemeMode.SYSTEM.toggledFrom(currentlyDark = true))
        assertEquals(ThemeMode.DARK, ThemeMode.SYSTEM.toggledFrom(currentlyDark = false))
        assertEquals(ThemeMode.DARK, ThemeMode.LIGHT.toggledFrom(currentlyDark = false))
        assertEquals(ThemeMode.LIGHT, ThemeMode.DARK.toggledFrom(currentlyDark = true))
    }
}
