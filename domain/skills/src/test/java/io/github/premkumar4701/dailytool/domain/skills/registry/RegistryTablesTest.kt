package io.github.premkumar4701.dailytool.domain.skills.registry

import io.github.premkumar4701.dailytool.domain.skills.registry.ColorLookupResult
import io.github.premkumar4701.dailytool.domain.skills.registry.model.DigitalEditPolicy
import io.github.premkumar4701.dailytool.domain.skills.registry.model.VerificationStatus
import io.github.premkumar4701.dailytool.domain.skills.registry.table.ColorTable
import io.github.premkumar4701.dailytool.domain.skills.registry.table.PassportPresetTable
import io.github.premkumar4701.dailytool.domain.skills.registry.table.UnsupportedCapabilityTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryTablesTest {

    @Test
    fun `color table resolves css basics, common shades, british variants, hinglish, and hex literals`() {
        assertEquals(ColorLookupResult.Found("#800000", "maroon"), ColorTable.resolve("maroon"))
        assertEquals(ColorLookupResult.Found("#000080", "navy"), ColorTable.resolve("Navy"))
        assertEquals(ColorLookupResult.Found("#000080", "navy blue"), ColorTable.resolve("  navy   blue "))
        assertEquals(ColorLookupResult.Found("#ADD8E6", "light blue"), ColorTable.resolve("light blue"))
        assertEquals(ColorLookupResult.Found("#D3D3D3", "light gray"), ColorTable.resolve("light gray"))
        assertEquals(ColorLookupResult.Found("#D3D3D3", "light grey"), ColorTable.resolve("light grey"))
        assertEquals(ColorLookupResult.Found("#006400", "dark green"), ColorTable.resolve("dark green"))
        assertEquals(ColorLookupResult.Found("#228B22", "forest green"), ColorTable.resolve("forest green"))
        assertEquals(ColorLookupResult.Found("#DC143C", "crimson red"), ColorTable.resolve("crimson red"))
        assertEquals(ColorLookupResult.Found("#36454F", "charcoal gray"), ColorTable.resolve("charcoal gray"))
        assertEquals(ColorLookupResult.Found("#FFFFFF", "white"), ColorTable.resolve("white"))
        assertEquals(ColorLookupResult.Found("#000000", "black"), ColorTable.resolve("black"))
        assertEquals(ColorLookupResult.Found("#FFFFFF", "safed"), ColorTable.resolve("safed"))
        assertEquals(ColorLookupResult.Found("#ADD8E6", "halka neela"), ColorTable.resolve("halka neela"))

        assertEquals(ColorLookupResult.Found("#1E3A8A", "#1E3A8A"), ColorTable.resolve("#1e3a8a"))
        assertEquals(ColorLookupResult.Found("#1E3A8A", "#1E3A8A"), ColorTable.resolve("1e3a8a"))
        assertEquals(ColorLookupResult.Found("#FFFFFF", "#FFFFFF"), ColorTable.resolve("#fff"))
        assertEquals(ColorLookupResult.Found("#FF0000", "#FF0000"), ColorTable.resolve("#f00"))
    }

    @Test
    fun `color table rejects unknown and non-solid color strings without guessing`() {
        val rejected = listOf(
            "",
            "   ",
            "transparent",
            "clear",
            "none",
            "blurred",
            "blur",
            "unicorn sparkle",
            "blurry blue",
            "#12345",
            "#GGGGGG",
            "notacolor"
        )
        for (input in rejected) {
            val result = ColorTable.resolve(input)
            assertTrue("Expected Unknown for '$input' but got $result", result is ColorLookupResult.Unknown)
            assertFalse(ColorTable.isKnown(input))
        }
    }

    @Test
    fun `passport presets cover US, India, UK, and Schengen EU with sources and notes`() {
        assertEquals(listOf("us", "india", "uk", "schengen_eu"), PassportPresetTable.ALL_IDS)

        for (preset in PassportPresetTable.ALL) {
            assertTrue("Missing source URL for ${preset.id}", preset.sourceUrls.isNotEmpty())
            assertTrue("Missing notes for ${preset.id}", preset.notes.isNotBlank())
            assertTrue("Invalid pixel width for ${preset.id}", preset.targetWidthPx > 0)
            assertTrue("Invalid pixel height for ${preset.id}", preset.targetHeightPx > 0)
            assertTrue(
                "Preset defaultBackgroundHex must resolve for ${preset.id}",
                ColorTable.isKnown(preset.defaultBackgroundHex)
            )
            assertTrue(
                "Alias lookup failed for ${preset.id}",
                PassportPresetTable.findByIdOrAlias(preset.id) == preset
            )
        }

        assertEquals(600, PassportPresetTable.US.targetWidthPx)
        assertEquals(600, PassportPresetTable.US.targetHeightPx)
        assertEquals(240, PassportPresetTable.US.maxFileSizeKb)
        assertEquals(DigitalEditPolicy.PROHIBITED, PassportPresetTable.US.allowsDigitalBackgroundReplacement)
        assertTrue(PassportPresetTable.US.headHeightRange.isVerified)
        assertEquals(0.50f, PassportPresetTable.US.headHeightRange.minFraction, 0.001f)
        assertEquals(0.69f, PassportPresetTable.US.headHeightRange.maxFraction, 0.001f)

        assertEquals(630, PassportPresetTable.INDIA.targetWidthPx)
        assertEquals(810, PassportPresetTable.INDIA.targetHeightPx)
        assertEquals(VerificationStatus.UNVERIFIED, PassportPresetTable.INDIA.dimensionVerificationStatus)
        assertEquals(VerificationStatus.UNVERIFIED, PassportPresetTable.INDIA.fileSizeVerificationStatus)
        assertEquals(DigitalEditPolicy.UNVERIFIED, PassportPresetTable.INDIA.allowsDigitalBackgroundReplacement)
        assertFalse(PassportPresetTable.INDIA.headHeightRange.isVerified)
        assertEquals(0.50f, PassportPresetTable.INDIA.headHeightRange.minFraction, 0.001f)
        assertEquals(0.69f, PassportPresetTable.INDIA.headHeightRange.maxFraction, 0.001f)
        assertTrue(PassportPresetTable.INDIA.notes.contains("cgitoronto.gov.in"))
        assertTrue(PassportPresetTable.INDIA.notes.contains("Indian Visa Online"))

        assertEquals(600, PassportPresetTable.UK.targetWidthPx)
        assertEquals(750, PassportPresetTable.UK.targetHeightPx)
        assertEquals(50, PassportPresetTable.UK.minFileSizeKb)
        assertEquals(10_240, PassportPresetTable.UK.maxFileSizeKb)
        assertEquals(DigitalEditPolicy.PROHIBITED, PassportPresetTable.UK.allowsDigitalBackgroundReplacement)
        assertFalse(PassportPresetTable.UK.headHeightRange.isVerified)

        assertEquals(35.0, PassportPresetTable.SCHENGEN_EU.physicalWidthMm, 0.01)
        assertEquals(45.0, PassportPresetTable.SCHENGEN_EU.physicalHeightMm, 0.01)
        assertEquals(VerificationStatus.UNVERIFIED, PassportPresetTable.SCHENGEN_EU.dimensionVerificationStatus)
        assertEquals(VerificationStatus.UNVERIFIED, PassportPresetTable.SCHENGEN_EU.fileSizeVerificationStatus)
        assertFalse(PassportPresetTable.SCHENGEN_EU.headHeightRange.isVerified)

        assertEquals(PassportPresetTable.US, PassportPresetTable.findByIdOrAlias("US Visa"))
        assertEquals(PassportPresetTable.INDIA, PassportPresetTable.findByIdOrAlias("passport seva"))
        assertEquals(PassportPresetTable.UK, PassportPresetTable.findByIdOrAlias("british"))
        assertEquals(PassportPresetTable.SCHENGEN_EU, PassportPresetTable.findByIdOrAlias("eu visa"))
        assertNull(PassportPresetTable.findByIdOrAlias("atlantis"))
    }

    @Test
    fun `unsupported capability table has unique ids, messages, alternatives, and all Spike 5c entries`() {
        val entries = UnsupportedCapabilityTable.ALL
        val ids = entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)

        val requiredIds = listOf(
            "translate",
            "email_send",
            "zip_compress",
            "transparent_background",
            "blurred_or_scene_background",
            "amount_range_search"
        )
        for (id in requiredIds) {
            val entry = UnsupportedCapabilityTable.findById(id)
            assertNotNull("Missing required unsupported capability '$id'", entry)
            assertTrue(entry!!.userMessage.isNotBlank())
            assertTrue(entry.supportedAlternatives.isNotEmpty())
        }
    }
}
