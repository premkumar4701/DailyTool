package io.github.premkumar4701.dailytool.domain.skills

import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.PatchEligibility
import io.github.premkumar4701.dailytool.core.storage.search.checkPatchEligibility
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillDispatchMetadata
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

const val SMART_PATCH_MAX_REPLACEMENT_CHARS = 5_000
const val SMART_PATCH_MAX_ACCEPTED_PATCHES = 50
const val SMART_PATCH_EDITED_COPY_NOTICE =
    "This is an edited COPY of the extracted text; the original file's layout and formatting are not preserved."

enum class SmartPatchRefusalCode {
    PARAGRAPH_NOT_FOUND,
    EMPTY_REPLACEMENT,
    REPLACEMENT_TOO_LONG,
    OCR_ONLY,
}

enum class DiffOp {
    EQUAL,
    DELETE,
    INSERT,
}

data class DiffToken(
    val op: DiffOp,
    val text: String,
)

/**
 * Word-level diff helper using LCS (with a bounded prefix/middle/suffix fallback
 * for very large paragraphs so memory/time stay strictly bounded).
 */
object WordDiffBuilder {
    private val WORD_SPLIT_REGEX = Regex("""\S+""")
    private const val MAX_LCS_CELLS = 40_000

    fun tokenize(text: String): List<String> =
        WORD_SPLIT_REGEX.findAll(text).map { it.value }.toList()

    fun diffWords(before: String, after: String): List<DiffToken> {
        val a = tokenize(before)
        val b = tokenize(after)
        if (a.isEmpty() && b.isEmpty()) return emptyList()
        if (a.isEmpty()) return b.map { DiffToken(DiffOp.INSERT, it) }
        if (b.isEmpty()) return a.map { DiffToken(DiffOp.DELETE, it) }

        // Trim common prefix and suffix first to shrink the LCS table.
        var prefix = 0
        val minLen = minOf(a.size, b.size)
        while (prefix < minLen && a[prefix] == b[prefix]) prefix++

        var aEnd = a.size
        var bEnd = b.size
        while (aEnd > prefix && bEnd > prefix && a[aEnd - 1] == b[bEnd - 1]) {
            aEnd--
            bEnd--
        }

        val out = ArrayList<DiffToken>(a.size + b.size)
        for (i in 0 until prefix) out.add(DiffToken(DiffOp.EQUAL, a[i]))

        val midA = a.subList(prefix, aEnd)
        val midB = b.subList(prefix, bEnd)
        val cells = midA.size.toLong() * midB.size.toLong()

        if (midA.isEmpty()) {
            midB.forEach { out.add(DiffToken(DiffOp.INSERT, it)) }
        } else if (midB.isEmpty()) {
            midA.forEach { out.add(DiffToken(DiffOp.DELETE, it)) }
        } else if (cells <= MAX_LCS_CELLS) {
            out.addAll(lcsDiff(midA, midB))
        } else {
            // Bounded fallback for very large paragraphs.
            midA.forEach { out.add(DiffToken(DiffOp.DELETE, it)) }
            midB.forEach { out.add(DiffToken(DiffOp.INSERT, it)) }
        }

        for (i in aEnd until a.size) out.add(DiffToken(DiffOp.EQUAL, a[i]))
        return out
    }

    private fun lcsDiff(a: List<String>, b: List<String>): List<DiffToken> {
        val m = a.size
        val n = b.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }
        val out = ArrayList<DiffToken>(m + n)
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                a[i] == b[j] -> {
                    out.add(DiffToken(DiffOp.EQUAL, a[i]))
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    out.add(DiffToken(DiffOp.DELETE, a[i]))
                    i++
                }
                else -> {
                    out.add(DiffToken(DiffOp.INSERT, b[j]))
                    j++
                }
            }
        }
        while (i < m) out.add(DiffToken(DiffOp.DELETE, a[i++]))
        while (j < n) out.add(DiffToken(DiffOp.INSERT, b[j++]))
        return out
    }

    fun formatDiff(tokens: List<DiffToken>): String = buildString {
        for (i in tokens.indices) {
            if (i > 0) append(' ')
            val t = tokens[i]
            when (t.op) {
                DiffOp.EQUAL -> append(t.text)
                DiffOp.DELETE -> append("[-").append(t.text).append("-]")
                DiffOp.INSERT -> append("[+").append(t.text).append("+]")
            }
        }
    }
}

/**
 * Heuristic matching extracted table rows from `SaxDocxExtractor` and `OcrTextLayout`
 * (cells joined with `" | "`).
 */
fun isLikelyTableRow(text: String): Boolean {
    val trimmed = text.trim()
    return trimmed.contains(" | ") && trimmed.split(" | ").size >= 2
}

data class PatchProposal(
    val paragraphIndex: Int,
    val requestedParagraph: Int,
    val requestedPage: Int?,
    val resolvedFromPageLocal: Boolean,
    val pageNum: Int,
    val pageKind: PageKind,
    val beforeText: String,
    val afterText: String,
    val diffTokens: List<DiffToken>,
    val diffText: String,
    val warnings: List<String>,
    val locationLabel: String,
    val copyNotice: String = SMART_PATCH_EDITED_COPY_NOTICE,
)

sealed interface SmartPatchOutcome {
    data class Proposed(val proposal: PatchProposal) : SmartPatchOutcome, SkillDispatchMetadata {
        override val warnings: List<String>
            get() = proposal.warnings

        override val notices: List<SkillNotice>
            get() = listOf(SkillNotice.EditedCopy)
    }

    data class RefusedOcrOnly(
        val paragraphIndex: Int,
        val pageNum: Int,
        val pageKind: PageKind,
        val suggestedText: String,
        val reason: String,
        val copyOnly: Boolean = true,
    ) : SmartPatchOutcome, SkillDispatchMetadata {
        override val warnings: List<String>
            get() = emptyList()

        override val notices: List<SkillNotice>
            get() = listOf(SkillNotice.OcrCopyOnly)
    }

    data class Refused(
        val code: SmartPatchRefusalCode,
        val message: String,
    ) : SmartPatchOutcome
}

/**
 * Creates non-destructive paragraph replacement proposals (`skill_create_smart_patch`).
 * Original files are never modified; accepted patches live in [PatchSession] and export
 * as a new edited copy via [DocumentExporter].
 */
class SmartPatchSkill(
    private val maxReplacementChars: Int = SMART_PATCH_MAX_REPLACEMENT_CHARS,
) {
    fun propose(
        paragraphs: List<DocumentParagraph>,
        targetParagraph: Int,
        replacementText: String,
        page: Int? = null,
    ): SmartPatchOutcome {
        val cleanedReplacement = replacementText.trim()
        if (cleanedReplacement.isEmpty()) {
            return SmartPatchOutcome.Refused(
                code = SmartPatchRefusalCode.EMPTY_REPLACEMENT,
                message = "Replacement text cannot be empty."
            )
        }
        if (cleanedReplacement.length > maxReplacementChars) {
            return SmartPatchOutcome.Refused(
                code = SmartPatchRefusalCode.REPLACEMENT_TOO_LONG,
                message = "Replacement text is ${cleanedReplacement.length} characters (maximum allowed is $maxReplacementChars)."
            )
        }
        if (paragraphs.isEmpty()) {
            return SmartPatchOutcome.Refused(
                code = SmartPatchRefusalCode.PARAGRAPH_NOT_FOUND,
                message = "Document has 0 extractable paragraphs."
            )
        }

        val sortedAll = paragraphs.sortedBy { it.index }
        val resolvedFromPageLocal: Boolean
        val target: DocumentParagraph

        if (page != null) {
            val pageParas = sortedAll.filter { it.pageNum == page }
            if (pageParas.isEmpty()) {
                val distinctPages = sortedAll.map { it.pageNum }.distinct().size
                val kindWord = if (sortedAll.first().kind == PageKind.SECTION) "sections" else "pages"
                return SmartPatchOutcome.Refused(
                    code = SmartPatchRefusalCode.PARAGRAPH_NOT_FOUND,
                    message = "Page/section $page was not found (document has $distinctPages $kindWord and ${sortedAll.size} paragraphs)."
                )
            }
            val local = if (targetParagraph >= 1) pageParas.getOrNull(targetParagraph - 1) else null
            if (local == null) {
                val kindLabel = if (pageParas.first().kind == PageKind.SECTION) "Section" else "Page"
                return SmartPatchOutcome.Refused(
                    code = SmartPatchRefusalCode.PARAGRAPH_NOT_FOUND,
                    message = "$kindLabel $page has ${pageParas.size} paragraph(s); paragraph #$targetParagraph was not found (total document paragraphs: ${sortedAll.size})."
                )
            }
            target = local
            resolvedFromPageLocal = true
        } else {
            val global = sortedAll.firstOrNull { it.index == targetParagraph }
            if (global == null) {
                return SmartPatchOutcome.Refused(
                    code = SmartPatchRefusalCode.PARAGRAPH_NOT_FOUND,
                    message = "Paragraph #$targetParagraph was not found (document has ${sortedAll.size} paragraphs, indexed 1..${sortedAll.last().index})."
                )
            }
            target = global
            resolvedFromPageLocal = false
        }

        // Enforce existing OCR-only type-system guard.
        when (val eligibility = target.checkPatchEligibility()) {
            is PatchEligibility.RefusedOcrOnly -> return SmartPatchOutcome.RefusedOcrOnly(
                paragraphIndex = target.index,
                pageNum = target.pageNum,
                pageKind = target.kind,
                suggestedText = cleanedReplacement,
                reason = "${eligibility.reason} You can copy the suggested text below instead.",
                copyOnly = true,
            )
            is PatchEligibility.Allowed -> Unit
        }

        val warnings = mutableListOf<String>()
        val kindLabel = if (target.kind == PageKind.SECTION) "Section" else "Page"
        if (resolvedFromPageLocal) {
            warnings.add(
                "Resolved $kindLabel ${target.pageNum} paragraph #$targetParagraph to global paragraph #${target.index}."
            )
        }
        if (isLikelyTableRow(target.text)) {
            warnings.add(
                "Paragraph is inside a table row; cell structure is flattened in the edited copy."
            )
        }

        val diffTokens = WordDiffBuilder.diffWords(target.text, cleanedReplacement)
        val locationLabel = if (resolvedFromPageLocal) {
            "$kindLabel ${target.pageNum}, paragraph #${target.index} (local #$targetParagraph)"
        } else {
            "$kindLabel ${target.pageNum}, paragraph #${target.index}"
        }

        return SmartPatchOutcome.Proposed(
            PatchProposal(
                paragraphIndex = target.index,
                requestedParagraph = targetParagraph,
                requestedPage = page,
                resolvedFromPageLocal = resolvedFromPageLocal,
                pageNum = target.pageNum,
                pageKind = target.kind,
                beforeText = target.text,
                afterText = cleanedReplacement,
                diffTokens = diffTokens,
                diffText = WordDiffBuilder.formatDiff(diffTokens),
                warnings = warnings,
                locationLabel = locationLabel,
            )
        )
    }
}

data class AcceptedPatch(
    val paragraphIndex: Int,
    val pageNum: Int,
    val pageKind: PageKind,
    val beforeText: String,
    val afterText: String,
    val acceptedAtMs: Long,
)

/**
 * Session-scoped list of accepted patches with apply order, undo/redo stacks,
 * a hard cap of [maxPatches] (default 50), and atomic binary persistence inside
 * the session cache directory (no reflection / Gson dependency).
 */
class PatchSession(
    private val maxPatches: Int = SMART_PATCH_MAX_ACCEPTED_PATCHES,
    private val storageFile: File? = null,
) {
    private val undoStack = ArrayList<AcceptedPatch>()
    private val redoStack = ArrayList<AcceptedPatch>()

    init {
        if (storageFile != null && storageFile.isFile) {
            loadFromFile(storageFile)
        }
    }

    val acceptedPatches: List<AcceptedPatch>
        get() = undoStack.toList()

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    fun accept(proposal: PatchProposal, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (undoStack.size >= maxPatches) {
            return false
        }
        undoStack.add(
            AcceptedPatch(
                paragraphIndex = proposal.paragraphIndex,
                pageNum = proposal.pageNum,
                pageKind = proposal.pageKind,
                beforeText = proposal.beforeText,
                afterText = proposal.afterText,
                acceptedAtMs = nowMs,
            )
        )
        redoStack.clear()
        persistIfConfigured()
        return true
    }

    fun undo(): AcceptedPatch? {
        if (undoStack.isEmpty()) return null
        val removed = undoStack.removeAt(undoStack.lastIndex)
        redoStack.add(removed)
        persistIfConfigured()
        return removed
    }

    fun redo(): AcceptedPatch? {
        if (redoStack.isEmpty()) return null
        val restored = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(restored)
        persistIfConfigured()
        return restored
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        storageFile?.delete()
    }

    fun applyTo(paragraphs: List<DocumentParagraph>): List<DocumentParagraph> {
        if (undoStack.isEmpty()) return paragraphs
        val latestByIndex = LinkedHashMap<Int, String>()
        for (patch in undoStack) {
            latestByIndex[patch.paragraphIndex] = patch.afterText
        }
        return paragraphs.map { p ->
            val replacement = latestByIndex[p.index]
            if (replacement != null) p.copy(text = replacement) else p
        }
    }

    private fun persistIfConfigured() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            DataOutputStream(FileOutputStream(tmp)).use { dos ->
                dos.writeInt(FORMAT_VERSION)
                writePatchList(dos, undoStack)
                writePatchList(dos, redoStack)
                dos.flush()
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Throwable) {
            // Best effort session cache persistence.
        }
    }

    private fun loadFromFile(file: File) {
        try {
            DataInputStream(FileInputStream(file)).use { dis ->
                val version = dis.readInt()
                if (version != FORMAT_VERSION) return
                val loadedUndo = readPatchList(dis)
                val loadedRedo = readPatchList(dis)
                undoStack.clear()
                redoStack.clear()
                undoStack.addAll(loadedUndo.take(maxPatches))
                redoStack.addAll(loadedRedo.take(maxPatches))
            }
        } catch (_: Throwable) {
            undoStack.clear()
            redoStack.clear()
        }
    }

    private fun writePatchList(dos: DataOutputStream, list: List<AcceptedPatch>) {
        dos.writeInt(list.size)
        for (p in list) {
            dos.writeInt(p.paragraphIndex)
            dos.writeInt(p.pageNum)
            dos.writeUTF(p.pageKind.name)
            dos.writeUTF(p.beforeText)
            dos.writeUTF(p.afterText)
            dos.writeLong(p.acceptedAtMs)
        }
    }

    private fun readPatchList(dis: DataInputStream): List<AcceptedPatch> {
        val count = dis.readInt().coerceIn(0, 1_000)
        val out = ArrayList<AcceptedPatch>(count)
        repeat(count) {
            val idx = dis.readInt()
            val pageNum = dis.readInt()
            val kindName = dis.readUTF()
            val kind = if (kindName == PageKind.SECTION.name) PageKind.SECTION else PageKind.PAGE
            val before = dis.readUTF()
            val after = dis.readUTF()
            val ts = dis.readLong()
            out.add(AcceptedPatch(idx, pageNum, kind, before, after, ts))
        }
        return out
    }

    companion object {
        private const val FORMAT_VERSION = 1
    }
}

enum class DocumentExportFormat(val extension: String, val mimeType: String) {
    TXT("txt", "text/plain"),
    MARKDOWN("md", "text/markdown"),
}

data class DocumentExportResult(
    val content: String,
    val suggestedFileName: String,
    val format: DocumentExportFormat,
    val appliedPatchCount: Int,
    val notice: String = SMART_PATCH_EDITED_COPY_NOTICE,
)

/**
 * Exports extracted (and optionally patched) paragraphs as normalized TXT (Tier 1)
 * or Markdown (Tier 2: headings, lists, and consecutive table rows as Markdown tables).
 * Tier 3 PDF export is intentionally left for the next task.
 */
object DocumentExporter {
    private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.+)$""")
    private val LIST_ITEM_REGEX = Regex("""^(\s*)(?:[-*•]|\d+\.)\s+(.+)$""")

    fun suggestedExportName(sourceFileName: String?, format: DocumentExportFormat): String {
        val base = sourceFileName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.substringBeforeLast('.')
            ?.ifBlank { "document" }
            ?: "document"
        val cleanBase = if (base.endsWith("_edited")) base else "${base}_edited"
        return "$cleanBase.${format.extension}"
    }

    fun export(
        paragraphs: List<DocumentParagraph>,
        format: DocumentExportFormat,
        sourceFileName: String? = null,
        appliedPatchCount: Int = 0,
    ): DocumentExportResult {
        val ordered = paragraphs.sortedBy { it.index }
        val content = when (format) {
            DocumentExportFormat.TXT -> exportTxt(ordered)
            DocumentExportFormat.MARKDOWN -> exportMarkdown(ordered)
        }
        return DocumentExportResult(
            content = content,
            suggestedFileName = suggestedExportName(sourceFileName, format),
            format = format,
            appliedPatchCount = appliedPatchCount,
            notice = SMART_PATCH_EDITED_COPY_NOTICE,
        )
    }

    private fun exportTxt(paragraphs: List<DocumentParagraph>): String {
        val blocks = ArrayList<String>(paragraphs.size)
        for (p in paragraphs) {
            val trimmed = p.text.replace("\r\n", "\n").replace('\r', '\n').trim()
            if (trimmed.isEmpty()) continue
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                blocks.add(headingMatch.groupValues[2].trim())
            } else {
                blocks.add(trimmed)
            }
        }
        return blocks.joinToString("\n\n").let { if (it.isEmpty()) "" else "$it\n" }
    }

    private fun exportMarkdown(paragraphs: List<DocumentParagraph>): String {
        val blocks = ArrayList<String>()
        var i = 0
        while (i < paragraphs.size) {
            val text = paragraphs[i].text.replace("\r\n", "\n").replace('\r', '\n').trim()
            if (text.isEmpty()) {
                i++
                continue
            }
            if (isLikelyTableRow(text)) {
                val rows = ArrayList<List<String>>()
                while (i < paragraphs.size) {
                    val rowText = paragraphs[i].text.replace("\r\n", "\n").replace('\r', '\n').trim()
                    if (!isLikelyTableRow(rowText)) break
                    rows.add(rowText.split(" | ").map { it.trim() })
                    i++
                }
                blocks.add(renderMarkdownTable(rows))
                continue
            }
            val headingMatch = HEADING_REGEX.matchEntire(text)
            if (headingMatch != null) {
                blocks.add("${headingMatch.groupValues[1]} ${headingMatch.groupValues[2].trim()}")
                i++
                continue
            }
            if (LIST_ITEM_REGEX.matchEntire(text) != null) {
                val listLines = ArrayList<String>()
                while (i < paragraphs.size) {
                    val line = paragraphs[i].text.replace("\r\n", "\n").replace('\r', '\n').trimEnd()
                    if (line.isBlank() || LIST_ITEM_REGEX.matchEntire(line) == null) break
                    listLines.add(line)
                    i++
                }
                blocks.add(listLines.joinToString("\n"))
                continue
            }
            blocks.add(text)
            i++
        }
        return blocks.joinToString("\n\n").let { if (it.isEmpty()) "" else "$it\n" }
    }

    private fun renderMarkdownTable(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val colCount = rows.maxOf { it.size }.coerceAtLeast(1)
        val sb = StringBuilder()
        fun appendRow(cells: List<String>) {
            sb.append('|')
            for (c in 0 until colCount) {
                val cell = cells.getOrElse(c) { "" }.replace("|", "\\|")
                sb.append(' ').append(cell).append(" |")
            }
        }
        appendRow(rows[0])
        sb.append('\n')
        sb.append('|')
        repeat(colCount) { sb.append(" --- |") }
        for (r in 1 until rows.size) {
            sb.append('\n')
            appendRow(rows[r])
        }
        return sb.toString()
    }
}
