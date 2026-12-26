package io.github.premkumar4701.dailytool.core.storage.search

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Outcome of validating a user-supplied regex before running it against indexed pages.
 */
sealed interface RegexValidationResult {
    data class Valid(val pattern: Pattern) : RegexValidationResult
    data class Invalid(val reason: SearchErrorReason) : RegexValidationResult
}

/**
 * Internal abort thrown from [CancellableCharSequence] when regex matching exceeds its time
 * budget or cancellation is requested.
 */
class RegexAbortException(
    val timedOut: Boolean
) : RuntimeException(
    if (timedOut) "Regex search timed out." else "Regex search was cancelled."
)

/**
 * Wraps a [CharSequence] so Java/Kotlin regex backtracking checks cancellation and wall-clock
 * deadlines periodically inside `charAt()` without spawning unkillable threads.
 */
class CancellableCharSequence(
    private val delegate: CharSequence,
    private val deadlineNs: Long,
    private val isCancelled: () -> Boolean = { false },
    private val checkIntervalMask: Int = 1023,
    private val nowNs: () -> Long = System::nanoTime
) : CharSequence {
    private var ops = 0

    override val length: Int
        get() = delegate.length

    override fun get(index: Int): Char {
        if ((ops++ and checkIntervalMask) == 0) {
            if (isCancelled()) {
                throw RegexAbortException(timedOut = false)
            }
            if (nowNs() > deadlineNs) {
                throw RegexAbortException(timedOut = true)
            }
        }
        return delegate[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        delegate.subSequence(startIndex, endIndex)

    override fun toString(): String = delegate.toString()
}

data class PageRegexMatches(
    val matchCount: Int,
    val matchedValues: List<String>,
    val firstMatchStart: Int,
    val firstMatchEnd: Int
)

/**
 * Guards regex search against syntax errors and catastrophic backtracking (ReDoS), and extracts
 * guaranteed literal anchor fragments usable as safe FTS5 candidate filters.
 */
object RegexSearchSafety {
    private const val MIN_ANCHOR_LENGTH = 3
    private const val MAX_ANCHORS = 4

    fun validatePattern(
        rawPattern: String,
        maxLength: Int = SearchDefaults.MAX_REGEX_PATTERN_LENGTH
    ): RegexValidationResult {
        if (rawPattern.isEmpty()) {
            return RegexValidationResult.Invalid(
                SearchErrorReason.EmptyQuery("Regex pattern cannot be empty.")
            )
        }
        if (rawPattern.length > maxLength) {
            return RegexValidationResult.Invalid(
                SearchErrorReason.UnsafeRegex("Regex pattern is too long (max $maxLength characters).")
            )
        }
        val compiled = try {
            Pattern.compile(rawPattern)
        } catch (e: PatternSyntaxException) {
            return RegexValidationResult.Invalid(
                SearchErrorReason.InvalidPattern(
                    "Invalid regex pattern: ${e.description ?: "syntax error"}"
                )
            )
        }

        detectUnsafeConstruct(rawPattern)?.let { reason ->
            return RegexValidationResult.Invalid(SearchErrorReason.UnsafeRegex(reason))
        }

        return RegexValidationResult.Valid(compiled)
    }

    /**
     * Static check for common catastrophic-backtracking constructs:
     * - Nested quantifiers like `(a+)+`, `(.*)*`, `(a{2,})+`, `(a|b+)*`
     * - Backreferences combined with unbounded quantifiers
     * - Three or more unbounded wildcards (`.*.*.*`)
     */
    private fun detectUnsafeConstruct(pattern: String): String? {
        data class GroupFrame(var hasQuantifier: Boolean = false, var hasAlternation: Boolean = false)

        val stack = ArrayDeque<GroupFrame>()
        stack.addLast(GroupFrame())
        var inCharClass = false
        var wildcardRuns = 0
        var hasBackreference = false
        var i = 0

        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                if (i + 1 < pattern.length) {
                    val next = pattern[i + 1]
                    if (!inCharClass && next in '1'..'9') {
                        hasBackreference = true
                    }
                    i += 2
                    continue
                }
                i++
                continue
            }

            if (inCharClass) {
                if (ch == ']') inCharClass = false
                i++
                continue
            }

            when (ch) {
                '[' -> inCharClass = true
                '(' -> {
                    stack.addLast(GroupFrame())
                    // Skip non-capturing / lookaround prefixes like (?:, (?=, (?!, (?<=, (?<!
                    if (i + 2 < pattern.length && pattern[i + 1] == '?') {
                        i += when {
                            pattern[i + 2] == ':' || pattern[i + 2] == '=' || pattern[i + 2] == '!' -> 3
                            i + 3 < pattern.length && pattern[i + 2] == '<' &&
                                (pattern[i + 3] == '=' || pattern[i + 3] == '!') -> 4
                            else -> 1
                        }
                        continue
                    }
                }
                ')' -> {
                    if (stack.size > 1) {
                        val closed = stack.removeLast()
                        val (quantEnd, isRepeating, isVariable) = readQuantifierAfter(pattern, i + 1)
                        if (isRepeating && (closed.hasQuantifier || closed.hasAlternation)) {
                            return "Regex pattern rejected: nested or alternating quantifier may cause catastrophic backtracking."
                        }
                        if (isVariable) {
                            stack.last().hasQuantifier = true
                        }
                        i = quantEnd
                        continue
                    }
                }
                '|' -> stack.last().hasAlternation = true
                '*', '+' -> {
                    stack.last().hasQuantifier = true
                    if (i > 0 && pattern[i - 1] == '.') {
                        wildcardRuns++
                        if (wildcardRuns >= 3) {
                            return "Regex pattern rejected: too many unbounded wildcards (.* or .+) in one pattern."
                        }
                    }
                }
                '{' -> {
                    val (braceEnd, _, isVariable) = parseBraceQuantifier(pattern, i)
                    if (braceEnd > i) {
                        if (isVariable) {
                            stack.last().hasQuantifier = true
                        }
                        i = braceEnd
                        continue
                    }
                }
            }
            i++
        }

        if (hasBackreference && stack.any { it.hasQuantifier }) {
            return "Regex pattern rejected: backreferences combined with quantifiers may cause catastrophic backtracking."
        }
        return null
    }

    /**
     * Extracts guaranteed alphanumeric literal runs (length >= [MIN_ANCHOR_LENGTH]) at top-level
     * outside character classes, alternations, and optional/zero-count quantifiers.
     * Used strictly to build a safe FTS5 candidate filter — never guarantees final match on its own.
     */
    fun extractLiteralAnchors(pattern: String): List<String> {
        val anchors = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var inCharClass = false
        var hasTopLevelAlternation = false

        // Quick pass to detect top-level alternation (e.g. "foo|bar").
        var scanIdx = 0
        var scanDepth = 0
        var scanClass = false
        while (scanIdx < pattern.length) {
            val c = pattern[scanIdx]
            if (c == '\\') {
                scanIdx += 2
                continue
            }
            if (scanClass) {
                if (c == ']') scanClass = false
            } else {
                when (c) {
                    '[' -> scanClass = true
                    '(' -> scanDepth++
                    ')' -> if (scanDepth > 0) scanDepth--
                    '|' -> if (scanDepth == 0) {
                        hasTopLevelAlternation = true
                        break
                    }
                }
            }
            scanIdx++
        }
        if (hasTopLevelAlternation) return emptyList()

        fun flush() {
            if (current.length >= MIN_ANCHOR_LENGTH) {
                anchors += current.toString()
            }
            current.setLength(0)
        }

        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                flush()
                i += 2
                continue
            }
            if (inCharClass) {
                if (ch == ']') inCharClass = false
                i++
                continue
            }
            when (ch) {
                '[' -> {
                    flush()
                    inCharClass = true
                }
                '(' -> {
                    flush()
                    depth++
                }
                ')' -> {
                    flush()
                    if (depth > 0) depth--
                }
                '^', '$', '.', '*', '+', '?', '{', '}', '|' -> flush()
                else -> {
                    if (depth == 0 && ch.isLetterOrDigit()) {
                        val nextOptional = isCharFollowedByZeroQuantifier(pattern, i + 1)
                        if (nextOptional) {
                            flush()
                        } else {
                            current.append(ch)
                        }
                    } else {
                        flush()
                    }
                }
            }
            i++
        }
        flush()

        return anchors
            .distinctBy { it.lowercase() }
            .sortedByDescending { it.length }
            .take(MAX_ANCHORS)
    }

    /**
     * Runs [pattern] against [text] guarded by [CancellableCharSequence].
     */
    fun findSafeMatches(
        pattern: Pattern,
        text: String,
        deadlineNs: Long,
        isCancelled: () -> Boolean,
        maxValuesPerPage: Int = 10,
        checkIntervalMask: Int = 1023
    ): PageRegexMatches {
        val guarded = CancellableCharSequence(
            delegate = text,
            deadlineNs = deadlineNs,
            isCancelled = isCancelled,
            checkIntervalMask = checkIntervalMask
        )
        val matcher = pattern.matcher(guarded)
        var count = 0
        val values = mutableListOf<String>()
        var firstStart = -1
        var firstEnd = -1

        while (matcher.find()) {
            if (isCancelled()) throw RegexAbortException(timedOut = false)
            if (System.nanoTime() > deadlineNs) throw RegexAbortException(timedOut = true)

            if (count == 0) {
                firstStart = matcher.start()
                firstEnd = matcher.end()
            }
            count++
            if (values.size < maxValuesPerPage) {
                values += matcher.group()
            }
            // Prevent zero-length infinite matches
            if (matcher.start() == matcher.end() && matcher.end() >= text.length) {
                break
            }
        }

        return PageRegexMatches(
            matchCount = count,
            matchedValues = values,
            firstMatchStart = firstStart,
            firstMatchEnd = firstEnd
        )
    }

    private fun readQuantifierAfter(pattern: String, startIdx: Int): Triple<Int, Boolean, Boolean> {
        if (startIdx >= pattern.length) return Triple(startIdx, false, false)
        return when (pattern[startIdx]) {
            '*', '+' -> {
                val end = if (startIdx + 1 < pattern.length &&
                    (pattern[startIdx + 1] == '?' || pattern[startIdx + 1] == '+')
                ) startIdx + 2 else startIdx + 1
                Triple(end, true, true)
            }
            '?' -> {
                val end = if (startIdx + 1 < pattern.length &&
                    (pattern[startIdx + 1] == '?' || pattern[startIdx + 1] == '+')
                ) startIdx + 2 else startIdx + 1
                Triple(end, false, true)
            }
            '{' -> parseBraceQuantifier(pattern, startIdx)
            else -> Triple(startIdx, false, false)
        }
    }

    private fun parseBraceQuantifier(pattern: String, startIdx: Int): Triple<Int, Boolean, Boolean> {
        val close = pattern.indexOf('}', startIndex = startIdx + 1)
        if (close <= startIdx) return Triple(startIdx, false, false)
        val body = pattern.substring(startIdx + 1, close)
        val match = Regex("""^(\d+)(?:,(\d*))?$""").matchEntire(body) ?: return Triple(startIdx, false, false)
        val minVal = match.groupValues[1].toIntOrNull() ?: return Triple(startIdx, false, false)
        val hasComma = body.contains(',')
        val maxGroup = match.groupValues[2]
        val isVariable = hasComma && (maxGroup.isEmpty() || maxGroup.toIntOrNull() != minVal)
        val isRepeating = when {
            !hasComma -> minVal > 1
            maxGroup.isEmpty() -> true // {n,} unbounded
            else -> maxGroup.toIntOrNull()?.let { it > 1 } ?: false
        }
        val end = if (close + 1 < pattern.length &&
            (pattern[close + 1] == '?' || pattern[close + 1] == '+')
        ) close + 2 else close + 1
        return Triple(end, isRepeating, isVariable)
    }

    private fun isCharFollowedByZeroQuantifier(pattern: String, nextIdx: Int): Boolean {
        if (nextIdx >= pattern.length) return false
        return when (pattern[nextIdx]) {
            '?', '*' -> true
            '{' -> {
                val close = pattern.indexOf('}', startIndex = nextIdx + 1)
                if (close <= nextIdx) return false
                val body = pattern.substring(nextIdx + 1, close)
                body.startsWith("0")
            }
            else -> false
        }
    }
}
