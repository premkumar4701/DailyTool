package io.github.premkumar4701.dailytool.domain.skills.registry.model

import io.github.premkumar4701.dailytool.engine.image.model.HeadHeightRange

enum class VerificationStatus {
    VERIFIED,
    UNVERIFIED
}

enum class DigitalEditPolicy {
    PROHIBITED,
    UNVERIFIED
}

// targetWidthPx/targetHeightPx and aspect ratios are derived from the preset, never emitted by the SLM.
data class PassportPresetSpec(
    val id: String,
    val displayName: String,
    val aliases: List<String>,
    val physicalWidthMm: Double,
    val physicalHeightMm: Double,
    val aspectWidth: Int,
    val aspectHeight: Int,
    val targetWidthPx: Int,
    val targetHeightPx: Int,
    val dimensionVerificationStatus: VerificationStatus,
    val defaultBackgroundHex: String,
    val allowedBackgroundDescription: String,
    val minFileSizeKb: Int?,
    val maxFileSizeKb: Int?,
    val fileSizeVerificationStatus: VerificationStatus,
    val headHeightNote: String,
    val allowsDigitalBackgroundReplacement: DigitalEditPolicy,
    val sourceUrls: List<String>,
    val notes: String,
    val headHeightRange: HeadHeightRange = HeadHeightRange.UNVERIFIED_DEFAULT
)
