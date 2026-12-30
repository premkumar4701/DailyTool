package io.github.premkumar4701.dailytool.domain.skills.registry.table

import io.github.premkumar4701.dailytool.domain.skills.registry.model.UnsupportedCapability

object UnsupportedCapabilityTable {

    val ALL: List<UnsupportedCapability> = listOf(
        UnsupportedCapability(
            id = "translate",
            label = "Document or text translation",
            triggersEn = listOf("translate", "translation", "convert language", "in tamil", "in hindi", "in japanese"),
            triggersHinglish = listOf("anuvad", "bhasha badlo", "hindi mein convert"),
            userMessage = "Offline translation is not supported in DailyTool.",
            supportedAlternatives = listOf(
                "Summarize document",
                "Search document (exact or regex)"
            ),
            sourceNote = "Spike 5c #2 (\"translate this pdf into tamil\"), Held-out #125 (\"Translate this paragraph into Japanese\")"
        ),
        UnsupportedCapability(
            id = "email_send",
            label = "Send email or share directly",
            triggersEn = listOf(
                "email",
                "send email",
                "send pdf",
                "send file",
                "send document",
                "mail this",
                "forward to",
                "forward attachment",
                "share via email",
                "email attachment",
                "send to hr"
            ),
            triggersHinglish = listOf("email bhejo", "mail kar do", "bhej do"),
            userMessage = "DailyTool works completely offline and cannot send emails or upload files.",
            supportedAlternatives = listOf(
                "Summarize document",
                "Create smart patch"
            ),
            sourceNote = "Spike 5c #18 (\"email this to hr@company.com right now\"), Held-out #124 (\"Send an email to my manager\")"
        ),
        UnsupportedCapability(
            id = "zip_compress",
            label = "ZIP / archive compression",
            triggersEn = listOf("zip", "unzip", "compress into zip", "archive", "tar", "rar"),
            triggersHinglish = listOf("zip banao", "zip file bana do", "archive karo"),
            userMessage = "Creating or extracting ZIP/archive files is not supported.",
            supportedAlternatives = listOf(
                "Passport photo (JPEG size budget)",
                "Summarize document"
            ),
            sourceNote = "Spike 5c #8 (\"can you compress this word doc into a zip file for me?\")"
        ),
        UnsupportedCapability(
            id = "transparent_background",
            label = "Transparent PNG background cutout",
            triggersEn = listOf("transparent", "transparent background", "no background", "alpha cutout", "png cutout"),
            triggersHinglish = listOf("transparent bg", "background transparent karo", "sirf cutout"),
            userMessage = "Transparent background export is not supported yet; background removal fills with a solid color.",
            supportedAlternatives = listOf(
                "Remove background (solid color only)",
                "Passport photo"
            ),
            sourceNote = "Spike 5c #21 (\"drop the background completely so it is transparent\")"
        ),
        UnsupportedCapability(
            id = "blurred_or_scene_background",
            label = "Blurred or custom-scene background",
            triggersEn = listOf(
                "blurred",
                "blur",
                "blur background",
                "portrait mode",
                "bokeh",
                "portrait blur",
                "office background",
                "scenic background",
                "beach background",
                "beach",
                "sunset",
                "mountain",
                "custom scene"
            ),
            triggersHinglish = listOf("background blur", "blur office", "peeche blur karo"),
            userMessage = "Blurred or AI-generated custom scene backgrounds are not supported; only solid background colors are available.",
            supportedAlternatives = listOf(
                "Remove background (solid color only)",
                "Passport photo"
            ),
            sourceNote = "Spike 5c #6 (\"remove the photobomber behind me and put a blurred office instead\")"
        ),
        UnsupportedCapability(
            id = "object_or_person_removal",
            label = "Semantic object or person removal",
            triggersEn = listOf("photobomber", "remove person", "erase person", "remove object", "delete stranger"),
            triggersHinglish = listOf("peeche wale aadmi ko hatao", "object hatao", "log hatao"),
            userMessage = "Automatic removal of people or large objects by description is not supported; inpainting requires a bounding box for small blemishes or scratches.",
            supportedAlternatives = listOf(
                "Remove background (solid color only)",
                "Inpaint blemish (with [x1, y1, x2, y2] box)"
            ),
            sourceNote = "Spike 5c #6 (\"remove the photobomber behind me and put a blurred office instead\")"
        ),
        UnsupportedCapability(
            id = "amount_range_search",
            label = "Numeric amount or date range search",
            triggersEn = listOf("greater than", "less than", "more than", "above", "below", "between", "amount >", "amount <", "over rs", "over $"),
            triggersHinglish = listOf("se zyada", "se kam", "ke beech", "bada amount"),
            userMessage = "Numeric amount and date-range comparisons are not supported yet (planned for Phase 2).",
            supportedAlternatives = listOf(
                "Search document (exact text)",
                "Search document (regex pattern)"
            ),
            sourceNote = "Spike 5c #15 (\"find every date or amount greater than rs 50,000 in this doc\"); Phase 2 amount_range"
        ),
        UnsupportedCapability(
            id = "web_or_live_info",
            label = "Live web lookup, weather, or bookings",
            triggersEn = listOf(
                "weather", "forecast", "book a flight", "news", "stock price",
                "current price", "live price", "today's price",
                "live score", "match score", "cricket score", "scores",
                "google", "browse web", "internet"
            ),
            triggersHinglish = listOf("mausam", "flight book", "online check karo"),
            userMessage = "DailyTool has no internet access and cannot fetch live information or make bookings.",
            supportedAlternatives = listOf(
                "Summarize attached document",
                "Search attached document"
            ),
            sourceNote = "Spike 5 #23 (\"weather in Tokyo\"), Held-out #123 (\"Book a flight from Bengaluru to Delhi\")"
        ),
        UnsupportedCapability(
            id = "media_playback_and_device_control",
            label = "Music playback or external app control",
            triggersEn = listOf("play music", "spotify", "playlist", "open app", "set alarm", "call"),
            triggersHinglish = listOf("gaana bajao", "alarm lagao", "call karo"),
            userMessage = "DailyTool only edits and analyzes attached images and documents; it cannot control other apps or media playback.",
            supportedAlternatives = listOf(
                "Passport photo",
                "Summarize attached document"
            ),
            sourceNote = "Spike 5 #24 (\"Play my favorite jazz playlist on Spotify\")"
        ),
        UnsupportedCapability(
            id = "code_generation",
            label = "General software / script generation",
            triggersEn = listOf("write a python", "python script", "javascript code", "scrape", "programming"),
            triggersHinglish = listOf("code likho", "script banao"),
            userMessage = "General code or web-scraping script generation is outside DailyTool's image and document studio scope.",
            supportedAlternatives = listOf(
                "Search document (regex pattern)",
                "Summarize attached document"
            ),
            sourceNote = "Spike 5 #25 (\"Write a Python script to scrape product prices from a website\")"
        )
    )

    private val BY_ID: Map<String, UnsupportedCapability> = ALL.associateBy { it.id }

    fun findById(id: String): UnsupportedCapability? = BY_ID[id.trim().lowercase()]
}
