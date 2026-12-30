package io.github.premkumar4701.dailytool.domain.skills.registry

import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FitMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PromptExample
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillCategory
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillExecutorRef
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SlotDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SlotType
import io.github.premkumar4701.dailytool.domain.skills.registry.table.PassportPresetTable

object SkillRegistry {

    // Step 2 pre-router rule: match longest normalized keyword phrase first.
    const val ROUTING_MATCH_RULE = "longest_match"

    const val ID_RESIZE_COMPRESS_PHOTO = "skill_resize_compress_photo"
    const val ID_PASSPORT_PHOTO = "skill_create_passport_photo"
    const val ID_RECOLOR_GARMENT = "skill_recolor_garment"
    const val ID_REMOVE_BACKGROUND = "skill_remove_background"
    const val ID_INPAINT_BLEMISH = "skill_inpaint_blemish"
    const val ID_SUMMARIZE_DOCUMENT = "skill_summarize_document"
    const val ID_SEARCH_DOCUMENT = "skill_search_document"
    const val ID_SMART_PATCH = "skill_create_smart_patch"
    const val ID_ASK_CLARIFICATION = "tool_ask_clarification"
    const val ID_UNSUPPORTED = "tool_unsupported"

    val RESIZE_COMPRESS_PHOTO = SkillDefinition(
        id = ID_RESIZE_COMPRESS_PHOTO,
        displayName = "Resize / Compress Photo",
        description = "Resizes, crops/pads/stretches, optionally replaces background, or compresses an image to size/KB limits.",
        category = SkillCategory.ACTION,
        executor = SkillExecutorRef.IMAGE_TRANSFORM,
        supportedFileKinds = setOf(FileKind.IMAGE),
        keywordsEn = listOf(
            "resize",
            "resize photo",
            "resize image",
            "compress",
            "compress photo",
            "compress image",
            "reduce size",
            "reduce file size",
            "shrink",
            "shrink it",
            "shrink photo",
            "change dimensions",
            "reduce dimensions",
            "set size",
            "aspect ratio",
            "file size",
            "make smaller",
            "lower file size",
            "lower kb"
        ),
        keywordsHinglish = listOf(
            "chota kar",
            "chota karo",
            "chhota karo",
            "size kam",
            "size kam karo",
            "photo chota karo",
            "photo chhota karo",
            "kb kam karo",
            "mb kam karo",
            "resize karo",
            "compress karo",
            "size ghatao"
        ),
        keywordsTanglish = listOf(
            "size kammi",
            "size kammi pannu",
            "kammi pannu",
            "kb kammi",
            "compress pannu",
            "resize pannu",
            "photo size kammi",
            "chinnatha maathu"
        ),
        weakKeywords = listOf("scale to"),
        slots = listOf(
            SlotDefinition(
                name = "width",
                type = SlotType.STRING,
                required = false,
                defaultValue = null,
                description = "Target width in px, mm, cm, or in (converted to pixels by DimensionParser).",
                llmVisible = false,
                derivedNote = "Converted to pixels using DEFAULT_DPI = 300.0 (1 in = 25.4 mm)."
            ),
            SlotDefinition(
                name = "height",
                type = SlotType.STRING,
                required = false,
                defaultValue = null,
                description = "Target height in px, mm, cm, or in (converted to pixels by DimensionParser).",
                llmVisible = false,
                derivedNote = "Converted to pixels using DEFAULT_DPI = 300.0 (1 in = 25.4 mm)."
            ),
            SlotDefinition(
                name = "aspect_ratio",
                type = SlotType.STRING,
                required = false,
                defaultValue = null,
                description = "Target aspect ratio such as '1:1' or '3:5'.",
                llmVisible = false
            ),
            SlotDefinition(
                name = "max_kb",
                type = SlotType.INT,
                required = false,
                defaultValue = null,
                minValue = 1,
                maxValue = 10_240,
                description = "Maximum output JPEG file size in KB (1024 KB = 1 MB).",
                llmVisible = false
            ),
            SlotDefinition(
                name = "min_kb",
                type = SlotType.INT,
                required = false,
                defaultValue = null,
                minValue = 1,
                maxValue = 10_240,
                description = "Optional minimum output JPEG file size in KB.",
                llmVisible = false
            ),
            SlotDefinition(
                name = "fit_mode",
                type = SlotType.ENUM,
                required = false,
                defaultValue = FitMode.CROP_TO_FILL.wireName,
                allowedValues = FitMode.entries.map { it.wireName },
                description = "How to fit the source image to target dimensions.",
                llmVisible = false
            ),
            SlotDefinition(
                name = "pad_color",
                type = SlotType.COLOR,
                required = false,
                defaultValue = "#FFFFFF",
                description = "Solid pad color used when fit_mode is 'pad'.",
                llmVisible = false
            ),
            SlotDefinition(
                name = "background_color",
                type = SlotType.COLOR,
                required = false,
                defaultValue = null,
                description = "Optional solid background color. When set, segments the person and replaces the background before resizing.",
                llmVisible = false
            )
        ),
        anyOfRequiredSlotGroups = listOf(listOf("width", "height", "aspect_ratio", "max_kb")),
        unsupportedNotes = listOf(
            "Requires at least one of width/height, aspect_ratio, or max_kb.",
            "Unitless single numbers (e.g., 'make it 50') are rejected as ambiguous instead of guessed.",
            "Transparent padding is not supported (solid color only)."
        ),
        derivedFieldsNote = "Physical dimensions (mm/cm/in) are converted to pixels by DimensionParser at default DPI = 300.0; setting background_color enables foreground segmentation before resizing.",
        promptExample = PromptExample(userPrompt = "Resize to 120x120 under 50kb")
    )

    val PASSPORT_PHOTO = SkillDefinition(
        id = ID_PASSPORT_PHOTO,
        displayName = "Passport Photo",
        description = "Formats a portrait photo to a country passport/visa preset (sizes, colors, KB extracted by Kotlin).",
        category = SkillCategory.ACTION,
        executor = SkillExecutorRef.IMAGE_TRANSFORM,
        supportedFileKinds = setOf(FileKind.IMAGE),
        wrapsSkillId = ID_RESIZE_COMPRESS_PHOTO,
        keywordsEn = listOf(
            "passport",
            "passport photo",
            "passport pic",
            "passport picture",
            "passport size",
            "visa",
            "visa photo",
            "visa pic",
            "visa picture",
            "id photo",
            "id pic",
            "id picture",
            "headshot",
            "biometric",
            "biometric photo",
            "stamp size",
            "embassy",
            "consulate",
            "govt portal",
            "government portal"
        ),
        keywordsHinglish = listOf(
            "passport banao",
            "passport photo banao",
            "visa photo banao",
            "photo passport size",
            "id photo banao",
            "size photo"
        ),
        keywordsTanglish = listOf(
            "passport photo pannu",
            "visa photo pannu",
            "passport photo kudu",
            "id photo pannu"
        ),
        weakKeywords = listOf("portal", "govt", "government", "application"),
        slots = listOf(
            SlotDefinition(
                name = "preset_id",
                type = SlotType.PRESET_ID,
                required = true,
                defaultValue = null,
                allowedValues = PassportPresetTable.ALL_IDS,
                description = "Target country/standard preset; fills underlying resize/compress slots.",
                missingQuestion = "Which country's passport or visa format do you need?",
                missingOptions = listOf(
                    "US (2x2 in / 600x600)",
                    "India (UNVERIFIED — verify mission spec)",
                    "UK (600x750 px)",
                    "Schengen / EU (35x45 mm)"
                ),
                llmVisible = true
            ),
            SlotDefinition(
                name = "background_color",
                type = SlotType.COLOR,
                required = false,
                defaultValue = null,
                description = "Optional solid background color override. Defaults to PassportPresetSpec.defaultBackgroundHex.",
                llmVisible = false,
                derivedNote = "When omitted, derives from PassportPresetSpec.defaultBackgroundHex."
            ),
            SlotDefinition(
                name = "max_kb",
                type = SlotType.INT,
                required = false,
                defaultValue = null,
                minValue = 1,
                maxValue = 10_240,
                description = "Optional maximum JPEG size override in KB. Defaults to PassportPresetSpec.maxFileSizeKb.",
                llmVisible = false,
                derivedNote = "When omitted, derives from PassportPresetSpec.maxFileSizeKb."
            ),
            SlotDefinition(
                name = "width",
                type = SlotType.STRING,
                required = false,
                defaultValue = null,
                description = "Optional user width override forwarded to skill_resize_compress_photo.",
                llmVisible = false,
                derivedNote = "Derived from preset_id; never emitted by the SLM."
            ),
            SlotDefinition(
                name = "height",
                type = SlotType.STRING,
                required = false,
                defaultValue = null,
                description = "Optional user height override forwarded to skill_resize_compress_photo.",
                llmVisible = false,
                derivedNote = "Derived from preset_id; never emitted by the SLM."
            )
        ),
        unsupportedNotes = listOf(
            "Preset pixel dimensions are DERIVED from preset_id — the SLM must never emit pixel sizes.",
            "Transparent backgrounds and blurred/custom scenes are not supported (solid color only).",
            "US (travel.state.gov) and UK (gov.uk) prohibit digital background replacement and software alteration.",
            "India preset is UNVERIFIED pending manual review of mission PDFs (2x2 in vs 35x45 mm conflict)."
        ),
        derivedFieldsNote = "Wraps skill_resize_compress_photo: preset_id populates width/height/aspect_ratio/background_color/max_kb; width/height overrides remain llmVisible = false.",
        promptExample = PromptExample(
            userPrompt = "Make a US visa photo",
            parameters = mapOf("preset_id" to "us")
        )
    )

    val RECOLOR_GARMENT = SkillDefinition(
        id = ID_RECOLOR_GARMENT,
        displayName = "Recolor Garment",
        description = "Recolors clothing/garment regions to a target solid color (color extracted by Kotlin).",
        category = SkillCategory.ACTION,
        executor = SkillExecutorRef.GARMENT_RECOLOR,
        supportedFileKinds = setOf(FileKind.IMAGE),
        keywordsEn = listOf(
            "recolor",
            "recolour",
            "garment",
            "shirt",
            "t-shirt",
            "hoodie",
            "hoody",
            "sweatshirt",
            "pullover",
            "jacket",
            "blazer",
            "sweater",
            "coat",
            "kurta",
            "kurti",
            "saree",
            "sari",
            "dress",
            "clothes",
            "dye"
        ),
        keywordsHinglish = listOf(
            "kapde",
            "kapda",
            "kapde ka rang",
            "shirt ka rang",
            "rang badlo",
            "color badlo",
            "colour badlo",
            "shirt ko",
            "kurta ko",
            "kurti ko"
        ),
        keywordsTanglish = listOf(
            "color maathu",
            "colour maathu",
            "shirt color maathu",
            "dress color maathu",
            "niram maathu",
            "shirt niram maathu"
        ),
        weakKeywords = listOf("top", "paint", "tint", "shade"),
        slots = listOf(
            SlotDefinition(
                name = "target_color",
                type = SlotType.COLOR,
                required = true,
                defaultValue = null,
                description = "Target garment color name or #RRGGBB hex validated against ColorTable.",
                missingQuestion = "What color would you like to recolor the garment to?",
                missingOptions = listOf(
                    "Navy blue (#000080)",
                    "Maroon (#800000)",
                    "White (#FFFFFF)",
                    "Black (#000000)"
                ),
                llmVisible = false
            )
        ),
        unsupportedNotes = listOf(
            "Unknown color names are rejected instead of guessed.",
            "Does not recolor backgrounds, hair, or skin."
        ),
        promptExample = PromptExample(userPrompt = "Change shirt to navy blue")
    )

    val REMOVE_BACKGROUND = SkillDefinition(
        id = ID_REMOVE_BACKGROUND,
        displayName = "Remove / Replace Background",
        description = "Replaces the image background with a solid color (color extracted by Kotlin).",
        category = SkillCategory.ACTION,
        executor = SkillExecutorRef.REMOVE_BACKGROUND,
        supportedFileKinds = setOf(FileKind.IMAGE),
        keywordsEn = listOf(
            "remove background",
            "replace background",
            "change background",
            "replace bg",
            "change bg",
            "put background",
            "plain background",
            "behind me",
            "backdrop",
            "cut out",
            "isolate subject",
            "solid background"
        ),
        keywordsHinglish = listOf(
            "background hatao",
            "background badlo",
            "bg hatao",
            "bg badlo",
            "peeche ka background",
            "backdrop badlo",
            "parda hatao"
        ),
        keywordsTanglish = listOf(
            "background maathu",
            "bg maathu",
            "background edu",
            "background remove pannu",
            "background mathu"
        ),
        weakKeywords = listOf("studio background"),
        slots = listOf(
            SlotDefinition(
                name = "replacement_color",
                type = SlotType.COLOR,
                required = true,
                defaultValue = null,
                description = "Solid replacement background color name or #RRGGBB hex validated against ColorTable.",
                missingQuestion = "Which solid background color (or image) would you like to replace it with?",
                missingOptions = listOf(
                    "White (#FFFFFF)",
                    "Light blue (#ADD8E6)",
                    "Light grey (#D3D3D3)"
                ),
                llmVisible = false
            ),
            SlotDefinition(
                name = "replacement_image_id",
                type = SlotType.STRING,
                required = false,
                defaultValue = null,
                description = "Optional ID of an existing user-selected backdrop asset (not for generating custom scenes).",
                llmVisible = false
            )
        ),
        unsupportedNotes = listOf(
            "Transparent PNG cutouts are not supported.",
            "Blurred/bokeh backgrounds and AI-generated custom scenes (e.g., blurred office) are not supported.",
            "Semantic photobomber/object removal is not supported."
        ),
        promptExample = PromptExample(userPrompt = "Replace background with white")
    )

    val INPAINT_BLEMISH = SkillDefinition(
        id = ID_INPAINT_BLEMISH,
        displayName = "Inpaint Blemish",
        description = "Heals a small blemish, pimple, or scratch inside a box (coordinates extracted by Kotlin).",
        category = SkillCategory.ACTION,
        executor = SkillExecutorRef.INPAINT_BLEMISH,
        supportedFileKinds = setOf(FileKind.IMAGE),
        keywordsEn = listOf(
            "inpaint",
            "blemish",
            "pimple",
            "scratch",
            "speck",
            "stain",
            "mole",
            "scar",
            "dust spot",
            "watermark",
            "erase",
            "clean up",
            "patch out",
            "bounding box",
            "coords",
            "coordinates"
        ),
        keywordsHinglish = listOf(
            "daag hatao",
            "pimple hatao",
            "scratch hatao",
            "nishan hatao",
            "spot saaf karo",
            "clean karo",
            "dabba",
            "mitao"
        ),
        keywordsTanglish = listOf(
            "pimple remove pannu",
            "scratch remove pannu",
            "clean pannu",
            "mark edu",
            "spot edu"
        ),
        weakKeywords = listOf("spot", "dot", "mark"),
        slots = listOf(
            SlotDefinition(
                name = "bounding_box",
                type = SlotType.INT_BOX_4,
                required = true,
                defaultValue = null,
                minValue = 0,
                description = "Explicit pixel rectangle [x1, y1, x2, y2] enclosing the blemish region.",
                missingQuestion = "Which area should I patch? Provide box coordinates [x1, y1, x2, y2] or select the region.",
                llmVisible = false
            )
        ),
        unsupportedNotes = listOf(
            "Requires an explicit [x1, y1, x2, y2] bounding box.",
            "Does not perform semantic object or person removal (e.g., \"remove the photobomber behind me\")."
        ),
        promptExample = PromptExample(userPrompt = "Erase scratch at box 40,60,140,180")
    )

    val SUMMARIZE_DOCUMENT = SkillDefinition(
        id = ID_SUMMARIZE_DOCUMENT,
        displayName = "Summarize Document",
        description = "Summarizes the attached document or an optional named section.",
        category = SkillCategory.ACTION,
        executor = SkillExecutorRef.DOCUMENT_SUMMARY,
        supportedFileKinds = setOf(FileKind.DOCUMENT),
        keywordsEn = listOf(
            "summarize",
            "summarise",
            "summary",
            "overview",
            "breakdown",
            "break down",
            "bullet",
            "bullets",
            "tldr",
            "gist",
            "short summary",
            "brief overview",
            "key points",
            "recap"
        ),
        keywordsHinglish = listOf(
            "summary do",
            "summary batao",
            "saransh",
            "short mein batao",
            "mukhya baatein",
            "brief mein batao",
            "detail mein batao"
        ),
        keywordsTanglish = listOf(
            "summary kudu",
            "summary sollu",
            "surukkam",
            "short ah sollu",
            "mukkiyam sollu"
        ),
        slots = listOf(
            SlotDefinition(
                name = "depth",
                type = SlotType.ENUM,
                required = false,
                defaultValue = "brief",
                allowedValues = listOf("brief", "detailed"),
                description = "Summary depth; defaults to brief when omitted.",
                llmVisible = false
            ),
            SlotDefinition(
                name = "focus_section",
                type = SlotType.STRING,
                required = false,
                defaultValue = null,
                description = "Optional section or clause heading to focus the summary on.",
                llmVisible = true
            ),
            SlotDefinition(
                name = "page_range",
                type = SlotType.STRING,
                required = false,
                defaultValue = null,
                description = "Optional page range extracted by Kotlin (e.g., '1-3').",
                llmVisible = false
            )
        ),
        unsupportedNotes = listOf(
            "Does not translate documents into other languages.",
            "Does not email or upload summaries."
        ),
        promptExample = PromptExample(
            userPrompt = "Summarize the Payment Terms section",
            parameters = mapOf("focus_section" to "Payment Terms")
        )
    )

    val SEARCH_DOCUMENT = SkillDefinition(
        id = ID_SEARCH_DOCUMENT,
        displayName = "Search Document",
        description = "Searches the attached document using exact text or regex.",
        category = SkillCategory.ACTION,
        executor = SkillExecutorRef.DOCUMENT_SEARCH,
        supportedFileKinds = setOf(FileKind.DOCUMENT),
        keywordsEn = listOf(
            "search",
            "find",
            "ctrl f",
            "count",
            "occurrences",
            "how many times",
            "show every line",
            "look up",
            "locate",
            "where does it mention",
            "does it mention",
            "mention",
            "check for",
            "check wording",
            "find all",
            "match",
            "regex",
            "exact",
            "grep"
        ),
        keywordsHinglish = listOf(
            "dhoondo",
            "dhundo",
            "khojo",
            "kahan likha hai",
            "mention hai kya",
            "check karo",
            "search karo",
            "milao"
        ),
        keywordsTanglish = listOf(
            "thedu",
            "search pannu",
            "find pannu",
            "enga irukku"
        ),
        weakKeywords = listOf("is there any", "mentioned", "wording"),
        slots = listOf(
            SlotDefinition(
                name = "query",
                type = SlotType.STRING,
                required = true,
                defaultValue = null,
                description = "Exact text or regex pattern to search for in the document.",
                missingQuestion = "What word, phrase, or regex pattern should I search for in this document?",
                llmVisible = true
            ),
            SlotDefinition(
                name = "search_type",
                type = SlotType.ENUM,
                required = false,
                defaultValue = "exact",
                allowedValues = listOf("exact", "regex"),
                description = "Matching mode: exact or regex only (amount_range arrives in Phase 2).",
                llmVisible = false
            )
        ),
        unsupportedNotes = listOf(
            "Supports exact and regex modes only in Phase 1.",
            "Numeric/date range queries (e.g., \"amount greater than Rs 50,000\") are planned for Phase 2 (amount_range)."
        ),
        promptExample = PromptExample(
            userPrompt = "Find refund policy",
            parameters = mapOf("query" to "refund policy")
        )
    )

    val SMART_PATCH = SkillDefinition(
        id = ID_SMART_PATCH,
        displayName = "Smart Patch",
        description = "Replaces a paragraph in the document with new text (paragraph/page numbers extracted by Kotlin).",
        category = SkillCategory.ACTION,
        executor = SkillExecutorRef.SMART_PATCH,
        supportedFileKinds = setOf(FileKind.DOCUMENT),
        keywordsEn = listOf(
            "smart patch",
            "replace paragraph",
            "replace para",
            "swap paragraph",
            "update paragraph",
            "update para",
            "paragraph",
            "para",
            "change text",
            "rewrite paragraph"
        ),
        keywordsHinglish = listOf(
            "para badlo",
            "paragraph badlo",
            "para update karo",
            "text badlo",
            "line badlo",
            "patch karo",
            "replace karo"
        ),
        keywordsTanglish = listOf(
            "para maathu",
            "paragraph maathu",
            "text maathu",
            "line maathu",
            "patch pannu"
        ),
        slots = listOf(
            SlotDefinition(
                name = "target_paragraph",
                type = SlotType.INT,
                required = true,
                defaultValue = null,
                minValue = 1,
                description = "1-based paragraph number to replace.",
                missingQuestion = "Which paragraph number should be replaced?",
                llmVisible = false
            ),
            SlotDefinition(
                name = "replacement_text",
                type = SlotType.STRING,
                required = true,
                defaultValue = null,
                description = "Exact replacement text for the target paragraph.",
                missingQuestion = "What new text should replace that paragraph?",
                llmVisible = true
            ),
            SlotDefinition(
                name = "page",
                type = SlotType.INT,
                required = false,
                defaultValue = null,
                minValue = 1,
                description = "Optional 1-based page number when the user specifies a page (added per Spike 5c #13).",
                llmVisible = false
            )
        ),
        unsupportedNotes = listOf(
            "Does not auto-email or ZIP/compress the patched document."
        ),
        promptExample = PromptExample(
            userPrompt = "Replace para 3 with: Fee is waived.",
            parameters = mapOf("replacement_text" to "Fee is waived.")
        )
    )

    val ASK_CLARIFICATION = SkillDefinition(
        id = ID_ASK_CLARIFICATION,
        displayName = "Ask Clarification",
        description = "Call when the request is ambiguous or missing target details.",
        category = SkillCategory.META,
        executor = SkillExecutorRef.NONE,
        keywordsEn = emptyList(),
        keywordsHinglish = emptyList(),
        slots = listOf(
            SlotDefinition(
                name = "question",
                type = SlotType.STRING,
                required = true,
                defaultValue = null,
                description = "Clear user-facing clarification question.",
                llmVisible = true
            ),
            SlotDefinition(
                name = "options",
                type = SlotType.STRING_LIST,
                required = true,
                defaultValue = null,
                minValue = 2,
                maxValue = 4,
                description = "2 to 4 concrete user-facing clarification options.",
                llmVisible = true
            )
        ),
        promptExample = PromptExample(
            userPrompt = "Fix this",
            parameters = mapOf(
                "question" to "What would you like to change?",
                "options" to listOf("Resize photo", "Remove background")
            )
        )
    )

    val UNSUPPORTED = SkillDefinition(
        id = ID_UNSUPPORTED,
        displayName = "Unsupported",
        description = "Call when the request is outside the supported offline skills.",
        category = SkillCategory.META,
        executor = SkillExecutorRef.NONE,
        keywordsEn = emptyList(),
        keywordsHinglish = emptyList(),
        slots = listOf(
            SlotDefinition(
                name = "reason",
                type = SlotType.STRING,
                required = true,
                defaultValue = null,
                description = "Honest user-facing explanation of why the request cannot be executed.",
                llmVisible = true
            ),
            SlotDefinition(
                name = "supported_alternatives",
                type = SlotType.STRING_LIST,
                required = true,
                defaultValue = null,
                minValue = 1,
                description = "One or more supported actions the user can try instead.",
                llmVisible = true
            )
        ),
        promptExample = PromptExample(
            userPrompt = "Translate this PDF to Tamil",
            parameters = mapOf(
                "reason" to "Offline translation is not supported.",
                "supported_alternatives" to listOf("Summarize document")
            )
        )
    )

    val ALL_SKILLS: List<SkillDefinition> = listOf(
        RESIZE_COMPRESS_PHOTO,
        PASSPORT_PHOTO,
        RECOLOR_GARMENT,
        REMOVE_BACKGROUND,
        INPAINT_BLEMISH,
        SUMMARIZE_DOCUMENT,
        SEARCH_DOCUMENT,
        SMART_PATCH,
        ASK_CLARIFICATION,
        UNSUPPORTED
    )

    val ACTION_SKILLS: List<SkillDefinition> = ALL_SKILLS.filter { it.category == SkillCategory.ACTION }

    val META_TOOLS: List<SkillDefinition> = ALL_SKILLS.filter { it.category == SkillCategory.META }

    private val BY_ID: Map<String, SkillDefinition> = ALL_SKILLS.associateBy { it.id }

    fun findById(id: String): SkillDefinition? = BY_ID[id.trim()]

    // Reports exact collisions for diagnostics; callers must not auto-resolve.
    fun findKeywordCollisions(): Map<String, List<String>> {
        val index = linkedMapOf<String, MutableList<String>>()
        for (skill in ALL_SKILLS) {
            for (keyword in skill.allKeywords) {
                val normalized = keyword.trim().lowercase()
                if (normalized.isEmpty()) continue
                index.getOrPut(normalized) { mutableListOf() }.add(skill.id)
            }
        }
        return index.filterValues { it.size > 1 }
    }
}
