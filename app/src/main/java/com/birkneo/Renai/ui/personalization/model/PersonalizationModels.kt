package com.birkneo.Renai.ui.personalization.model

enum class WallpaperEngineType { DEFAULT, POLKA_DOT, STATIC_IMAGE }
enum class ColorPalettePreset { SYSTEM, MODERN, CYBER, NATURE, SUNSET, MONOCHROME }

data class PersonalizationConfig(
    val engineType: WallpaperEngineType = WallpaperEngineType.DEFAULT,
    val homeWallpaperUri: String? = null,
    val polkaPalette: ColorPalettePreset = ColorPalettePreset.SYSTEM,
    val polkaRipplesEnabled: Boolean = true,
    val backgroundScrimAlpha: Float = 0.40f
)
