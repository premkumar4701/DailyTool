package io.github.premkumar4701.dailytool.domain.skills.registry.model

enum class LengthUnit {
    PX,
    MM,
    CM,
    IN
}

data class PixelSize(
    val widthPx: Int,
    val heightPx: Int,
    val widthUnit: LengthUnit,
    val heightUnit: LengthUnit,
    val dpi: Double
)

data class AspectRatio(
    val width: Int,
    val height: Int
)

enum class FitMode(val wireName: String) {
    CROP_TO_FILL("crop_to_fill"),
    PAD("pad"),
    STRETCH("stretch")
}
