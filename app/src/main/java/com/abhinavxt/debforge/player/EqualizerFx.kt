package com.abhinavxt.debforge.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory bridge between the equalizer dialog and the player (the app has one audio player). */
object EqState {
    /** Device capabilities, set once an effect is attached to the player's session. */
    val info = MutableStateFlow<EqInfo?>(null)
    /** True when the effect could not be created on this device. */
    val failed = MutableStateFlow(false)
    /** Settings while a slider is being dragged; applied to the live effect without touching DataStore. */
    val live = MutableStateFlow<EqSettings?>(null)
}

/** Equalizer + bass boost on one audio session. Every call can throw on odd devices, so all are guarded. */
class EqualizerFx private constructor(private val eq: Equalizer, private val bass: BassBoost?, val info: EqInfo) {

    fun apply(s: EqSettings) {
        runCatching { eq.enabled = s.enabled }
        if (s.enabled) s.levelsFor(info).forEachIndexed { i, l -> runCatching { eq.setBandLevel(i.toShort(), l.toShort()) } }
        bass?.let { b ->
            runCatching { b.enabled = s.enabled && s.bass > 0 }
            runCatching { if (b.strengthSupported) b.setStrength(s.bass.coerceIn(0, EqSettings.BASS_MAX).toShort()) }
        }
    }

    fun release() { runCatching { eq.release() }; runCatching { bass?.release() } }

    companion object {
        /** Null when the device has no equalizer for this session. Capabilities are read from the new effect itself. */
        fun attach(sessionId: Int): EqualizerFx? = runCatching {
            val e = Equalizer(0, sessionId)
            try {
                val r = e.bandLevelRange
                val bands = e.numberOfBands.toInt()
                val levels = List(e.numberOfPresets.toInt()) { p ->
                    e.usePreset(p.toShort())
                    List(bands) { b -> e.getBandLevel(b.toShort()).toInt() }
                }
                val bass = runCatching { BassBoost(0, sessionId) }.getOrNull()
                val info = EqInfo(
                    r[0].toInt(), r[1].toInt(), List(bands) { e.getCenterFreq(it.toShort()) / 1000 },
                    // some audio HALs pad preset names with NUL characters, which break text and accessibility
                    List(levels.size) { e.getPresetName(it.toShort()).trim { c -> c == '\u0000' || c.isWhitespace() } }, levels, bass != null
                )
                check(bands > 0)
                EqualizerFx(e, bass, info)
            } catch (t: Throwable) { e.release(); throw t }
        }.getOrNull()
    }
}
