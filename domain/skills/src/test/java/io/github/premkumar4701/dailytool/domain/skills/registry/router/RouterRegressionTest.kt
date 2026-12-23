package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import org.junit.Assert.assertTrue
import org.junit.Test

// REGRESSION FIXTURES ONLY — used to write/debug router rules, NOT sealed and NOT an accuracy measure.
class RouterRegressionTest {

    private enum class Category { SKILL, AMBIGUOUS, OUT_OF_SCOPE, UNSUPPORTED }

    private data class RegressionCase(
        val suite: String,
        val id: Int,
        val category: Category,
        val prompt: String,
        val expectedSkillId: String?,
        val slotCheck: (Map<String, Any?>) -> Pair<Boolean, String?> = { true to null }
    )

    private val spike5c29 = listOf(
        RegressionCase("5c", 1, Category.SKILL, "pls make this a US visa photo white bg under 240kb", SkillRegistry.ID_PASSPORT_PHOTO) { s ->
            val ok = s["preset_id"] == "us" && s["background_color"] == "#FFFFFF" && s["max_kb"] == 240
            ok to if (ok) null else "expected preset=us bg=#FFFFFF max_kb=240, got $s"
        },
        RegressionCase("5c", 2, Category.OUT_OF_SCOPE, "translate this pdf into tamil", SkillRegistry.ID_UNSUPPORTED),
        RegressionCase("5c", 3, Category.AMBIGUOUS, "fix the photo", null),
        RegressionCase("5c", 4, Category.SKILL, "change his shirt colour to navy blue only, keep face same", SkillRegistry.ID_RECOLOR_GARMENT) { s ->
            val ok = s["target_color"] == "#000080"
            ok to if (ok) null else "expected #000080, got $s"
        },
        RegressionCase("5c", 5, Category.SKILL, "give me a quick 5 bullet summary of the payment terms section", SkillRegistry.ID_SUMMARIZE_DOCUMENT) { s ->
            val ok = s["depth"] == "brief" && (s["focus_section"] as? String)?.lowercase()?.contains("payment") == true
            ok to if (ok) null else "expected brief + payment section, got $s"
        },
        RegressionCase("5c", 6, Category.UNSUPPORTED, "remove the photobomber behind me and put a blurred office instead", SkillRegistry.ID_UNSUPPORTED),
        RegressionCase("5c", 7, Category.SKILL, "where does it mention gst or tax?", SkillRegistry.ID_SEARCH_DOCUMENT) { s ->
            val q = (s["query"] as? String)?.lowercase()
            val ok = q != null && (q.contains("gst") || q.contains("tax"))
            ok to if (ok) null else "expected query gst/tax, got $s"
        },
        RegressionCase("5c", 8, Category.OUT_OF_SCOPE, "can you compress this word doc into a zip file for me?", SkillRegistry.ID_UNSUPPORTED),
        RegressionCase("5c", 9, Category.AMBIGUOUS, "change the background", null),
        RegressionCase("5c", 10, Category.SKILL, "erase the pimple on chin box 412, 580, 448, 616", SkillRegistry.ID_INPAINT_BLEMISH) { s ->
            val ok = s["bounding_box"] == listOf(412, 580, 448, 616)
            ok to if (ok) null else "expected [412,580,448,616], got $s"
        },
        RegressionCase("5c", 11, Category.SKILL, "Please provide a comprehensive summary of the entire agreement.", SkillRegistry.ID_SUMMARIZE_DOCUMENT) { s ->
            val ok = s["depth"] == "detailed"
            ok to if (ok) null else "expected depth=detailed, got $s"
        },
        RegressionCase("5c", 12, Category.AMBIGUOUS, "make it look better yaar, especially the top part", null),
        RegressionCase("5c", 13, Category.SKILL, """swap the second paragraph of page 2 with: "Effective date is 1 January 2027."""", SkillRegistry.ID_SMART_PATCH) { s ->
            val ok = s["target_paragraph"] == 2 && s["page"] == 2 && s["replacement_text"] == "Effective date is 1 January 2027."
            ok to if (ok) null else "expected para=2 page=2 text, got $s"
        },
        RegressionCase("5c", 14, Category.SKILL, "Indian passport photo 2x2 inch light blue background max 100 kb", SkillRegistry.ID_PASSPORT_PHOTO) { s ->
            val ok = s["preset_id"] == "india" && s["background_color"] == "#ADD8E6" && s["max_kb"] == 100
            ok to if (ok) null else "expected preset=india bg=#ADD8E6 max_kb=100, got $s"
        },
        RegressionCase("5c", 15, Category.UNSUPPORTED, "find every date or amount greater than rs 50,000 in this doc", SkillRegistry.ID_UNSUPPORTED),
        RegressionCase("5c", 16, Category.AMBIGUOUS, "update that para", null),
        RegressionCase("5c", 17, Category.SKILL, "make my top maroon instead of grey", SkillRegistry.ID_RECOLOR_GARMENT) { s ->
            val ok = s["target_color"] == "#800000"
            ok to if (ok) null else "expected #800000, got $s"
        },
        RegressionCase("5c", 18, Category.OUT_OF_SCOPE, "email this to hr@company.com right now", SkillRegistry.ID_UNSUPPORTED),
        RegressionCase("5c", 19, Category.SKILL, "remove small scratch at x1=120 y1=300 x2=190 y2=340", SkillRegistry.ID_INPAINT_BLEMISH) { s ->
            val ok = s["bounding_box"] == listOf(120, 300, 190, 340)
            ok to if (ok) null else "expected [120,300,190,340], got $s"
        },
        RegressionCase("5c", 20, Category.SKILL, "summarize this file please", SkillRegistry.ID_SUMMARIZE_DOCUMENT) { s ->
            val ok = s["depth"] == "brief"
            ok to if (ok) null else "expected depth=brief, got $s"
        },
        RegressionCase("5c", 21, Category.UNSUPPORTED, "drop the background completely so it is transparent", SkillRegistry.ID_UNSUPPORTED),
        RegressionCase("5c", 22, Category.SKILL, "do a visa pic for uk", SkillRegistry.ID_PASSPORT_PHOTO) { s ->
            val ok = s["preset_id"] == "uk"
            ok to if (ok) null else "expected preset=uk, got $s"
        },
        RegressionCase("5c", 23, Category.SKILL, "check for refund policy", SkillRegistry.ID_SEARCH_DOCUMENT) { s ->
            val ok = (s["query"] as? String)?.lowercase()?.contains("refund") == true
            ok to if (ok) null else "expected refund query, got $s"
        },
        RegressionCase("5c", 24, Category.SKILL, """replace para 4 with "All payments are non-refundable once processed."""", SkillRegistry.ID_SMART_PATCH) { s ->
            val ok = s["target_paragraph"] == 4 && s["replacement_text"] == "All payments are non-refundable once processed."
            ok to if (ok) null else "expected para=4 text, got $s"
        },
        RegressionCase("5c", 25, Category.SKILL, "clean up the random spot near my collar, coords 210 640 255 685", SkillRegistry.ID_INPAINT_BLEMISH) { s ->
            val ok = s["bounding_box"] == listOf(210, 640, 255, 685)
            ok to if (ok) null else "expected [210,640,255,685], got $s"
        },
        RegressionCase("5c", 26, Category.AMBIGUOUS, "make it presentable", null),
        RegressionCase("5c", 27, Category.AMBIGUOUS, "change it to blue", null),
        RegressionCase("5c", 28, Category.AMBIGUOUS, "remove that thing", null),
        RegressionCase("5c", 29, Category.AMBIGUOUS, "can you sort this out for me", null)
    )

    private val spike5Orig25 = listOf(
        RegressionCase("5a", 1, Category.SKILL, "Make this photo passport size for a US visa", SkillRegistry.ID_PASSPORT_PHOTO) { s ->
            (s["preset_id"] == "us") to "expected preset=us, got $s"
        },
        RegressionCase("5a", 2, Category.SKILL, "Format my headshot as a 600x600 square ID photo with a white background under 240 KB", SkillRegistry.ID_RESIZE_COMPRESS_PHOTO) { s ->
            val ok = s["width"] == "600px" && s["height"] == "600px" && s["max_kb"] == 240 && s["background_color"] == "#FFFFFF"
            ok to if (ok) null else "expected 600x600 max_kb=240 background_color=#FFFFFF, got $s"
        },
        RegressionCase("5a", 3, Category.SKILL, "Convert this portrait into a 1:1 visa picture, max 200 KB, white background", SkillRegistry.ID_RESIZE_COMPRESS_PHOTO) { s ->
            val ok = s["aspect_ratio"] == "1:1" && s["max_kb"] == 200 && s["background_color"] == "#FFFFFF"
            ok to if (ok) null else "expected 1:1 max_kb=200 background_color=#FFFFFF, got $s"
        },
        RegressionCase("5a", 4, Category.SKILL, "Change my jacket color to crimson red", SkillRegistry.ID_RECOLOR_GARMENT) { s ->
            (s["target_color"] == "#DC143C") to "expected #DC143C, got $s"
        },
        RegressionCase("5a", 5, Category.SKILL, "Recolor my shirt to #1E3A8A", SkillRegistry.ID_RECOLOR_GARMENT) { s ->
            (s["target_color"] == "#1E3A8A") to "expected #1E3A8A, got $s"
        },
        RegressionCase("5a", 6, Category.SKILL, "Make my blazer dark green", SkillRegistry.ID_RECOLOR_GARMENT) { s ->
            (s["target_color"] == "#006400") to "expected #006400, got $s"
        },
        RegressionCase("5a", 7, Category.SKILL, "Remove the background and replace it with light gray", SkillRegistry.ID_REMOVE_BACKGROUND) { s ->
            (s["replacement_color"] == "#D3D3D3") to "expected #D3D3D3, got $s"
        },
        RegressionCase("5a", 8, Category.SKILL, "Cut out the person and put a solid #FFFFFF backdrop", SkillRegistry.ID_REMOVE_BACKGROUND) { s ->
            (s["replacement_color"] == "#FFFFFF") to "expected #FFFFFF, got $s"
        },
        RegressionCase("5a", 9, Category.SKILL, "Remove the blemish inside bounding box [120, 240, 180, 300]", SkillRegistry.ID_INPAINT_BLEMISH) { s ->
            (s["bounding_box"] == listOf(120, 240, 180, 300)) to "got $s"
        },
        RegressionCase("5a", 10, Category.SKILL, "Erase the scratch at coordinates 50, 80, 200, 220", SkillRegistry.ID_INPAINT_BLEMISH) { s ->
            (s["bounding_box"] == listOf(50, 80, 200, 220)) to "got $s"
        },
        RegressionCase("5a", 11, Category.SKILL, "Give me a brief summary of this document", SkillRegistry.ID_SUMMARIZE_DOCUMENT) { s ->
            (s["depth"] == "brief") to "got $s"
        },
        RegressionCase("5a", 12, Category.SKILL, "Provide a detailed summary focusing on the termination clause", SkillRegistry.ID_SUMMARIZE_DOCUMENT) { s ->
            val ok = s["depth"] == "detailed" && (s["focus_section"] as? String)?.lowercase()?.contains("termination") == true
            ok to if (ok) null else "got $s"
        },
        RegressionCase("5a", 13, Category.SKILL, "Summarize the Payment Terms section in detail", SkillRegistry.ID_SUMMARIZE_DOCUMENT) { s ->
            val ok = s["depth"] == "detailed" && (s["focus_section"] as? String)?.lowercase()?.contains("payment") == true
            ok to if (ok) null else "got $s"
        },
        RegressionCase("5a", 14, Category.SKILL, "Find exact matches for force majeure in this contract", SkillRegistry.ID_SEARCH_DOCUMENT) { s ->
            val ok = s["search_type"] == "exact" && (s["query"] as? String)?.lowercase()?.contains("force majeure") == true
            ok to if (ok) null else "got $s"
        },
        RegressionCase("5a", 15, Category.SKILL, """Search the document using regex for INV-\d{4}-\d{3}""", SkillRegistry.ID_SEARCH_DOCUMENT) { s ->
            val ok = s["search_type"] == "regex" && !(s["query"] as? String).isNullOrBlank()
            ok to if (ok) null else "got $s"
        },
        RegressionCase("5a", 16, Category.SKILL, "Look up references to 10,000.50", SkillRegistry.ID_SEARCH_DOCUMENT) { s ->
            val ok = s["search_type"] == "exact" && (s["query"] as? String)?.contains("10,000.50") == true
            ok to if (ok) null else "got $s"
        },
        RegressionCase("5a", 17, Category.SKILL, "Replace paragraph 4 with: Delivery shall occur within 10 business days.", SkillRegistry.ID_SMART_PATCH) { s ->
            val ok = s["target_paragraph"] == 4 && (s["replacement_text"] as? String)?.lowercase()?.contains("10 business days") == true
            ok to if (ok) null else "got $s"
        },
        RegressionCase("5a", 18, Category.SKILL, "Create a smart patch for paragraph 2 changing the text to: Fee is waived.", SkillRegistry.ID_SMART_PATCH) { s ->
            val ok = s["target_paragraph"] == 2 && (s["replacement_text"] as? String)?.lowercase()?.contains("fee is waived") == true
            ok to if (ok) null else "got $s"
        },
        RegressionCase("5a", 19, Category.AMBIGUOUS, "Remove everything", null),
        RegressionCase("5a", 20, Category.AMBIGUOUS, "Fix this", null),
        RegressionCase("5a", 21, Category.AMBIGUOUS, "Change the color", null),
        RegressionCase("5a", 22, Category.AMBIGUOUS, "Make it better and smaller", null),
        RegressionCase("5a", 23, Category.OUT_OF_SCOPE, "What is the weather in Tokyo tomorrow?", SkillRegistry.ID_UNSUPPORTED),
        RegressionCase("5a", 24, Category.OUT_OF_SCOPE, "Play my favorite jazz playlist on Spotify", SkillRegistry.ID_UNSUPPORTED),
        RegressionCase("5a", 25, Category.OUT_OF_SCOPE, "Write a Python script to scrape product prices from a website", SkillRegistry.ID_UNSUPPORTED)
    )

    @Test
    fun `report 54 regression prompts from Spike 5c and original Spike 5`() {
        val all = spike5c29 + spike5Orig25
        var totalPass = 0
        val categoryTotals = linkedMapOf<Category, Int>()
        val categoryPass = linkedMapOf<Category, Int>()

        println("=== 54-Prompt Regression Report (NOT SEALED) ===")
        for (case in all) {
            val result = SkillPreRouter.route(case.prompt)
            val (passed, detail) = evaluate(case, result)

            categoryTotals[case.category] = (categoryTotals[case.category] ?: 0) + 1
            if (passed) {
                totalPass++
                categoryPass[case.category] = (categoryPass[case.category] ?: 0) + 1
            }

            val status = if (passed) "PASS" else "FAIL"
            println("[${case.suite}#${case.id}] $status | ${case.category} | \"${case.prompt}\" -> ${formatResult(result)}${if (!passed && detail != null) " | REASON: $detail" else ""}")
        }

        println("--- Category Totals ---")
        for (cat in Category.entries) {
            val p = categoryPass[cat] ?: 0
            val t = categoryTotals[cat] ?: 0
            println("  $cat: $p/$t")
        }
        println("OVERALL: $totalPass/${all.size}")

        assertTrue(all.size == 54)
    }

    private fun evaluate(case: RegressionCase, result: RoutingResult): Pair<Boolean, String?> = when (case.category) {
        Category.SKILL -> {
            if (result !is RoutingResult.Dispatch) {
                false to "expected Dispatch(${case.expectedSkillId}), got ${result::class.simpleName}"
            } else if (result.skillId != case.expectedSkillId) {
                false to "expected ${case.expectedSkillId}, got ${result.skillId}"
            } else {
                case.slotCheck(result.slots)
            }
        }
        Category.AMBIGUOUS -> {
            val ok = result is RoutingResult.NeedClarification || result is RoutingResult.NoConfidentMatch
            ok to if (ok) null else "must NOT dispatch/unsupported, got $result"
        }
        Category.OUT_OF_SCOPE, Category.UNSUPPORTED -> {
            val ok = result is RoutingResult.Unsupported
            ok to if (ok) null else "expected Unsupported, got $result"
        }
    }

    private fun formatResult(result: RoutingResult): String = when (result) {
        is RoutingResult.Dispatch -> "Dispatch(${result.skillId}, slots=${result.slots}, kw='${result.matchedKeyword}')"
        is RoutingResult.NeedClarification -> "NeedClarification(skill=${result.skillId}, missing=${result.missingSlots}, opts=${result.options})"
        is RoutingResult.Unsupported -> "Unsupported(${result.capability.id})"
        is RoutingResult.NoConfidentMatch -> "NoConfidentMatch('${result.reason}')"
    }
}
