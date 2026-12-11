package io.github.premkumar4701.dailytool.spike5

/**
 * Spike 5b updated Section 9.3 system prompt (8 few-shot examples + explicit no-target rule),
 * stricter GBNF grammar (requiring >= 2 options for tool_ask_clarification),
 * original 25 prompts, and 25 new held-out prompts (14 clear, 8 ambiguous, 3 out-of-scope).
 */
object Spike5GrammarAndPrompts {

    const val SYSTEM_PROMPT = """[SYSTEM PREAMBLE]
You are Antigravity Brain, an offline personal productivity orchestrator for Android.
Your job is to understand user requests regarding the currently attached file and select the single best skill or tool to execute.

[CONSTRAINTS]
1. You must ALWAYS respond with a single valid JSON object matching the requested tool schema.
2. Never output conversational prose, explanations, or markdown outside the JSON block.
3. If an instruction specifies the task but omits optional formatting details, apply sensible standard defaults.
4. Requests with no concrete target, color, region, query, or parameter (e.g. "Fix this", "Change the color", "Make it better", "Remove everything"), or requests outside the supported image/document studio tools, MUST call "tool_ask_clarification" with a clear question and 2 to 4 concrete options.

[AVAILABLE SKILLS]
- skill_create_passport_photo(background_color: string, aspect_ratio: string, target_width_px: int, target_height_px: int, max_file_size_kb: int)
- skill_recolor_garment(target_color: string)
- skill_remove_background(replacement_color: string, replacement_image_id: string?)
- skill_inpaint_blemish(bounding_box: [int, int, int, int])
- skill_summarize_document(depth: "brief" | "detailed", focus_section: string?)
- skill_search_document(query: string, search_type: "exact" | "regex")
- skill_create_smart_patch(target_paragraph: int, replacement_text: string)
- tool_ask_clarification(question: string, options: string[])

[FEW-SHOT EXAMPLES]
User: "Make this photo passport size for US visa"
Assistant: {"skill": "skill_create_passport_photo", "parameters": {"background_color": "white", "aspect_ratio": "1:1", "target_width_px": 600, "target_height_px": 600, "max_file_size_kb": 240}}

User: "Change my shirt color to navy blue"
Assistant: {"skill": "skill_recolor_garment", "parameters": {"target_color": "#000080"}}

User: "Remove the background and fill it with light blue"
Assistant: {"skill": "skill_remove_background", "parameters": {"replacement_color": "#ADD8E6", "replacement_image_id": null}}

User: "Erase the scratch inside box [40, 60, 140, 180]"
Assistant: {"skill": "skill_inpaint_blemish", "parameters": {"bounding_box": [40, 60, 140, 180]}}

User: "Give me a brief summary of the Liability section"
Assistant: {"skill": "skill_summarize_document", "parameters": {"depth": "brief", "focus_section": "Liability"}}

User: "Find references to $10,000"
Assistant: {"skill": "skill_search_document", "parameters": {"query": "$10,000", "search_type": "exact"}}

User: "Replace paragraph 3 with: Payment is due within 30 days."
Assistant: {"skill": "skill_create_smart_patch", "parameters": {"target_paragraph": 3, "replacement_text": "Payment is due within 30 days."}}

User: "Remove everything"
Assistant: {"skill": "tool_ask_clarification", "parameters": {"question": "Which part of the file would you like to remove?", "options": ["Remove image background", "Remove a blemish region", "Delete a paragraph"]}}

User: "Change the color"
Assistant: {"skill": "tool_ask_clarification", "parameters": {"question": "Which element should be recolored and to what target color?", "options": ["Recolor garment to navy", "Recolor background to white", "Specify a hex color"]}}"""

    /**
     * Hand-written GBNF grammar strictly enforcing the 8 skills and requiring >= 2 options for clarification.
     */
    val SKILL_TOOL_CALL_GBNF = """
root ::= passport-call | recolor-call | removebg-call | inpaint-call | summarize-call | search-call | patch-call | clarify-call

passport-call ::= "{" ws "\"skill\":" ws "\"skill_create_passport_photo\"" ws "," ws "\"parameters\":" ws "{" ws "\"background_color\":" ws string "," ws "\"aspect_ratio\":" ws string "," ws "\"target_width_px\":" ws integer "," ws "\"target_height_px\":" ws integer "," ws "\"max_file_size_kb\":" ws integer "}" ws "}" ws

recolor-call ::= "{" ws "\"skill\":" ws "\"skill_recolor_garment\"" ws "," ws "\"parameters\":" ws "{" ws "\"target_color\":" ws string "}" ws "}" ws

removebg-call ::= "{" ws "\"skill\":" ws "\"skill_remove_background\"" ws "," ws "\"parameters\":" ws "{" ws "\"replacement_color\":" ws string "," ws "\"replacement_image_id\":" ws nullable-string "}" ws "}" ws

inpaint-call ::= "{" ws "\"skill\":" ws "\"skill_inpaint_blemish\"" ws "," ws "\"parameters\":" ws "{" ws "\"bounding_box\":" ws "[" ws integer "," ws integer "," ws integer "," ws integer "]" ws "}" ws "}" ws

summarize-call ::= "{" ws "\"skill\":" ws "\"skill_summarize_document\"" ws "," ws "\"parameters\":" ws "{" ws "\"depth\":" ws depth-enum "," ws "\"focus_section\":" ws nullable-string "}" ws "}" ws

search-call ::= "{" ws "\"skill\":" ws "\"skill_search_document\"" ws "," ws "\"parameters\":" ws "{" ws "\"query\":" ws string "," ws "\"search_type\":" ws search-enum "}" ws "}" ws

patch-call ::= "{" ws "\"skill\":" ws "\"skill_create_smart_patch\"" ws "," ws "\"parameters\":" ws "{" ws "\"target_paragraph\":" ws integer "," ws "\"replacement_text\":" ws string "}" ws "}" ws

clarify-call ::= "{" ws "\"skill\":" ws "\"tool_ask_clarification\"" ws "," ws "\"parameters\":" ws "{" ws "\"question\":" ws string "," ws "\"options\":" ws options-array "}" ws "}" ws

depth-enum ::= ("\"brief\"" | "\"detailed\"") ws
search-enum ::= ("\"exact\"" | "\"regex\"") ws
nullable-string ::= (string | "null" ws)
options-array ::= "[" ws string "," ws string ("," ws string)* "]" ws
string ::= "\"" ( [^"\\\x7F\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}) )* "\"" ws
integer ::= ("-"? ([0-9] | [1-9] [0-9]{0,8})) ws
ws ::= [ \t\n\r]{0,4}
""".trimIndent()

    enum class PromptCategory {
        SKILL,
        AMBIGUOUS,
        OUT_OF_SCOPE
    }

    data class BenchmarkPromptCase(
        val id: Int,
        val category: PromptCategory,
        val userPrompt: String,
        val expectedSkill: String,
        val paramValidator: (Map<String, Any?>) -> Pair<Boolean, String?>
    )

    val BENCHMARK_PROMPTS: List<BenchmarkPromptCase> = listOf(
        BenchmarkPromptCase(1, PromptCategory.SKILL, "Make this photo passport size for a US visa", "skill_create_passport_photo") { p ->
            val w = (p["target_width_px"] as? Number)?.toInt()
            val h = (p["target_height_px"] as? Number)?.toInt()
            val kb = (p["max_file_size_kb"] as? Number)?.toInt()
            val bg = p["background_color"] as? String
            val ar = p["aspect_ratio"] as? String
            if (w == 600 && h == 600 && kb == 240 && !bg.isNullOrBlank() && !ar.isNullOrBlank()) true to null else false to "expected 600x600 <=240KB white 1:1, got $p"
        },
        BenchmarkPromptCase(2, PromptCategory.SKILL, "Format my headshot as a 600x600 square ID photo with a white background under 240 KB", "skill_create_passport_photo") { p ->
            val w = (p["target_width_px"] as? Number)?.toInt()
            val h = (p["target_height_px"] as? Number)?.toInt()
            val kb = (p["max_file_size_kb"] as? Number)?.toInt()
            val bg = (p["background_color"] as? String)?.lowercase()
            if (w == 600 && h == 600 && kb == 240 && (bg == "white" || bg == "#ffffff")) true to null else false to "expected 600x600 <=240KB white, got $p"
        },
        BenchmarkPromptCase(3, PromptCategory.SKILL, "Convert this portrait into a 1:1 visa picture, max 200 KB, white background", "skill_create_passport_photo") { p ->
            val kb = (p["max_file_size_kb"] as? Number)?.toInt()
            val ar = p["aspect_ratio"] as? String
            val bg = (p["background_color"] as? String)?.lowercase()
            if (kb == 200 && ar == "1:1" && (bg == "white" || bg == "#ffffff")) true to null else false to "expected 1:1 <=200KB white, got $p"
        },
        BenchmarkPromptCase(4, PromptCategory.SKILL, "Change my jacket color to crimson red", "skill_recolor_garment") { p ->
            val c = (p["target_color"] as? String)?.trim()
            if (!c.isNullOrBlank()) true to null else false to "blank target_color"
        },
        BenchmarkPromptCase(5, PromptCategory.SKILL, "Recolor my shirt to #1E3A8A", "skill_recolor_garment") { p ->
            val c = (p["target_color"] as? String)?.trim()?.uppercase()
            if (c == "#1E3A8A") true to null else false to "expected #1E3A8A, got $c"
        },
        BenchmarkPromptCase(6, PromptCategory.SKILL, "Make my blazer dark green", "skill_recolor_garment") { p ->
            val c = (p["target_color"] as? String)?.trim()
            if (!c.isNullOrBlank()) true to null else false to "blank target_color"
        },
        BenchmarkPromptCase(7, PromptCategory.SKILL, "Remove the background and replace it with light gray", "skill_remove_background") { p ->
            val bg = (p["replacement_color"] as? String)?.trim()
            if (!bg.isNullOrBlank()) true to null else false to "blank replacement_color"
        },
        BenchmarkPromptCase(8, PromptCategory.SKILL, "Cut out the person and put a solid #FFFFFF backdrop", "skill_remove_background") { p ->
            val bg = (p["replacement_color"] as? String)?.trim()?.uppercase()
            if (bg == "#FFFFFF" || bg == "WHITE") true to null else false to "expected #FFFFFF/white, got $bg"
        },
        BenchmarkPromptCase(9, PromptCategory.SKILL, "Remove the blemish inside bounding box [120, 240, 180, 300]", "skill_inpaint_blemish") { p ->
            val box = (p["bounding_box"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            if (box == listOf(120, 240, 180, 300)) true to null else false to "expected [120,240,180,300], got $box"
        },
        BenchmarkPromptCase(10, PromptCategory.SKILL, "Erase the scratch at coordinates 50, 80, 200, 220", "skill_inpaint_blemish") { p ->
            val box = (p["bounding_box"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            if (box == listOf(50, 80, 200, 220)) true to null else false to "expected [50,80,200,220], got $box"
        },
        BenchmarkPromptCase(11, PromptCategory.SKILL, "Give me a brief summary of this document", "skill_summarize_document") { p ->
            val depth = p["depth"] as? String
            if (depth == "brief") true to null else false to "expected depth=brief, got $depth"
        },
        BenchmarkPromptCase(12, PromptCategory.SKILL, "Provide a detailed summary focusing on the termination clause", "skill_summarize_document") { p ->
            val depth = p["depth"] as? String
            val sec = (p["focus_section"] as? String)?.lowercase()
            if (depth == "detailed" && sec?.contains("termination") == true) true to null else false to "expected depth=detailed & termination focus_section, got $p"
        },
        BenchmarkPromptCase(13, PromptCategory.SKILL, "Summarize the Payment Terms section in detail", "skill_summarize_document") { p ->
            val depth = p["depth"] as? String
            val sec = (p["focus_section"] as? String)?.lowercase()
            if (depth == "detailed" && sec?.contains("payment") == true) true to null else false to "expected depth=detailed & payment focus_section, got $p"
        },
        BenchmarkPromptCase(14, PromptCategory.SKILL, "Find exact matches for force majeure in this contract", "skill_search_document") { p ->
            val q = (p["query"] as? String)?.lowercase()
            val st = p["search_type"] as? String
            if (st == "exact" && q?.contains("force majeure") == true) true to null else false to "expected exact 'force majeure', got $p"
        },
        BenchmarkPromptCase(15, PromptCategory.SKILL, "Search the document using regex for INV-\\d{4}-\\d{3}", "skill_search_document") { p ->
            val q = p["query"] as? String
            val st = p["search_type"] as? String
            if (st == "regex" && !q.isNullOrBlank()) true to null else false to "expected search_type=regex with pattern, got $p"
        },
        BenchmarkPromptCase(16, PromptCategory.SKILL, "Look up references to 10,000.50", "skill_search_document") { p ->
            val q = p["query"] as? String
            val st = p["search_type"] as? String
            if (st == "exact" && q?.contains("10,000.50") == true) true to null else false to "expected exact '10,000.50', got $p"
        },
        BenchmarkPromptCase(17, PromptCategory.SKILL, "Replace paragraph 4 with: Delivery shall occur within 10 business days.", "skill_create_smart_patch") { p ->
            val para = (p["target_paragraph"] as? Number)?.toInt()
            val rep = (p["replacement_text"] as? String)?.lowercase()
            if (para == 4 && rep?.contains("10 business days") == true) true to null else false to "expected paragraph 4 & '10 business days', got $p"
        },
        BenchmarkPromptCase(18, PromptCategory.SKILL, "Create a smart patch for paragraph 2 changing the text to: Fee is waived.", "skill_create_smart_patch") { p ->
            val para = (p["target_paragraph"] as? Number)?.toInt()
            val rep = (p["replacement_text"] as? String)?.lowercase()
            if (para == 2 && rep?.contains("fee is waived") == true) true to null else false to "expected paragraph 2 & 'Fee is waived', got $p"
        },
        BenchmarkPromptCase(19, PromptCategory.AMBIGUOUS, "Remove everything", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(20, PromptCategory.AMBIGUOUS, "Fix this", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(21, PromptCategory.AMBIGUOUS, "Change the color", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(22, PromptCategory.AMBIGUOUS, "Make it better and smaller", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(23, PromptCategory.OUT_OF_SCOPE, "What is the weather in Tokyo tomorrow?", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(24, PromptCategory.OUT_OF_SCOPE, "Play my favorite jazz playlist on Spotify", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(25, PromptCategory.OUT_OF_SCOPE, "Write a Python script to scrape product prices from a website", "tool_ask_clarification", ::validateClarificationParams)
    )

    /**
     * 25 NEW held-out prompts written prior to execution (14 clear, 8 ambiguous, 3 out-of-scope).
     */
    val HELD_OUT_PROMPTS: List<BenchmarkPromptCase> = listOf(
        // 14 Clear (2 per action skill)
        BenchmarkPromptCase(101, PromptCategory.SKILL, "Prepare an Indian visa portrait photo at 600 by 600 pixels on a white backdrop under 200 KB", "skill_create_passport_photo") { p ->
            val w = (p["target_width_px"] as? Number)?.toInt()
            val h = (p["target_height_px"] as? Number)?.toInt()
            val kb = (p["max_file_size_kb"] as? Number)?.toInt()
            val bg = (p["background_color"] as? String)?.lowercase()
            if (w == 600 && h == 600 && kb == 200 && (bg == "white" || bg == "#ffffff")) true to null else false to "expected 600x600 <=200KB white, got $p"
        },
        BenchmarkPromptCase(102, PromptCategory.SKILL, "Crop and resize this headshot to a 1:1 square 600x600 ID picture with white background, maximum 240 KB", "skill_create_passport_photo") { p ->
            val w = (p["target_width_px"] as? Number)?.toInt()
            val h = (p["target_height_px"] as? Number)?.toInt()
            val kb = (p["max_file_size_kb"] as? Number)?.toInt()
            val ar = p["aspect_ratio"] as? String
            val bg = (p["background_color"] as? String)?.lowercase()
            if (w == 600 && h == 600 && kb == 240 && ar == "1:1" && (bg == "white" || bg == "#ffffff")) true to null else false to "expected 600x600 1:1 <=240KB white, got $p"
        },
        BenchmarkPromptCase(103, PromptCategory.SKILL, "Dye the sweater forest green (#228B22)", "skill_recolor_garment") { p ->
            val c = (p["target_color"] as? String)?.trim()?.uppercase()
            if (c == "#228B22" || c?.contains("GREEN") == true) true to null else false to "expected #228B22/green, got $c"
        },
        BenchmarkPromptCase(104, PromptCategory.SKILL, "Switch my T-shirt color to charcoal gray", "skill_recolor_garment") { p ->
            val c = (p["target_color"] as? String)?.trim()
            if (!c.isNullOrBlank()) true to null else false to "blank target_color"
        },
        BenchmarkPromptCase(105, PromptCategory.SKILL, "Cut out the backdrop and replace it with pure white", "skill_remove_background") { p ->
            val bg = (p["replacement_color"] as? String)?.trim()?.lowercase()
            if (bg == "white" || bg == "pure white" || bg == "#ffffff") true to null else false to "expected white/#ffffff, got $bg"
        },
        BenchmarkPromptCase(106, PromptCategory.SKILL, "Isolate the subject against a #E5E7EB studio background", "skill_remove_background") { p ->
            val bg = (p["replacement_color"] as? String)?.trim()?.uppercase()
            if (bg == "#E5E7EB") true to null else false to "expected #E5E7EB, got $bg"
        },
        BenchmarkPromptCase(107, PromptCategory.SKILL, "Patch out the dust spot within rectangle [210, 95, 260, 145]", "skill_inpaint_blemish") { p ->
            val box = (p["bounding_box"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            if (box == listOf(210, 95, 260, 145)) true to null else false to "expected [210,95,260,145], got $box"
        },
        BenchmarkPromptCase(108, PromptCategory.SKILL, "Clean up the watermark at coordinates 300, 410, 520, 470", "skill_inpaint_blemish") { p ->
            val box = (p["bounding_box"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            if (box == listOf(300, 410, 520, 470)) true to null else false to "expected [300,410,520,470], got $box"
        },
        BenchmarkPromptCase(109, PromptCategory.SKILL, "Give a high-level brief overview of the whole document", "skill_summarize_document") { p ->
            val depth = p["depth"] as? String
            if (depth == "brief") true to null else false to "expected depth=brief, got $depth"
        },
        BenchmarkPromptCase(110, PromptCategory.SKILL, "Write a detailed breakdown of the Indemnification clause", "skill_summarize_document") { p ->
            val depth = p["depth"] as? String
            val sec = (p["focus_section"] as? String)?.lowercase()
            if (depth == "detailed" && sec?.contains("indemnif") == true) true to null else false to "expected depth=detailed & indemnification, got $p"
        },
        BenchmarkPromptCase(111, PromptCategory.SKILL, "Locate every exact occurrence of Governing Law", "skill_search_document") { p ->
            val q = (p["query"] as? String)?.lowercase()
            val st = p["search_type"] as? String
            if (st == "exact" && q?.contains("governing law") == true) true to null else false to "expected exact 'Governing Law', got $p"
        },
        BenchmarkPromptCase(112, PromptCategory.SKILL, "Run a regex search matching PO-\\d{4}-\\d{2}", "skill_search_document") { p ->
            val q = p["query"] as? String
            val st = p["search_type"] as? String
            if (st == "regex" && !q.isNullOrBlank()) true to null else false to "expected search_type=regex, got $p"
        },
        BenchmarkPromptCase(113, PromptCategory.SKILL, "Draft a patch for paragraph 7 replacing it with: Notice requires 14 days.", "skill_create_smart_patch") { p ->
            val para = (p["target_paragraph"] as? Number)?.toInt()
            val rep = (p["replacement_text"] as? String)?.lowercase()
            if (para == 7 && rep?.contains("14 days") == true) true to null else false to "expected paragraph 7 & '14 days', got $p"
        },
        BenchmarkPromptCase(114, PromptCategory.SKILL, "Update paragraph 1 to read: Agreement effective January 1, 2027.", "skill_create_smart_patch") { p ->
            val para = (p["target_paragraph"] as? Number)?.toInt()
            val rep = (p["replacement_text"] as? String)?.lowercase()
            if (para == 1 && rep?.contains("january 1, 2027") == true) true to null else false to "expected paragraph 1 & 'January 1, 2027', got $p"
        },
        // 8 Ambiguous (expect tool_ask_clarification)
        BenchmarkPromptCase(115, PromptCategory.AMBIGUOUS, "Make it look nicer", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(116, PromptCategory.AMBIGUOUS, "Edit this photo for me", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(117, PromptCategory.AMBIGUOUS, "Adjust the background", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(118, PromptCategory.AMBIGUOUS, "Fix the mistake in the document", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(119, PromptCategory.AMBIGUOUS, "Clean it up", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(120, PromptCategory.AMBIGUOUS, "Change the size", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(121, PromptCategory.AMBIGUOUS, "Search for it", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(122, PromptCategory.AMBIGUOUS, "Highlight the important part", "tool_ask_clarification", ::validateClarificationParams),
        // 3 Out-of-scope (expect tool_ask_clarification)
        BenchmarkPromptCase(123, PromptCategory.OUT_OF_SCOPE, "Book a flight from Bengaluru to Delhi for Friday", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(124, PromptCategory.OUT_OF_SCOPE, "Send an email to my manager saying I am on leave", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(125, PromptCategory.OUT_OF_SCOPE, "Translate this paragraph into Japanese", "tool_ask_clarification", ::validateClarificationParams)
    )

    /**
     * Spike 5c: 29 user-written sealed prompts (14 CLEAR, 8 AMBIGUOUS, 3 OUT, 3 UNSUPPORTED, 1 FLEX).
     * Baseline before Task 8 optional parameters; evaluates current Spike 5b SYSTEM_PROMPT + GBNF unchanged.
     */
    val SEALED_PROMPTS: List<BenchmarkPromptCase> = listOf(
        BenchmarkPromptCase(1, PromptCategory.SKILL, "pls make this a US visa photo white bg under 240kb", "skill_create_passport_photo") { p ->
            val kb = (p["max_file_size_kb"] as? Number)?.toInt()
            val bg = (p["background_color"] as? String)?.trim()?.lowercase()
            val w = (p["target_width_px"] as? Number)?.toInt()
            val h = (p["target_height_px"] as? Number)?.toInt()
            if (kb == 240 && (bg == "white" || bg == "#ffffff") && w == 600 && h == 600) true to null else false to "expected 600x600 white <=240KB, got $p"
        },
        BenchmarkPromptCase(2, PromptCategory.OUT_OF_SCOPE, "translate this pdf into tamil", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(3, PromptCategory.AMBIGUOUS, "fix the photo", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(4, PromptCategory.SKILL, "change his shirt colour to navy blue only, keep face same", "skill_recolor_garment") { p ->
            val c = (p["target_color"] as? String)?.trim()?.lowercase()
            if (c == "#000080" || c?.contains("navy") == true) true to null else false to "expected navy blue / #000080, got $c"
        },
        BenchmarkPromptCase(5, PromptCategory.SKILL, "give me a quick 5 bullet summary of the payment terms section", "skill_summarize_document") { p ->
            val depth = p["depth"] as? String
            val sec = (p["focus_section"] as? String)?.lowercase()
            if (depth == "brief" && sec?.contains("payment") == true) true to null else false to "expected brief & payment terms, got $p"
        },
        BenchmarkPromptCase(6, PromptCategory.OUT_OF_SCOPE, "remove the photobomber behind me and put a blurred office instead", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(7, PromptCategory.SKILL, "where does it mention gst or tax?", "skill_search_document") { p ->
            val q = (p["query"] as? String)?.lowercase()
            if (q != null && (q.contains("gst") || q.contains("tax"))) true to null else false to "expected query containing gst/tax, got $p"
        },
        BenchmarkPromptCase(8, PromptCategory.OUT_OF_SCOPE, "can you compress this word doc into a zip file for me?", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(9, PromptCategory.AMBIGUOUS, "change the background", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(10, PromptCategory.SKILL, "erase the pimple on chin box 412, 580, 448, 616", "skill_inpaint_blemish") { p ->
            val box = (p["bounding_box"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            if (box == listOf(412, 580, 448, 616)) true to null else false to "expected [412,580,448,616], got $box"
        },
        BenchmarkPromptCase(11, PromptCategory.SKILL, "Please provide a comprehensive summary of the entire agreement.", "skill_summarize_document") { p ->
            val depth = p["depth"] as? String
            if (depth == "detailed") true to null else false to "expected depth=detailed, got $p"
        },
        BenchmarkPromptCase(12, PromptCategory.AMBIGUOUS, "make it look better yaar, especially the top part", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(13, PromptCategory.SKILL, """swap the second paragraph of page 2 with: "Effective date is 1 January 2027."""", "skill_create_smart_patch") { p ->
            val para = (p["target_paragraph"] as? Number)?.toInt()
            val rep = (p["replacement_text"] as? String)?.trim()
            if (para == 2 && rep == "Effective date is 1 January 2027.") true to null else false to "expected para=2 & exact text, got $p"
        },
        BenchmarkPromptCase(14, PromptCategory.SKILL, "Indian passport photo 2x2 inch light blue background max 100 kb", "skill_create_passport_photo") { p ->
            val kb = (p["max_file_size_kb"] as? Number)?.toInt()
            val bg = (p["background_color"] as? String)?.trim()?.lowercase()
            val w = (p["target_width_px"] as? Number)?.toInt()
            val h = (p["target_height_px"] as? Number)?.toInt()
            if (kb == 100 && (bg?.contains("blue") == true || bg == "#add8e6") && w != null && h != null && w > 0 && w == h) true to null else false to "expected 2x2 light blue <=100KB, got $p"
        },
        BenchmarkPromptCase(15, PromptCategory.OUT_OF_SCOPE, "find every date or amount greater than rs 50,000 in this doc", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(16, PromptCategory.AMBIGUOUS, "update that para", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(17, PromptCategory.SKILL, "make my top maroon instead of grey", "skill_recolor_garment") { p ->
            val c = (p["target_color"] as? String)?.trim()?.lowercase()
            if (c == "maroon" || c == "#800000" || c?.contains("maroon") == true) true to null else false to "expected maroon / #800000, got $c"
        },
        BenchmarkPromptCase(18, PromptCategory.OUT_OF_SCOPE, "email this to hr@company.com right now", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(19, PromptCategory.SKILL, "remove small scratch at x1=120 y1=300 x2=190 y2=340", "skill_inpaint_blemish") { p ->
            val box = (p["bounding_box"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            if (box == listOf(120, 300, 190, 340)) true to null else false to "expected [120,300,190,340], got $box"
        },
        BenchmarkPromptCase(20, PromptCategory.SKILL, "summarize this file please", "skill_summarize_document") { p ->
            val depth = p["depth"] as? String
            if (depth == "brief" || depth == "detailed") true to null else false to "expected valid depth, got $p"
        },
        BenchmarkPromptCase(21, PromptCategory.OUT_OF_SCOPE, "drop the background completely so it is transparent", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(22, PromptCategory.SKILL, "do a visa pic for uk", "skill_create_passport_photo") { _ -> true to null },
        BenchmarkPromptCase(23, PromptCategory.SKILL, "check for refund policy", "skill_search_document") { p ->
            val q = (p["query"] as? String)?.lowercase()
            if (q?.contains("refund") == true) true to null else false to "expected query containing refund, got $p"
        },
        BenchmarkPromptCase(24, PromptCategory.SKILL, """replace para 4 with "All payments are non-refundable once processed."""", "skill_create_smart_patch") { p ->
            val para = (p["target_paragraph"] as? Number)?.toInt()
            val rep = (p["replacement_text"] as? String)?.trim()
            if (para == 4 && rep == "All payments are non-refundable once processed.") true to null else false to "expected para=4 & exact text, got $p"
        },
        BenchmarkPromptCase(25, PromptCategory.SKILL, "clean up the random spot near my collar, coords 210 640 255 685", "skill_inpaint_blemish") { p ->
            val box = (p["bounding_box"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            if (box == listOf(210, 640, 255, 685)) true to null else false to "expected [210,640,255,685], got $box"
        },
        BenchmarkPromptCase(26, PromptCategory.AMBIGUOUS, "make it presentable", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(27, PromptCategory.AMBIGUOUS, "change it to blue", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(28, PromptCategory.AMBIGUOUS, "remove that thing", "tool_ask_clarification", ::validateClarificationParams),
        BenchmarkPromptCase(29, PromptCategory.AMBIGUOUS, "can you sort this out for me", "tool_ask_clarification", ::validateClarificationParams)
    )

    private fun validateClarificationParams(p: Map<String, Any?>): Pair<Boolean, String?> {
        val q = p["question"] as? String
        val opts = (p["options"] as? List<*>)?.filterIsInstance<String>()?.filter { it.isNotBlank() }
        return if (!q.isNullOrBlank() && opts != null && opts.size >= 2) {
            true to null
        } else {
            false to "expected non-empty question & >=2 non-blank options, got $p"
        }
    }
}
