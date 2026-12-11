package io.github.premkumar4701.dailytool.spike4

import io.github.premkumar4701.dailytool.core.storage.AmountQueryNormalizer

/**
 * Deterministic synthetic ~100-page document generator for Spike 4 FTS5 benchmarking.
 * Uses only generated placeholder legal/financial/technical prose (never real user data).
 */
object SyntheticDocumentGenerator {

    data class SyntheticPage(
        val pageNum: Int,
        val title: String,
        val content: String,
        val normalizedTokens: String
    )

    private val TOPICS = listOf(
        "commercial lease governance, operational readiness, compliance audit trails, and periodic milestone verification across regional facilities",
        "software licensing schedules, intellectual property escrow deliverables, offline runtime integrity, and cryptographic signature validation",
        "supply chain logistics, warehouse inventory reconciliation, customs clearance manifests, and carrier service level commitments",
        "quarterly financial reconciliation, ledger balancing, accounts payable approvals, and multi-currency treasury settlement procedures",
        "infrastructure maintenance, preventative inspection protocols, safety certification records, and equipment calibration logs"
    )

    private val CLAUSES = listOf(
        "Each party shall maintain accurate records throughout the reporting period and deliver written summaries within fifteen business days of request.",
        "All deliverables are evaluated against objective acceptance criteria documented in the master schedule prior to final signoff.",
        "Confidential technical specifications remain restricted to authorized personnel operating exclusively within offline air-gapped environments.",
        "Remediation actions must be logged chronologically with root cause attribution, owner assignment, and target completion timestamps.",
        "Independent reviewers verify calculation accuracy, unit consistency, and archival retention compliance on a recurring quarterly cadence."
    )

    private val ARBITRATION_WORDS = listOf("arbitration", "arbitrator", "arbitral", "arbitrary")

    fun generate(pageCount: Int = 100): List<SyntheticPage> {
        return (1..pageCount).map { pageNum ->
            val sb = StringBuilder(2600)
            val topic = TOPICS[(pageNum - 1) % TOPICS.size]
            sb.append("Section ").append(pageNum).append(" Overview: ")
            sb.append("This synthetic benchmark page covers ").append(topic).append(". ")

            // ~360-390 words per page across 7 paragraphs
            for (para in 1..7) {
                val c1 = CLAUSES[(pageNum + para) % CLAUSES.size]
                val c2 = CLAUSES[(pageNum * 3 + para) % CLAUSES.size]
                sb.append("Paragraph ").append(pageNum).append('.').append(para).append(": ")
                sb.append(c1).append(' ').append(c2).append(' ')
                sb.append("Reference batch B").append(pageNum).append("P").append(para)
                sb.append(" documents operational metrics, latency targets, and verification checkpoints. ")
            }

            // Seeded deterministic test fixtures for repeatable Spike 4 queries
            if (pageNum in setOf(3, 14, 27, 41, 55, 68, 82, 95)) {
                sb.append("Special provision: Mutual indemnification obligations apply to verified third-party claims. ")
            }
            if (pageNum in setOf(5, 19, 44, 71, 90)) {
                sb.append("Special provision: The force majeure clause suspends delivery deadlines during natural disasters. ")
            }
            if (pageNum % 8 == 0) {
                val term = ARBITRATION_WORDS[(pageNum / 8) % ARBITRATION_WORDS.size]
                sb.append("Dispute resolution relies on binding ").append(term).append(" proceedings. ")
            }

            // Amount search fixtures + punctuation traps
            when (pageNum) {
                10 -> sb.append("Payment schedule A specifies a retainer of \$10,000 payable upon execution. ")
                45 -> sb.append("Closing adjustment includes an escrow release of \$10,000 without penalty. ")
                22 -> sb.append("Audit fee discrepancy totals 10,000.50 in local ledger units. ")
                67 -> sb.append("Reconciled balance equals 10,000.50 after depreciation adjustment. ")
                31 -> sb.append("Initial deposit is \$5,000 due within ten days. ")
                88 -> sb.append("Supplemental credit memo of \$5,000 issued for equipment return. ")
                // Traps that raw unicode61 splits into identical tokens (10 + 000, 5 + 000)
                12 -> sb.append("Trap record: Section 10 code 000 and reference 10.000 do not equal ten thousand dollars. ")
                53 -> sb.append("Trap record: Building 5 unit 000 reported 10,000.500 and \$10,000. ")
            }

            // Regex fallback fixtures (anchor word "invoice" + INV-YYYY-NNN + dollar amount)
            if (pageNum in setOf(14, 42, 89)) {
                val inv = "INV-2026-%03d".format(pageNum)
                sb.append("Attached invoice identifier ").append(inv)
                    .append(" billed at \$2,450.75 for milestone ").append(pageNum).append(". ")
            }

            // Case & diacritics fixtures
            if (pageNum in setOf(16, 61)) {
                sb.append("International venue note: Café naïve résumé conference hosted in São Paulo. ")
                sb.append("INDEMNIFICATION summary reviewed separately. ")
            }

            val text = sb.toString()
            SyntheticPage(
                pageNum = pageNum,
                title = "Synthetic Page $pageNum",
                content = text,
                normalizedTokens = AmountQueryNormalizer.extractNormalizedTokens(text)
            )
        }
    }
}
