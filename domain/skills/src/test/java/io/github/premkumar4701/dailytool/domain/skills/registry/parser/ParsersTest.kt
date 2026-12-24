package io.github.premkumar4701.dailytool.domain.skills.registry.parser

import io.github.premkumar4701.dailytool.domain.skills.registry.model.AspectRatio
import io.github.premkumar4701.dailytool.domain.skills.registry.model.LengthUnit
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PixelSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsersTest {

    @Test
    fun `dimension parser converts px, mm, cm, inch, and aspect ratios`() {
        assertEquals(
            DimensionParseResult.Size(PixelSize(120, 120, LengthUnit.PX, LengthUnit.PX, 300.0)),
            DimensionParser.parse("120x120")
        )
        assertEquals(
            DimensionParseResult.Size(PixelSize(120, 120, LengthUnit.PX, LengthUnit.PX, 300.0)),
            DimensionParser.parse("120 x 120 px")
        )
        assertEquals(
            DimensionParseResult.Size(PixelSize(600, 600, LengthUnit.IN, LengthUnit.IN, 300.0)),
            DimensionParser.parse("2x2 inch")
        )
        assertEquals(
            DimensionParseResult.Size(PixelSize(413, 531, LengthUnit.MM, LengthUnit.MM, 300.0)),
            DimensionParser.parse("35x45mm")
        )
        assertEquals(
            DimensionParseResult.Size(PixelSize(531, 413, LengthUnit.CM, LengthUnit.CM, 300.0)),
            DimensionParser.parse("4.5cm x 3.5cm")
        )
        assertEquals(
            DimensionParseResult.Ratio(AspectRatio(1, 1)),
            DimensionParser.parse("1:1")
        )
        assertEquals(
            DimensionParseResult.Ratio(AspectRatio(3, 5)),
            DimensionParser.parse("3:5")
        )
    }

    @Test
    fun `dimension parser reports unitless single number as ambiguous`() {
        val result = DimensionParser.parse("make it 50")
        assertTrue("Expected Ambiguous but got $result", result is DimensionParseResult.Ambiguous)
    }

    @Test
    fun `dimension parser rejects invalid inputs`() {
        assertTrue(DimensionParser.parse("") is DimensionParseResult.Invalid)
        assertTrue(DimensionParser.parse("0x100") is DimensionParseResult.Invalid)
        assertTrue(DimensionParser.parse("0:5") is DimensionParseResult.Invalid)
        assertTrue(DimensionParser.parse("120x120", dpi = 0.0) is DimensionParseResult.Invalid)
    }

    @Test
    fun `file size parser handles caps, ranges, and from-to reductions`() {
        assertEquals(FileSizeParseResult.Max(maxKb = 50), FileSizeParser.parse("under 50kb"))
        assertEquals(FileSizeParseResult.Max(maxKb = 1024), FileSizeParser.parse("max 1 MB"))
        assertEquals(FileSizeParseResult.Max(maxKb = 30), FileSizeParser.parse("less than 30k"))
        assertEquals(
            FileSizeParseResult.Range(minKb = 20, maxKb = 50),
            FileSizeParser.parse("between 20 and 50 KB")
        )
        assertEquals(
            FileSizeParseResult.Max(maxKb = 100, fromKb = 2048),
            FileSizeParser.parse("from 2MB to 100KB")
        )
    }

    @Test
    fun `file size parser reports unitless number as ambiguous without guessing`() {
        val result = FileSizeParser.parse("make it 50")
        assertTrue("Expected Ambiguous but got $result", result is FileSizeParseResult.Ambiguous)
    }

    @Test
    fun `file size parser rejects empty or non-positive inputs`() {
        assertTrue(FileSizeParser.parse("") is FileSizeParseResult.Invalid)
        assertTrue(FileSizeParser.parse("under 0kb") is FileSizeParseResult.Invalid)
        assertTrue(FileSizeParser.parse("shrink photo") is FileSizeParseResult.Invalid)
    }
}
