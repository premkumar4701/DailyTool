package io.github.premkumar4701.dailytool.domain.skills.registry.table

import io.github.premkumar4701.dailytool.domain.skills.registry.model.DigitalEditPolicy
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PassportPresetSpec
import io.github.premkumar4701.dailytool.domain.skills.registry.model.VerificationStatus
import io.github.premkumar4701.dailytool.engine.image.model.HeadHeightRange

object PassportPresetTable {

    // Sources:
    // - https://travel.state.gov/content/travel/en/passports/how-apply/photos.html
    // - https://travel.state.gov/content/travel/en/us-visas/visa-information-resources/photos
    // Uses the stricter DS-160 240 KB cap (MyTravelGov online renewal accepts 54 KB–10 MB).
    val US = PassportPresetSpec(
        id = "us",
        displayName = "US Passport / Visa",
        aliases = listOf("us", "usa", "us passport", "us visa", "united states", "america", "ds-160", "ds160"),
        physicalWidthMm = 51.0,
        physicalHeightMm = 51.0,
        aspectWidth = 1,
        aspectHeight = 1,
        targetWidthPx = 600,
        targetHeightPx = 600,
        dimensionVerificationStatus = VerificationStatus.VERIFIED,
        defaultBackgroundHex = "#FFFFFF",
        allowedBackgroundDescription = "Plain white or off-white, free of shadows, patterns, or textures",
        minFileSizeKb = null,
        maxFileSizeKb = 240,
        fileSizeVerificationStatus = VerificationStatus.VERIFIED,
        headHeightNote = "50% to 69% of total height (1 to 1-3/8 in / 25 to 35 mm on print)",
        headHeightRange = HeadHeightRange.US_VERIFIED,
        allowsDigitalBackgroundReplacement = DigitalEditPolicy.PROHIBITED,
        sourceUrls = listOf(
            "https://travel.state.gov/content/travel/en/passports/how-apply/photos.html",
            "https://travel.state.gov/content/travel/en/us-visas/visa-information-resources/photos"
        ),
        notes = "DS-160 / US visa digital cap is <= 240 KB (MyTravelGov online passport renewal lists 54 KB–10 MB). " +
            "U.S. Department of State strictly prohibits digital background replacement, filters, or retouching — " +
            "take against a plain white/off-white wall."
    )

    // UNVERIFIED: cgitoronto.gov.in PDF returned a Cloudflare challenge and could not be fetched directly.
    // Conflicting official mission sources exist:
    // - https://www.cgitoronto.gov.in/docs/1626187593Photograph%20Guidance%20for%20Applicants.pdf (search snippet: 2x2 in / 51x51 mm)
    // - https://www.hciottawa.gov.in & https://www.cgivancouver.gov.in (search snippet: 2x2 in / 51x51 mm, 300 DPI)
    // - https://www.cgiauckland.gov.in & https://www.passportindia.gov.in (search snippet: ICAO 35x45 mm / 630x810 px, <= 250 KB)
    // - https://indianvisaonline.gov.in (separate square 1:1 visa spec)
    val INDIA = PassportPresetSpec(
        id = "india",
        displayName = "India Passport (UNVERIFIED — verify mission spec)",
        aliases = listOf("india", "indian", "india passport", "indian passport", "passport seva", "bharat"),
        physicalWidthMm = 35.0,
        physicalHeightMm = 45.0,
        aspectWidth = 7,
        aspectHeight = 9,
        targetWidthPx = 630,
        targetHeightPx = 810,
        dimensionVerificationStatus = VerificationStatus.UNVERIFIED,
        defaultBackgroundHex = "#FFFFFF",
        allowedBackgroundDescription = "Plain white or off-white, no shadows or patterns (verify foreground contrast rule)",
        minFileSizeKb = 10,
        maxFileSizeKb = 250,
        fileSizeVerificationStatus = VerificationStatus.UNVERIFIED,
        headHeightNote = "UNVERIFIED: CGI Toronto/Ottawa cite 70–80% on 2x2 in; CGI Auckland cites 80–85% on 35x45 mm",
        headHeightRange = HeadHeightRange.UNVERIFIED_DEFAULT,
        allowsDigitalBackgroundReplacement = DigitalEditPolicy.UNVERIFIED,
        sourceUrls = listOf(
            "https://www.cgitoronto.gov.in/docs/1626187593Photograph%20Guidance%20for%20Applicants.pdf",
            "https://www.passportindia.gov.in",
            "https://www.cgiauckland.gov.in",
            "https://indianvisaonline.gov.in"
        ),
        notes = "UNVERIFIED: cgitoronto.gov.in PDF was blocked by Cloudflare challenge during verification. " +
            "Conflicting specs exist across Indian portals: North America missions (Toronto/Ottawa/Vancouver) specify " +
            "2 x 2 in (51 x 51 mm, 300 DPI), while Passport Seva / CGI Auckland guidance specifies ICAO 35 x 45 mm (630 x 810 px), " +
            "and Indian Visa Online specifies square 1:1 (350–1000 px, 10–300 KB). " +
            "Manual check required: dimensions, DPI, KB cap, head-height %, background/white-shirt rule, and digital-edit policy."
    )

    // Source: https://www.gov.uk/photos-for-passports
    val UK = PassportPresetSpec(
        id = "uk",
        displayName = "UK Passport (GOV.UK)",
        aliases = listOf("uk", "uk passport", "uk visa", "united kingdom", "britain", "british", "england"),
        physicalWidthMm = 35.0,
        physicalHeightMm = 45.0,
        aspectWidth = 4,
        aspectHeight = 5,
        targetWidthPx = 600,
        targetHeightPx = 750,
        dimensionVerificationStatus = VerificationStatus.VERIFIED,
        defaultBackgroundHex = "#F2F2F2",
        allowedBackgroundDescription = "Plain light-coloured (cream or light grey), no patterns, textures, or shadows",
        minFileSizeKb = 50,
        maxFileSizeKb = 10_240,
        fileSizeVerificationStatus = VerificationStatus.VERIFIED,
        headHeightNote = "Digital upload: include head, shoulders, and upper body; online tool crops automatically (print equivalent 35 x 45 mm)",
        headHeightRange = HeadHeightRange.UNVERIFIED_DEFAULT,
        allowsDigitalBackgroundReplacement = DigitalEditPolicy.PROHIBITED,
        sourceUrls = listOf(
            "https://www.gov.uk/photos-for-passports"
        ),
        notes = "GOV.UK digital photo minimum is 600 x 750 px (4:5 ratio, 50 KB to 10 MB). " +
            "Physical print equivalent is 35 x 45 mm. " +
            "HM Passport Office strictly prohibits software alteration/background replacement — " +
            "and says not to crop digital uploads yourself."
    )

    // Source: https://eur-lex.europa.eu/legal-content/EN/TXT/?uri=CELEX:32009R0810 (Art. 13(4) -> ICAO Doc 9303)
    // 413x531 px is derived from 35x45 mm at 300 DPI because no EU-wide digital pixel size exists.
    val SCHENGEN_EU = PassportPresetSpec(
        id = "schengen_eu",
        displayName = "Schengen / EU Visa (ICAO Doc 9303)",
        aliases = listOf("schengen", "schengen_eu", "schengen visa", "eu", "eu visa", "europe", "european"),
        physicalWidthMm = 35.0,
        physicalHeightMm = 45.0,
        aspectWidth = 7,
        aspectHeight = 9,
        targetWidthPx = 413,
        targetHeightPx = 531,
        dimensionVerificationStatus = VerificationStatus.UNVERIFIED,
        defaultBackgroundHex = "#F2F2F2",
        allowedBackgroundDescription = "Plain light-coloured (light grey, off-white, or cream), uniform with no shadows",
        minFileSizeKb = null,
        maxFileSizeKb = null,
        fileSizeVerificationStatus = VerificationStatus.UNVERIFIED,
        headHeightNote = "70% to 80% of total vertical height (32 to 36 mm on 35 x 45 mm print, ICAO Doc 9303)",
        // Marked UNVERIFIED until verified alongside EU digital specs; falls back to default 50–69%.
        headHeightRange = HeadHeightRange.UNVERIFIED_DEFAULT,
        allowsDigitalBackgroundReplacement = DigitalEditPolicy.UNVERIFIED,
        sourceUrls = listOf(
            "https://eur-lex.europa.eu/legal-content/EN/TXT/?uri=CELEX:32009R0810"
        ),
        notes = "Physical print size is 35 x 45 mm per EU Visa Code Art. 13(4) referencing ICAO Doc 9303. " +
            "UNVERIFIED: 413 x 531 px is computed at 300 DPI because no single EU-wide digital pixel size or KB limit exists " +
            "(member states / VFS portals differ). " +
            "UNVERIFIED: digital background-replacement acceptance depends on the receiving consulate."
    )

    val ALL: List<PassportPresetSpec> = listOf(US, INDIA, UK, SCHENGEN_EU)

    val ALL_IDS: List<String> = ALL.map { it.id }

    private val BY_ID: Map<String, PassportPresetSpec> = ALL.associateBy { it.id.lowercase() }

    private val BY_ALIAS: Map<String, PassportPresetSpec> = buildMap {
        for (preset in ALL) {
            put(preset.id.lowercase(), preset)
            for (alias in preset.aliases) {
                put(alias.trim().lowercase(), preset)
            }
        }
    }

    fun findById(id: String): PassportPresetSpec? = BY_ID[id.trim().lowercase()]

    fun findByIdOrAlias(raw: String): PassportPresetSpec? =
        BY_ALIAS[raw.trim().lowercase().replace(Regex("\\s+"), " ")]
}
