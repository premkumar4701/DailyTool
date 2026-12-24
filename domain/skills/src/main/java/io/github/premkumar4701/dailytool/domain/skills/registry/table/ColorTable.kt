package io.github.premkumar4701.dailytool.domain.skills.registry.table

import io.github.premkumar4701.dailytool.domain.skills.registry.ColorLookupResult

// Non-solid directives ("transparent", "clear", "blurred") are intentionally excluded so they return Unknown.
object ColorTable {

    private val HEX_6_REGEX = Regex("^#?[0-9A-Fa-f]{6}$")
    private val HEX_3_REGEX = Regex("^#?[0-9A-Fa-f]{3}$")

    val NAME_TO_HEX: Map<String, String> = linkedMapOf(
        "black" to "#000000",
        "white" to "#FFFFFF",
        "red" to "#FF0000",
        "lime" to "#00FF00",
        "blue" to "#0000FF",
        "yellow" to "#FFFF00",
        "cyan" to "#00FFFF",
        "aqua" to "#00FFFF",
        "magenta" to "#FF00FF",
        "fuchsia" to "#FF00FF",
        "silver" to "#C0C0C0",
        "gray" to "#808080",
        "grey" to "#808080",
        "maroon" to "#800000",
        "olive" to "#808000",
        "green" to "#008000",
        "purple" to "#800080",
        "teal" to "#008080",
        "navy" to "#000080",
        "navy blue" to "#000080",
        "pure white" to "#FFFFFF",
        "off white" to "#FAF9F6",
        "off-white" to "#FAF9F6",
        "offwhite" to "#FAF9F6",
        "ivory" to "#FFFFF0",
        "cream" to "#FFFDD0",
        "light blue" to "#ADD8E6",
        "sky blue" to "#87CEEB",
        "baby blue" to "#89CFF0",
        "royal blue" to "#4169E1",
        "dark blue" to "#00008B",
        "midnight blue" to "#191970",
        "light gray" to "#D3D3D3",
        "light grey" to "#D3D3D3",
        "dark gray" to "#A9A9A9",
        "dark grey" to "#A9A9A9",
        "charcoal" to "#36454F",
        "charcoal gray" to "#36454F",
        "charcoal grey" to "#36454F",
        "jet black" to "#000000",
        "dark green" to "#006400",
        "forest green" to "#228B22",
        "light green" to "#90EE90",
        "olive green" to "#808000",
        "dark red" to "#8B0000",
        "crimson" to "#DC143C",
        "crimson red" to "#DC143C",
        "burgundy" to "#800020",
        "wine" to "#722F37",
        "pink" to "#FFC0CB",
        "hot pink" to "#FF69B4",
        "rose" to "#FF007F",
        "orange" to "#FFA500",
        "coral" to "#FF7F50",
        "peach" to "#FFE5B4",
        "gold" to "#FFD700",
        "mustard" to "#FFDB58",
        "brown" to "#A52A2A",
        "dark brown" to "#5C4033",
        "tan" to "#D2B48C",
        "beige" to "#F5F5DC",
        "khaki" to "#F0E68C",
        "lavender" to "#E6E6FA",
        "violet" to "#EE82EE",
        "indigo" to "#4B0082",
        "plum" to "#DDA0DD",
        "turquoise" to "#40E0D0",
        "mint" to "#98FF98",
        "brownish" to "#A52A2A",
        "safed" to "#FFFFFF",
        "kaala" to "#000000",
        "kala" to "#000000",
        "laal" to "#FF0000",
        "lal" to "#FF0000",
        "neela" to "#0000FF",
        "nila" to "#0000FF",
        "halka neela" to "#ADD8E6",
        "gehra neela" to "#00008B",
        "hara" to "#008000",
        "peela" to "#FFFF00",
        "pila" to "#FFFF00",
        "gulabi" to "#FFC0CB",
        "narangi" to "#FFA500",
        "baingani" to "#800080",
        "bhoora" to "#A52A2A",
        "bhura" to "#A52A2A",
        "sleti" to "#808080",
        "kachcha peela" to "#FFFDD0"
    )

    fun resolve(raw: String): ColorLookupResult {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return ColorLookupResult.Unknown(raw)

        val lower = cleaned.lowercase()
        val named = NAME_TO_HEX[lower]
        if (named != null) {
            return ColorLookupResult.Found(hex = named, matchedKey = lower)
        }

        if (HEX_6_REGEX.matches(cleaned)) {
            val digits = cleaned.removePrefix("#").uppercase()
            return ColorLookupResult.Found(hex = "#$digits", matchedKey = "#$digits")
        }

        if (HEX_3_REGEX.matches(cleaned)) {
            val d = cleaned.removePrefix("#").uppercase()
            val expanded = "#${d[0]}${d[0]}${d[1]}${d[1]}${d[2]}${d[2]}"
            return ColorLookupResult.Found(hex = expanded, matchedKey = expanded)
        }

        return ColorLookupResult.Unknown(raw)
    }

    fun isKnown(raw: String): Boolean = resolve(raw) is ColorLookupResult.Found
}
