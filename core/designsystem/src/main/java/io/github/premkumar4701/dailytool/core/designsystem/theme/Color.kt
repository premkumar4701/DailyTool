package io.github.premkumar4701.dailytool.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Brand & neutral palette (calm, trustworthy, high-contrast teal-slate).
internal val TealPrimaryLight = Color(0xFF0B6A6B)
internal val OnTealPrimaryLight = Color(0xFFFFFFFF)
internal val TealContainerLight = Color(0xFFBEEEEE)
internal val OnTealContainerLight = Color(0xFF002020)

internal val SlateSecondaryLight = Color(0xFF4A6363)
internal val OnSlateSecondaryLight = Color(0xFFFFFFFF)
internal val SlateContainerLight = Color(0xFFCCE8E7)
internal val OnSlateContainerLight = Color(0xFF051F1F)

internal val IndigoTertiaryLight = Color(0xFF47607E)
internal val OnIndigoTertiaryLight = Color(0xFFFFFFFF)
internal val IndigoContainerLight = Color(0xFFCFE5FF)
internal val OnIndigoContainerLight = Color(0xFF001D34)

internal val ErrorLight = Color(0xFFBA1A1A)
internal val OnErrorLight = Color(0xFFFFFFFF)
internal val ErrorContainerLight = Color(0xFFFFDAD6)
internal val OnErrorContainerLight = Color(0xFF410002)

internal val BackgroundLight = Color(0xFFF5FAFA)
internal val OnBackgroundLight = Color(0xFF171D1D)
internal val SurfaceLight = Color(0xFFF5FAFA)
internal val OnSurfaceLight = Color(0xFF171D1D)
internal val SurfaceVariantLight = Color(0xFFDAE5E4)
internal val OnSurfaceVariantLight = Color(0xFF3F4948)
internal val OutlineLight = Color(0xFF6F7978)
internal val OutlineVariantLight = Color(0xFFBEC9C8)
internal val SurfaceContainerLowestLight = Color(0xFFFFFFFF)
internal val SurfaceContainerLowLight = Color(0xFFEFF5F4)
internal val SurfaceContainerLight = Color(0xFFE9EFEE)
internal val SurfaceContainerHighLight = Color(0xFFE3E9E9)
internal val SurfaceContainerHighestLight = Color(0xFFDDE4E3)

internal val TealPrimaryDark = Color(0xFF80D4D4)
internal val OnTealPrimaryDark = Color(0xFF003737)
internal val TealContainerDark = Color(0xFF004F50)
internal val OnTealContainerDark = Color(0xFFBEEEEE)

internal val SlateSecondaryDark = Color(0xFFB0CCCB)
internal val OnSlateSecondaryDark = Color(0xFF1B3534)
internal val SlateContainerDark = Color(0xFF324B4B)
internal val OnSlateContainerDark = Color(0xFFCCE8E7)

internal val IndigoTertiaryDark = Color(0xFFAFC9EA)
internal val OnIndigoTertiaryDark = Color(0xFF17324D)
internal val IndigoContainerDark = Color(0xFF2F4865)
internal val OnIndigoContainerDark = Color(0xFFCFE5FF)

internal val ErrorDark = Color(0xFFFFB4AB)
internal val OnErrorDark = Color(0xFF690005)
internal val ErrorContainerDark = Color(0xFF93000A)
internal val OnErrorContainerDark = Color(0xFFFFDAD6)

internal val BackgroundDark = Color(0xFF0E1515)
internal val OnBackgroundDark = Color(0xFFDDE4E3)
internal val SurfaceDark = Color(0xFF0E1515)
internal val OnSurfaceDark = Color(0xFFDDE4E3)
internal val SurfaceVariantDark = Color(0xFF3F4948)
internal val OnSurfaceVariantDark = Color(0xFFBEC9C8)
internal val OutlineDark = Color(0xFF899392)
internal val OutlineVariantDark = Color(0xFF3F4948)
internal val SurfaceContainerLowestDark = Color(0xFF090F0F)
internal val SurfaceContainerLowDark = Color(0xFF171D1D)
internal val SurfaceContainerDark = Color(0xFF1B2121)
internal val SurfaceContainerHighDark = Color(0xFF252B2B)
internal val SurfaceContainerHighestDark = Color(0xFF303636)

/**
 * Semantic colors outside the default Material 3 role set for honest warnings,
 * informational notices, and the offline privacy badge.
 */
@Immutable
data class DailyToolSemanticColors(
    val warningContainer: Color,
    val onWarningContainer: Color,
    val warningIcon: Color,
    val noticeContainer: Color,
    val onNoticeContainer: Color,
    val noticeIcon: Color,
    val privacyContainer: Color,
    val onPrivacyContainer: Color,
    val privacyIcon: Color,
)

internal val LightSemanticColors = DailyToolSemanticColors(
    warningContainer = Color(0xFFFFF0D4),
    onWarningContainer = Color(0xFF3E2600),
    warningIcon = Color(0xFF9A5B00),
    noticeContainer = Color(0xFFE4F0FB),
    onNoticeContainer = Color(0xFF0F2940),
    noticeIcon = Color(0xFF24598A),
    privacyContainer = Color(0xFFDFF3EB),
    onPrivacyContainer = Color(0xFF0A3A28),
    privacyIcon = Color(0xFF136A49),
)

internal val DarkSemanticColors = DailyToolSemanticColors(
    warningContainer = Color(0xFF4A3200),
    onWarningContainer = Color(0xFFFFDEA6),
    warningIcon = Color(0xFFFFBA49),
    noticeContainer = Color(0xFF1A3248),
    onNoticeContainer = Color(0xFFCDE5FF),
    noticeIcon = Color(0xFF8AC2F4),
    privacyContainer = Color(0xFF11382A),
    onPrivacyContainer = Color(0xFFB3EDD4),
    privacyIcon = Color(0xFF6DD4A9),
)
