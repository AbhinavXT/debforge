package com.abhinavxt.debforge.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer

/** Equalizer + bass boost on one audio session. Every call can throw on odd devices, so all are guarded. */
class EqualizerFx private constructor(private val eq: Equalizer, private val bass: BassBoost?) {

    fun apply(s: EqSettings, info: EqInfo) = runCatching {
        eq.enabled = s.enabled
        if (s.enabled) s.levelsFor(info).forEachIndexed { i, l -> eq.setBandLevel(i.toShort(), l.toShort()) }
        bass?.let { b ->
            b.enabled = s.enabled && s.bass > 0
            if (b.strengthSupported) b.setStrength(s.bass.coerceIn(0, EqSettings.BASS_MAX).toShort())
        }
    }

    fun release() { runCatching { eq.release() }; runCatching { bass?.release() } }

    companion object {
        /** Null when the device has no equalizer for this session. */
        fun attach(sessionId: Int): EqualizerFx? = runCatching {
            EqualizerFx(Equalizer(0, sessionId), runCatching { BassBoost(0, sessionId) }.getOrNull())
        }.getOrNull()

        private var cached: EqInfo? = null

        /** Null when unsupported; read from a throwaway effect on the global output mix (session 0). */
        @Synchronized
        fun info(): EqInfo? = cached ?: runCatching {
            val e = Equalizer(0, 0)
            try {
                val r = e.bandLevelRange
                val saved = List(e.numberOfBands.toInt()) { e.getBandLevel(it.toShort()).toInt() }
                val n = e.numberOfPresets.toInt()
                val levels = List(n) { p ->
                    e.usePreset(p.toShort())
                    List(e.numberOfBands.toInt()) { b -> e.getBandLevel(b.toShort()).toInt() }
                }
                saved.forEachIndexed { b, l -> e.setBandLevel(b.toShort(), l.toShort()) }
                val bass = runCatching { BassBoost(0, 0).also { it.release() } }.isSuccess
                EqInfo(
                    r[0].toInt(), r[1].toInt(), List(e.numberOfBands.toInt()) { e.getCenterFreq(it.toShort()) / 1000 },
                    List(n) { e.getPresetName(it.toShort()) }, levels, bass
                )
            } finally { e.release() }
        }.getOrNull()?.takeIf { it.bands > 0 }?.also { cached = it }
    }
}
