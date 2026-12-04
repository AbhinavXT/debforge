package com.abhinavxt.debforge.player

/** What the device's equalizer offers; read once from a throwaway effect. */
data class EqInfo(
    val minLevel: Int, val maxLevel: Int, val centerHz: List<Int>,
    val presetNames: List<String>, val presetLevels: List<List<Int>>, val hasBass: Boolean
) {
    val bands get() = centerHz.size
}

/** Persisted equalizer state. [preset] is a device preset index, or [CUSTOM]. Levels are millibels per band. */
data class EqSettings(
    val enabled: Boolean = false, val preset: Int = CUSTOM, val levels: List<Int> = emptyList(), val bass: Int = 0,
    val presetName: String? = null
) {
    /** Picks a device preset, copying its band levels. */
    fun withPreset(i: Int, info: EqInfo) =
        copy(preset = i, presetName = info.presetNames.getOrNull(i), levels = info.presetLevels.getOrNull(i) ?: levelsFor(info))

    /** Moving a slider always turns the preset into Custom. */
    fun withBand(band: Int, level: Int, info: EqInfo) =
        copy(preset = CUSTOM, presetName = null, levels = levelsFor(info).toMutableList().also { if (band in it.indices) it[band] = level.coerceIn(info.minLevel, info.maxLevel) })

    /** Saved levels fitted to this device: padded with 0 or cut to the band count, clamped to its range. */
    fun levelsFor(info: EqInfo) = List(info.bands) { (levels.getOrNull(it) ?: 0).coerceIn(info.minLevel, info.maxLevel) }

    /** Finds the saved preset by name (indexes differ between devices); Custom, keeping the saved levels, if it is gone. */
    fun resolved(info: EqInfo): EqSettings {
        val i = presetName?.let { info.presetNames.indexOf(it) } ?: -1
        return if (i >= 0) copy(preset = i) else copy(preset = CUSTOM, presetName = null)
    }

    fun encodeLevels() = levels.joinToString(",")

    companion object {
        const val CUSTOM = -1
        const val BASS_MAX = 1000
        fun decodeLevels(s: String?) = s?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
    }
}
